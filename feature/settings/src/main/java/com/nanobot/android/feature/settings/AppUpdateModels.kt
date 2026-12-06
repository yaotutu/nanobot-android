package com.nanobot.android.feature.settings

import android.content.Intent
import com.nanobot.android.core.network.GitHubReleaseAsset

/** 安装包的构建渠道用于展示以及尚未保存偏好时的默认更新策略。 */
enum class AppReleaseChannel(val displayName: String) {
    DEV("Dev"),
    RELEASE("正式版"),
}

/**
 * 由 app 模块使用真实 BuildConfig 提供，feature 不维护任何重复版本常量。

 */
data class AppUpdateBuildInfo(
    val versionName: String,
    val versionCode: Int,
    val channel: AppReleaseChannel,
)

/** 远端版本和已验证 universal APK 的 UI/下载模型。 */
data class AppUpdateInfo(
    val versionName: String,
    val channel: AppReleaseChannel,
    val changelog: String,
    val asset: GitHubReleaseAsset,
    val versionCode: Int,
)

/** 下载进度同时保留字节数，未知 Content-Length 时 UI 可以退化为不定进度。 */
data class AppUpdateProgress(
    val downloadedBytes: Long,
    val totalBytes: Long?,
) {
    val fraction: Float?
        get() = totalBytes
            ?.takeIf { it > 0L }
            ?.let { (downloadedBytes.toDouble() / it.toDouble()).coerceIn(0.0, 1.0).toFloat() }
}

enum class AppUpdateRetryAction {
    CHECK,
    DOWNLOAD,
    INSTALL,
}

/** 用户要求的更新状态全集；所有状态均由 Repository 单向推进。 */
sealed interface AppUpdateStatus {
    data object Idle : AppUpdateStatus
    data object Checking : AppUpdateStatus
    data object UpToDate : AppUpdateStatus
    data class UpdateAvailable(val update: AppUpdateInfo) : AppUpdateStatus
    data class Downloading(val update: AppUpdateInfo, val progress: AppUpdateProgress) : AppUpdateStatus
    data class Downloaded(val update: AppUpdateInfo, val filePath: String) : AppUpdateStatus
    data class Installing(val update: AppUpdateInfo, val filePath: String) : AppUpdateStatus
    data class Error(
        val message: String,
        val retryAction: AppUpdateRetryAction,
        val update: AppUpdateInfo? = null,
        val filePath: String? = null,
    ) : AppUpdateStatus
}

data class AppUpdateUiState(
    val current: AppUpdateBuildInfo,
    val status: AppUpdateStatus = AppUpdateStatus.Idle,
    val receiveDevUpdates: Boolean = current.channel == AppReleaseChannel.DEV,
    // 只公开配置状态，避免凭据进入 Compose 状态快照。
    val gitHubTokenConfigured: Boolean = false,
    val gitHubTokenSaveFailed: Boolean = false,
)

/** ViewModel 交给 Compose 的一次性系统 Intent；Composable 只负责调用 Activity Result API。 */
sealed interface AppUpdateEffect {
    data class RequestInstallPermission(val intent: Intent) : AppUpdateEffect
    data class LaunchPackageInstaller(val intent: Intent) : AppUpdateEffect
}

/** Repository 根据 Android 版本和未知来源权限生成的下一步安装动作。 */
sealed interface AppUpdateInstallRequest {
    data class RequestPermission(val intent: Intent) : AppUpdateInstallRequest
    data class LaunchInstaller(val intent: Intent) : AppUpdateInstallRequest
}
