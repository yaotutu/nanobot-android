package com.nanobot.android.feature.settings

import android.content.Intent
import com.nanobot.android.core.network.GitHubRelease
import com.nanobot.android.core.network.GitHubReleaseAsset
import com.nanobot.android.core.network.GitHubReleaseChannel
import com.nanobot.android.core.network.GitHubReleaseException
import com.nanobot.android.core.network.GitHubReleaseService
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateRepositoryTest {
    @Test
    fun `manual check exposes checking before up to date`() = runBlocking {
        val releaseGate = CompletableDeferred<Unit>()
        val service = FakeReleaseService().apply {
            fetch = {
                releaseGate.await()
                release(version = "0.1.5")
            }
        }
        val repository = repository(service = service)

        val check = async { repository.check(manual = true) }
        yield()
        assertSame(AppUpdateStatus.Checking, repository.state.value.status)

        releaseGate.complete(Unit)
        check.await()
        assertSame(AppUpdateStatus.UpToDate, repository.state.value.status)
    }

    @Test
    fun `newer same channel release becomes update available`() = runBlocking {
        val service = FakeReleaseService().apply {
            fetch = { release(version = "0.1.6") }
        }
        val repository = repository(service = service)

        repository.check(manual = true)

        val status = repository.state.value.status
        assertTrue(status is AppUpdateStatus.UpdateAvailable)
        assertEquals("0.1.6", (status as AppUpdateStatus.UpdateAvailable).update.versionName)
    }

    @Test
    fun `request failure becomes retryable check error`() = runBlocking {
        val service = FakeReleaseService().apply {
            fetch = { throw GitHubReleaseException.RateLimited() }
        }
        val repository = repository(service = service)

        repository.check(manual = true)

        val status = repository.state.value.status
        assertTrue(status is AppUpdateStatus.Error)
        status as AppUpdateStatus.Error
        assertEquals(AppUpdateRetryAction.CHECK, status.retryAction)
        assertTrue(status.message.contains("GitHub"))
    }

    @Test
    fun `credential replacement resets backoff and clearing restores anonymous queries`() = runBlocking {
        var now = NOW_MILLIS
        val service = FakeReleaseService().apply {
            fetch = { throw GitHubReleaseException.RateLimited(retryAfterSeconds = 90) }
        }
        val repository = repository(service, nowMillis = { now })
        repository.check(manual = true)
        now += 89_000
        // 手动检查仍须等待，避免用户连续点击造成额外请求。
        repository.check(manual = true)
        assertEquals(1, service.fetchCount)

        service.fetch = { release("0.1.5") }
        repository.setGitHubToken("synthetic-fixture")
        assertTrue(repository.state.value.gitHubTokenConfigured)
        repository.check(manual = true)
        repository.setGitHubToken(null)
        repository.check(manual = true)

        assertEquals(listOf(null, "synthetic-fixture", null), service.queriedTokens)
        assertEquals(false, repository.state.value.gitHubTokenConfigured)
    }

    @Test
    fun `stable defaults to only stable and test build picks the higher release code`() = runBlocking {
        val service = FakeReleaseService().apply {
            fetch = { channel ->
                // 版本名不能参与排序；这里刻意让测试包的展示版本更大。
                if (channel == GitHubReleaseChannel.RELEASE) release("0.1.6", code = 10)
                else release("0.1.20", code = 9)
            }
        }
        val stable = repository(service = service)
        stable.check(manual = true)
        assertEquals(listOf(GitHubReleaseChannel.RELEASE), service.queriedChannels)
        val dev = repository(service = service, channel = AppReleaseChannel.DEV)
        dev.check(manual = true)
        val chosen = dev.state.value.status as AppUpdateStatus.UpdateAvailable
        assertEquals(AppReleaseChannel.RELEASE, chosen.update.channel)
        assertEquals(10, chosen.update.versionCode)
    }

    @Test
    fun `turning off test builds discards a download and waits for a newer stable build`() = runBlocking {
        val service = FakeReleaseService().apply {
            fetch = { channel ->
                if (channel == GitHubReleaseChannel.RELEASE) release("0.1.5", code = 6)
                else release("0.1.6", code = 7)
            }
        }
        val store = FakeCheckStore()
        val dev = repository(service = service, checkStore = store, channel = AppReleaseChannel.DEV, archiveVersion = 7)
        dev.check(manual = true)
        dev.download()
        assertTrue(dev.state.value.status is AppUpdateStatus.Downloaded)
        dev.setReceiveDevUpdates(false)
        assertEquals(false, store.receiveDev)
        assertSame(AppUpdateStatus.UpToDate, dev.state.value.status)
        assertEquals(null, dev.requestInstall())
    }

    @Test
    fun `persisted opt in carries over to stable and excludes archive version mismatch`() = runBlocking {
        val service = FakeReleaseService().apply {
            fetch = { channel ->
                if (channel == GitHubReleaseChannel.RELEASE) throw GitHubReleaseException.ReleaseNotFound()
                release("0.1.6", code = 7)
            }
        }
        val repository = repository(service, checkStore = FakeCheckStore().apply { receiveDev = true })
        repository.check(manual = true)
        assertEquals(true, repository.state.value.receiveDevUpdates)
        assertEquals(AppReleaseChannel.DEV, (repository.state.value.status as AppUpdateStatus.UpdateAvailable).update.channel)
        repository.download()
        // 模拟滚动入口返回了不同版本，下载完成时即拦截并要求重新查询。
        assertEquals(null, repository.requestInstall())
        assertEquals(AppUpdateRetryAction.CHECK, (repository.state.value.status as AppUpdateStatus.Error).retryAction)
    }

    @Test
    fun `download failure preserves update and becomes retryable download error`() = runBlocking {
        val service = FakeReleaseService().apply {
            fetch = { release(version = "0.1.6") }
            download = { _, _, _ ->
                throw GitHubReleaseException.Network(IOException("offline"))
            }
        }
        val repository = repository(service = service)
        repository.check(manual = true)

        repository.download()

        val status = repository.state.value.status
        assertTrue(status is AppUpdateStatus.Error)
        status as AppUpdateStatus.Error
        assertEquals(AppUpdateRetryAction.DOWNLOAD, status.retryAction)
        assertEquals("0.1.6", status.update?.versionName)
        assertTrue(status.message.contains("网络"))
    }

    @Test
    fun `automatic check retries after fifteen minutes even after silent failure`() = runBlocking {
        val store = FakeCheckStore()
        val service = FakeReleaseService().apply {
            fetch = { throw GitHubReleaseException.Network(IOException("offline")) }
        }
        var now = NOW_MILLIS
        val repository = repository(service = service, checkStore = store, nowMillis = { now })

        repository.check(manual = false)
        now += 15L * 60L * 1_000L - 1L
        repository.check(manual = false)

        // 自动失败保持页面状态，节流窗口内不重试，到边界后可以发现新发布。
        assertSame(AppUpdateStatus.Idle, repository.state.value.status)
        assertEquals(1, service.fetchCount)
        assertEquals(NOW_MILLIS, store.lastCheckAtMillis)
        now++
        repository.check(manual = false)
        assertEquals(2, service.fetchCount)
    }

    private fun repository(
        service: FakeReleaseService,
        checkStore: FakeCheckStore = FakeCheckStore(),
        nowMillis: () -> Long = { NOW_MILLIS },
        channel: AppReleaseChannel = AppReleaseChannel.RELEASE,
        archiveVersion: Long? = null,
    ): DefaultAppUpdateRepository = DefaultAppUpdateRepository(
        releaseService = service,
        checkStore = checkStore,
        storage = TemporaryStorage(),
        timeSource = object : AppUpdateTimeSource {
            override fun nowMillis(): Long = nowMillis.invoke()
        },
        installer = object : AppUpdateInstallCoordinator {
            override fun archiveVersionCode(apk: File): Long? = archiveVersion
            override fun canInstallPackages(): Boolean = true
            override fun permissionIntent(): Intent = error("本测试不进入安装权限流程")
            override fun installerIntent(apk: File): Intent = error("本测试不启动系统安装器")
        },
        buildInfo = AppUpdateBuildInfo(
            versionName = "0.1.5",
            versionCode = 6,
            channel = channel,
        ),
    )

    private class FakeReleaseService : GitHubReleaseService {
        var fetchCount: Int = 0
        val queriedTokens = mutableListOf<String?>()
        val queriedChannels = mutableListOf<GitHubReleaseChannel>()
        var fetch: suspend (GitHubReleaseChannel) -> GitHubRelease = { release("0.1.5") }
        var download: suspend (GitHubReleaseAsset, File, (Long, Long?) -> Unit) -> Unit =
            { asset, destination, onProgress ->
                destination.parentFile?.mkdirs()
                destination.writeBytes(byteArrayOf(1, 2, 3))
                onProgress(destination.length(), asset.sizeBytes)
            }

        override suspend fun fetchRelease(channel: GitHubReleaseChannel, token: String?): GitHubRelease {
            fetchCount += 1
            queriedChannels += channel
            queriedTokens += token
            return fetch(channel)
        }

        override suspend fun downloadAsset(
            asset: GitHubReleaseAsset,
            destination: File,
            onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
        ) {
            download(asset, destination, onProgress)
        }
    }

    private class FakeCheckStore : AppUpdateCheckStore {
        // 测试只保存内存中的合成值，不读取设备凭据。
        private var token: String? = null
        override suspend fun readGitHubToken(): String? = token
        override suspend fun writeGitHubToken(token: String?) { this.token = token }
        override suspend fun hasGitHubToken(): Boolean = token != null
        var lastCheckAtMillis: Long? = null
        var receiveDev: Boolean? = null

        override suspend fun readReceiveDevUpdates(): Boolean? = receiveDev
        override suspend fun writeReceiveDevUpdates(value: Boolean) { receiveDev = value }

        override suspend fun readLastCheckAtMillis(): Long? = lastCheckAtMillis

        override suspend fun writeLastCheckAtMillis(value: Long) {
            lastCheckAtMillis = value
        }
    }

    private class TemporaryStorage : AppUpdateStorage {
        private val directory = Files.createTempDirectory("nanobot-android-app-update-test").toFile()

        override fun preparePartialFile(): File = File(directory, "update.apk.part").also {
            directory.listFiles()?.forEach(File::delete)
        }

        override fun finishDownload(partialFile: File): File {
            val completed = File(directory, "update.apk")
            partialFile.copyTo(completed, overwrite = true)
            return completed
        }

        override fun requireReadableFile(path: String): File? =
            File(path).takeIf { it.isFile && it.length() > 0L }
    }

    private companion object {
        const val NOW_MILLIS = 1_800_000_000_000L

        fun release(version: String, code: Int = version.substringAfterLast('.').toInt() + 1): GitHubRelease = GitHubRelease(
            tagName = "v$version",
            releaseName = "Nanobot Android $version",
            body = "# Nanobot Android $version",
            prerelease = false,
            versionName = version,
            versionCode = code,
            asset = GitHubReleaseAsset(
                name = "app-universal-release.apk",
                downloadUrl = "https://github.com/yaotutu/nanobot-android/releases/download/v$version/app-universal-release.apk",
                sizeBytes = 3L,
            ),
        )
    }
}
