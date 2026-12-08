package com.nanobot.android.feature.settings

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.nanobot.android.core.network.GitHubReleaseChannel
import com.nanobot.android.core.network.GitHubReleaseException
import com.nanobot.android.core.network.GitHubReleaseService
import com.nanobot.android.core.persistence.UserPreferencesRepository
import com.nanobot.android.core.persistence.UpdateCredentialStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface AppUpdateRepository {
    val state: StateFlow<AppUpdateUiState>

    suspend fun check(manual: Boolean)
    suspend fun download()
    suspend fun setGitHubToken(token: String?)
    suspend fun setReceiveDevUpdates(enabled: Boolean)
    suspend fun requestInstall(): AppUpdateInstallRequest?
    fun onInstallerReturned()
}

/** 自动检查时间的最小持久化边界，测试无需构造 Android DataStore。 */
interface AppUpdateCheckStore {
    // 凭据只在仓库读取用于查询，界面只观察是否配置。
    suspend fun readGitHubToken(): String?
    suspend fun writeGitHubToken(token: String?)
    suspend fun hasGitHubToken(): Boolean
    suspend fun readLastCheckAtMillis(): Long?
    suspend fun writeLastCheckAtMillis(value: Long)
    suspend fun readReceiveDevUpdates(): Boolean?
    suspend fun writeReceiveDevUpdates(value: Boolean)
}

@Singleton
class DataStoreAppUpdateCheckStore @Inject constructor(
    private val preferences: UserPreferencesRepository,
    private val credentials: UpdateCredentialStore,
) : AppUpdateCheckStore {
    override suspend fun readGitHubToken(): String? = credentials.read()
    override suspend fun writeGitHubToken(token: String?) = credentials.write(token)
    override suspend fun hasGitHubToken(): Boolean = credentials.isConfigured()

    override suspend fun readLastCheckAtMillis(): Long? = preferences.readLastAppUpdateCheckAtMillis()

    override suspend fun writeLastCheckAtMillis(value: Long) {
        preferences.writeLastAppUpdateCheckAtMillis(value)
    }
    override suspend fun readReceiveDevUpdates(): Boolean? = preferences.readReceiveDevUpdates()
    override suspend fun writeReceiveDevUpdates(value: Boolean) = preferences.writeReceiveDevUpdates(value)

}

/** 时间来源独立出来，只为稳定验证自动检查节流的边界，不引入后台调度框架。 */
interface AppUpdateTimeSource {
    fun nowMillis(): Long
}

@Singleton
class SystemAppUpdateTimeSource @Inject constructor() : AppUpdateTimeSource {
    override fun nowMillis(): Long = System.currentTimeMillis()
}

/** APK 缓存文件生命周期边界。临时文件和旧 APK 都只存在于应用缓存目录。 */
interface AppUpdateStorage {
    fun preparePartialFile(): File
    fun finishDownload(partialFile: File): File
    fun requireReadableFile(path: String): File?
}

@Singleton
class CacheAppUpdateStorage @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : AppUpdateStorage {
    private val updateDirectory: File
        get() = File(context.externalCacheDir ?: context.cacheDir, UPDATE_DIRECTORY)

    override fun preparePartialFile(): File {
        val directory = updateDirectory.apply { mkdirs() }
        // 下一次下载前统一清理旧包和中断残留，既不污染仓库，也避免缓存无限增长。
        directory.listFiles()?.forEach(File::delete)
        return File(directory, PARTIAL_FILE_NAME)
    }

    override fun finishDownload(partialFile: File): File {
        val completed = File(updateDirectory, APK_FILE_NAME)
        completed.delete()
        if (!partialFile.renameTo(completed)) {
            partialFile.copyTo(completed, overwrite = true)
            partialFile.delete()
        }
        return completed.takeIf { it.isFile && it.length() > 0L }
            ?: throw GitHubReleaseException.EmptyDownload()
    }

    override fun requireReadableFile(path: String): File? =
        File(path).takeIf { it.isFile && it.length() > 0L }

    private companion object {
        const val UPDATE_DIRECTORY = "app-updates"
        const val PARTIAL_FILE_NAME = "nanobot-android-update.apk.part"
        const val APK_FILE_NAME = "nanobot-android-update.apk"
    }
}

/** Android 未知来源权限与 FileProvider Intent 的兼容封装，不执行静默安装。 */
interface AppUpdateInstallCoordinator {
    fun archiveVersionCode(apk: File): Long?
    fun canInstallPackages(): Boolean
    fun permissionIntent(): Intent
    fun installerIntent(apk: File): Intent
}

@Singleton
class AndroidAppUpdateInstallCoordinator @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : AppUpdateInstallCoordinator {
    // Dev 与正式版使用同一个稳定发布签名。覆盖安装前比较实际 APK 和已安装应用的签名，
    // 同时拒绝无签名或包名错误的下载；Debug 首次安装发布包时由已验证的 Release 提供来源。
    @Suppress("DEPRECATION")
    override fun archiveVersionCode(apk: File): Long? {
        val packageManager = context.packageManager
        val expectedPackage = context.packageName.removeSuffix(".debug")
        val archive = packageManager.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNATURES)
            ?.takeIf { it.packageName == expectedPackage } ?: return null
        val candidateSigners = archive.signatures.orEmpty().toSet()
        if (candidateSigners.isEmpty()) return null
        val installed = try {
            packageManager.getPackageInfo(expectedPackage, PackageManager.GET_SIGNATURES)
        } catch (_: PackageManager.NameNotFoundException) {
            if (context.packageName == expectedPackage) return null
            null
        }
        if (installed != null && candidateSigners != installed.signatures.orEmpty().toSet()) return null
        return PackageInfoCompat.getLongVersionCode(archive)
    }

    override fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    override fun permissionIntent(): Intent {
        val packagePermission = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        )
        // 部分定制系统没有单应用未知来源设置页；退化到安全设置页仍由用户手动授权，
        // 不尝试绕过系统限制。Intent 最终由 Activity Result launcher 启动，因此不能加 NEW_TASK。
        return packagePermission.takeIf(::canResolve)
            ?: Intent(Settings.ACTION_SECURITY_SETTINGS)
    }

    override fun installerIntent(apk: File): Intent {
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk,
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(contentUri, APK_MIME_TYPE)
            .apply {
                // ClipData 可让部分系统安装器正确继承 content URI 的临时读取权限。
                clipData = ClipData.newRawUri("Nanobot Android update", contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        require(canResolve(intent)) { "package_installer_unavailable" }
        return intent
    }

    private fun canResolve(intent: Intent): Boolean =
        intent.resolveActivity(context.packageManager) != null

    private companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}

@Singleton
class DefaultAppUpdateRepository @Inject constructor(
    private val releaseService: GitHubReleaseService,
    private val checkStore: AppUpdateCheckStore,
    private val storage: AppUpdateStorage,
    private val timeSource: AppUpdateTimeSource,
    private val installer: AppUpdateInstallCoordinator,
    private val buildInfo: AppUpdateBuildInfo,
) : AppUpdateRepository {
    private val actionMutex = Mutex()
    private var retryAtMillis = 0L
    private val mutable = MutableStateFlow(AppUpdateUiState(current = buildInfo))
    override val state: StateFlow<AppUpdateUiState> = mutable.asStateFlow()

    override suspend fun check(manual: Boolean) = actionMutex.withLock {
        // 首次检查在节流判断前加载偏好，覆盖安装后也立即恢复用户的设置。
        checkStore.readReceiveDevUpdates()?.let { enabled ->
            mutable.value = mutable.value.copy(receiveDevUpdates = enabled)
        }
        mutable.value = mutable.value.copy(gitHubTokenConfigured = checkStore.hasGitHubToken())
        checkLocked(manual)
    }

    override suspend fun setGitHubToken(token: String?) = actionMutex.withLock {
        try {
            // 和检查共享互斥锁，换 Token 后旧额度的等待状态不再影响下一次手动检查。
            // 输入只允许可见 ASCII，避免非法请求头异常将凭据带入诊断信息。
            val normalized = token?.trim()
            require(normalized == null || (normalized.length in 1..512 && normalized.all { it in '!'..'~' }))
            checkStore.writeGitHubToken(normalized)
            retryAtMillis = 0L
            val current = mutable.value
            mutable.value = current.copy(
                gitHubTokenConfigured = normalized != null,
                gitHubTokenSaveFailed = false,
                status = (current.status as? AppUpdateStatus.Error)
                    ?.takeIf { it.retryAction == AppUpdateRetryAction.CHECK }
                    ?.let { AppUpdateStatus.Idle } ?: current.status,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            mutable.value = mutable.value.copy(gitHubTokenSaveFailed = true)
        }
    }

    override suspend fun setReceiveDevUpdates(enabled: Boolean) = actionMutex.withLock {
        if (mutable.value.status is AppUpdateStatus.Installing) return@withLock
        // 先持久化再移除旧候选，关闭测试模式后，下载重试和权限返回都不能继续安装旧 Dev 包。
        checkStore.writeReceiveDevUpdates(enabled)
        mutable.value = mutable.value.copy(receiveDevUpdates = enabled, status = AppUpdateStatus.Idle)
        checkLocked(manual = true)
    }

    private suspend fun checkLocked(manual: Boolean) {
        if (mutable.value.status is AppUpdateStatus.Checking ||
            mutable.value.status is AppUpdateStatus.Downloading ||
            mutable.value.status is AppUpdateStatus.Downloaded ||
            mutable.value.status is AppUpdateStatus.Installing
        ) {
            return
        }

        val now = timeSource.nowMillis()
        // 手动重试也服从 GitHub 返回的恢复时间，期间保留已有候选包。
        if (now < retryAtMillis) {
            if (manual && mutable.value.status !is AppUpdateStatus.UpdateAvailable) {
                mutable.value = mutable.value.copy(status = AppUpdateStatus.Error(
                    message = GitHubReleaseException.RateLimited().toUserMessage(checking = true),
                    retryAction = AppUpdateRetryAction.CHECK,
                ))
            }
            return
        }
        if (!manual) {
            val lastCheck = runCatching { checkStore.readLastCheckAtMillis() }.getOrNull()
            if (lastCheck != null && (now <= lastCheck || now - lastCheck < AUTO_CHECK_INTERVAL_MILLIS)) {
                return
            }
        }

        val previousStable = mutable.value.status
        // 无论手动还是自动检查，都把本次尝试计入节流；持久化失败不应阻止真实检查。
        runCatching { checkStore.writeLastCheckAtMillis(now) }
        mutable.value = mutable.value.copy(status = AppUpdateStatus.Checking)
        try {
            val token = checkStore.readGitHubToken()
            val channels = if (mutable.value.receiveDevUpdates) {
                listOf(AppReleaseChannel.RELEASE, AppReleaseChannel.DEV)
            } else listOf(AppReleaseChannel.RELEASE)
            // 某渠道尚未发布属于正常空态。连接错误则重试，避免把未完整比较的结果称作最新版。
            val update = channels.mapNotNull { channel ->
                val release = try {
                    releaseService.fetchRelease(channel.toGitHubChannel(), token)
                } catch (_: GitHubReleaseException.ReleaseNotFound) {
                    return@mapNotNull null
                }
                val versionCode = release.versionCode
                    ?: throw GitHubReleaseException.InvalidRelease("missing_version_code")
                AppUpdateInfo(
                    versionName = release.versionName.withChannelSuffix(channel),
                    channel = channel,
                    changelog = release.body,
                    asset = release.asset,
                    versionCode = versionCode,
                )
            }.maxByOrNull(AppUpdateInfo::versionCode)
            mutable.value = mutable.value.copy(
                status = if (update != null && update.versionCode > buildInfo.versionCode) {
                    AppUpdateStatus.UpdateAvailable(update)
                } else AppUpdateStatus.UpToDate,
            )
        } catch (error: CancellationException) {
            mutable.value = mutable.value.copy(status = previousStable)
            throw error
        } catch (error: Exception) {
            if (error is GitHubReleaseException.RateLimited) {
                val failedAt = timeSource.nowMillis()
                val retryAfter = error.retryAfterSeconds?.coerceIn(0, Long.MAX_VALUE / 2_000)
                val resetAt = error.resetAtEpochSeconds?.coerceIn(0, Long.MAX_VALUE / 1_000)?.times(1_000)
                retryAtMillis = maxOf(failedAt + (retryAfter ?: 60) * 1_000, resetAt ?: 0L)
            }
            // 自动检查失败只恢复原状态，不弹窗、不覆盖已有“发现新版本”提示。
            mutable.value = mutable.value.copy(
                status = if (manual) {
                    AppUpdateStatus.Error(
                        message = error.toUserMessage(checking = true),
                        retryAction = AppUpdateRetryAction.CHECK,
                    )
                } else {
                    previousStable
                },
            )
        }
    }

    override suspend fun download() = actionMutex.withLock {
        val update = when (val status = mutable.value.status) {
            is AppUpdateStatus.UpdateAvailable -> status.update
            is AppUpdateStatus.Error -> status.update?.takeIf {
                status.retryAction == AppUpdateRetryAction.DOWNLOAD
            }
            else -> null
        } ?: return@withLock
        downloadLocked(update)
    }

    /** actionMutex 已由调用方持有；下载、落盘和状态推进必须作为一个不可并发动作执行。 */
    private suspend fun downloadLocked(update: AppUpdateInfo) {
        val partialFile = storage.preparePartialFile()
        mutable.value = mutable.value.copy(
            status = AppUpdateStatus.Downloading(
                update = update,
                progress = AppUpdateProgress(downloadedBytes = 0L, totalBytes = update.asset.sizeBytes),
            ),
        )
        try {
            releaseService.downloadAsset(update.asset, partialFile) { downloaded, total ->
                // OkHttp 回调运行在 IO 线程，StateFlow 本身是线程安全的；只在仍下载同一版本时推进进度，
                // 避免取消或错误后的迟到回调覆盖终态。
                val current = mutable.value.status
                if (current is AppUpdateStatus.Downloading && current.update == update) {
                    mutable.value = mutable.value.copy(
                        status = current.copy(
                            progress = AppUpdateProgress(downloadedBytes = downloaded, totalBytes = total),
                        ),
                    )
                }
            }
            // 包名、签名和版本都通过后才提交临时文件；滚动 Release 返回错误版本时重新检查。
            if (installer.archiveVersionCode(partialFile) != update.versionCode.toLong()) {
                partialFile.delete()
                mutable.value = mutable.value.copy(
                    status = AppUpdateStatus.Error(
                        message = "安装包与检查到的新版不一致，请重新检查更新。",
                        retryAction = AppUpdateRetryAction.CHECK,
                    ),
                )
                return
            }
            val completed = storage.finishDownload(partialFile)
            mutable.value = mutable.value.copy(
                status = AppUpdateStatus.Downloaded(update = update, filePath = completed.absolutePath),
            )
        } catch (error: CancellationException) {
            partialFile.delete()
            mutable.value = mutable.value.copy(status = AppUpdateStatus.UpdateAvailable(update))
            throw error
        } catch (error: Exception) {
            partialFile.delete()
            mutable.value = mutable.value.copy(
                status = AppUpdateStatus.Error(
                    message = error.toUserMessage(checking = false),
                    retryAction = AppUpdateRetryAction.DOWNLOAD,
                    update = update,
                ),
            )
        }
    }

    override suspend fun requestInstall(): AppUpdateInstallRequest? = actionMutex.withLock {
        val (update, filePath) = when (val status = mutable.value.status) {
            is AppUpdateStatus.Downloaded -> status.update to status.filePath
            is AppUpdateStatus.Error -> {
                if (status.retryAction != AppUpdateRetryAction.INSTALL || status.update == null || status.filePath == null) {
                    return@withLock null
                }
                status.update to status.filePath
            }
            else -> return@withLock null
        }
        val apk = storage.requireReadableFile(filePath)
        if (apk == null) {
            mutable.value = mutable.value.copy(
                status = AppUpdateStatus.Error(
                    message = "已下载的安装包不存在，请重新下载。",
                    retryAction = AppUpdateRetryAction.DOWNLOAD,
                    update = update,
                ),
            )
            return@withLock null
        }

        if (update.versionCode <= buildInfo.versionCode ||
            (!mutable.value.receiveDevUpdates && update.channel == AppReleaseChannel.DEV) ||
            installer.archiveVersionCode(apk) != update.versionCode.toLong()
        ) {
            mutable.value = mutable.value.copy(
                status = AppUpdateStatus.Error(
                    message = "安装包与检查到的新版不一致，请重新检查更新。",
                    retryAction = AppUpdateRetryAction.CHECK,
                ),
            )
            return@withLock null
        }

        if (!installer.canInstallPackages()) {
            return@withLock AppUpdateInstallRequest.RequestPermission(installer.permissionIntent())
        }

        return@withLock try {
            // Dev 默认开启时也要跨渠道保存，否则覆盖安装正式包后会回退到正式包的默认值。
            checkStore.writeReceiveDevUpdates(mutable.value.receiveDevUpdates)
            val intent = installer.installerIntent(apk)
            mutable.value = mutable.value.copy(
                status = AppUpdateStatus.Installing(update = update, filePath = apk.absolutePath),
            )
            AppUpdateInstallRequest.LaunchInstaller(intent)
        } catch (error: Exception) {
            mutable.value = mutable.value.copy(
                status = AppUpdateStatus.Error(
                    message = "无法打开系统安装器，请重试。",
                    retryAction = AppUpdateRetryAction.INSTALL,
                    update = update,
                    filePath = apk.absolutePath,
                ),
            )
            null
        }
    }

    override fun onInstallerReturned() {
        val status = mutable.value.status
        if (status is AppUpdateStatus.Installing) {
            // 安装器返回不等于安装成功；若用户取消，恢复 Downloaded 允许再次确认安装。
            mutable.value = mutable.value.copy(
                status = AppUpdateStatus.Downloaded(status.update, status.filePath),
            )
        }
    }

    private fun AppReleaseChannel.toGitHubChannel(): GitHubReleaseChannel = when (this) {
        AppReleaseChannel.DEV -> GitHubReleaseChannel.DEV
        AppReleaseChannel.RELEASE -> GitHubReleaseChannel.RELEASE
    }

    private fun String.withChannelSuffix(channel: AppReleaseChannel): String = when (channel) {
        AppReleaseChannel.DEV -> "${this}-dev"
        AppReleaseChannel.RELEASE -> this
    }

    private fun Exception.toUserMessage(checking: Boolean): String = when (this) {
        is GitHubReleaseException.ReleaseNotFound -> "未找到当前版本类型对应的 Release，请稍后重试。"
        is GitHubReleaseException.RateLimited -> "GitHub 请求过于频繁，请稍后重试。"
        is GitHubReleaseException.CredentialRejected -> "GitHub Token 无效、已过期或权限不足，请在应用更新中替换或清除。"
        is GitHubReleaseException.Timeout -> "连接 GitHub 超时，请检查网络后重试。"
        is GitHubReleaseException.Network -> "无法连接网络，请检查网络后重试。"
        is GitHubReleaseException.ApkNotFound -> "Release 中找不到 universal APK。"
        is GitHubReleaseException.InvalidRelease -> "发布信息不完整，暂时无法更新。"
        is GitHubReleaseException.DownloadUnavailable,
        is GitHubReleaseException.EmptyDownload -> "APK 下载失败，请重试。"
        is GitHubReleaseException.Http -> "GitHub API 请求失败，请稍后重试。"
        else -> if (checking) "检查更新失败，请重试。" else "APK 下载失败，请重试。"
    }

    private companion object {
        // 日常推送会连续发布，前台检查只做短时间节流，避免重复请求 GitHub。
        const val AUTO_CHECK_INTERVAL_MILLIS = 15L * 60L * 1_000L
    }
}
