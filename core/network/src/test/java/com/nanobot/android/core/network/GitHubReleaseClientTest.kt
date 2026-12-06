package com.nanobot.android.core.network

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleaseClientTest {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    @Test
    fun `credential is limited to release queries and retry metadata is preserved`() = runBlocking {
        // 通过拦截器合成 GitHub 响应，不向网络发送测试值。
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("api.github.com", request.url.host)
            assertEquals("Bearer synthetic-fixture", request.header("Authorization"))
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(403)
                .message("Forbidden")
                .header("X-RateLimit-Remaining", "0")
                .header("X-RateLimit-Reset", "1700000000")
                .header("Retry-After", "90")
                .body("".toResponseBody())
                .build()
        }.build()
        val error = runCatching {
            GitHubReleaseClient(client, json).fetchRelease(GitHubReleaseChannel.RELEASE, "synthetic-fixture")
        }.exceptionOrNull() as GitHubReleaseException.RateLimited
        assertEquals(90L, error.retryAfterSeconds)
        assertEquals(1_700_000_000L, error.resetAtEpochSeconds)
    }

    @Test
    fun `formal release parses tag body and universal apk`() {
        val release = GitHubReleaseParser.parse(
            json = json,
            raw = releaseJson(
                tag = "v0.1.5",
                body = "# Nanobot Android 0.1.5\n\nversionCode: 42",
                assetName = "app-universal-release.apk",
            ),
            channel = GitHubReleaseChannel.RELEASE,
        )

        assertEquals("0.1.5", release.versionName)
        // 正式版使用显式的统一版本号，不能根据 tag 的补丁号推断。
        assertEquals("# Nanobot Android 0.1.5\n\nversionCode: 42", release.body)
        assertEquals(42, release.versionCode)
        assertEquals("app-universal-release.apk", release.asset.name)
        assertEquals(1024L, release.asset.sizeBytes)
    }

    @Test
    fun `release without universal apk is rejected`() {
        val error = assertThrows(GitHubReleaseException.ApkNotFound::class.java) {
            GitHubReleaseParser.parse(
                json = json,
                raw = releaseJson(
                    tag = "v0.1.5",
                    body = "# Nanobot Android 0.1.5",
                    assetName = "app-arm64-v8a-release.apk",
                ),
                channel = GitHubReleaseChannel.RELEASE,
            )
        }

        assertEquals("universal_apk_not_found", error.message)
    }

    @Test
    fun `missing body is exposed as empty changelog`() {
        val release = GitHubReleaseParser.parse(
            json = json,
            raw = """
                {
                  "tag_name": "v0.1.5",
                  "name": "Nanobot Android 0.1.5",
                  "assets": [
                    {
                      "name": "app-universal-release.apk",
                      "browser_download_url": "https://github.com/yaotutu/nanobot-android/releases/download/v0.1.5/app-universal-release.apk",
                      "size": 1024
                    }
                  ]
                }
            """.trimIndent(),
            channel = GitHubReleaseChannel.RELEASE,
        )

        assertEquals("", release.body)
    }

    @Test
    fun `missing tag is rejected instead of guessing a version`() {
        assertThrows(GitHubReleaseException.InvalidRelease::class.java) {
            GitHubReleaseParser.parse(
                json = json,
                raw = """
                    {
                      "body": "# Nanobot Android 0.1.5",
                      "assets": [
                        {
                          "name": "app-universal-release.apk",
                          "browser_download_url": "https://github.com/yaotutu/nanobot-android/releases/download/v0.1.5/app-universal-release.apk"
                        }
                      ]
                    }
                """.trimIndent(),
                channel = GitHubReleaseChannel.RELEASE,
            )
        }
    }

    @Test
    fun `dev latest reads numeric version from changelog body`() {
        val release = GitHubReleaseParser.parse(
            json = json,
            raw = releaseJson(
                tag = "dev-latest",
                body = "# Nanobot Android 0.1.6\n\n- Dev build",
                assetName = "app-universal-dev.apk",
                releaseName = "Nanobot Android dev latest (0.1.5-dev)",
            ),
            channel = GitHubReleaseChannel.DEV,
        )

        // body 是当前发布流程的稳定版本来源，应优先于可能滞后的 Release title。
        assertEquals("0.1.6", release.versionName)
        assertEquals(7, release.versionCode)
    }

    @Test
    fun `legacy nanobotkt title and download path remain accepted`() {
        // 验证跨更名过渡期内的旧版标题与旧仓库路径仍能通过校验，防止老发布记录解析中断。
        val release = GitHubReleaseParser.parse(
            json = json,
            raw = releaseJson(
                tag = "dev-latest",
                body = "# NanobotKT 0.1.6\n\n- Legacy title",
                assetName = "app-universal-dev.apk",
                releaseName = "NanobotKT dev latest (0.1.5-dev)",
                repoPath = "yaotutu/nanobotkt",
            ),
            channel = GitHubReleaseChannel.DEV,
        )

        assertEquals("0.1.6", release.versionName)
        assertEquals("https://github.com/yaotutu/nanobotkt/releases/download/dev-latest/app-universal-dev.apk", release.asset.downloadUrl)
    }

    @Test
    fun `untrusted universal apk url is never exposed to downloader`() {
        val error = assertThrows(GitHubReleaseException.ApkNotFound::class.java) {
            GitHubReleaseParser.parse(
                json = json,
                raw = """
                    {
                      "tag_name": "v0.1.5",
                      "body": "# Nanobot Android 0.1.5",
                      "assets": [
                        {
                          "name": "app-universal-release.apk",
                          "browser_download_url": "https://example.com/app-universal-release.apk",
                          "size": 1024
                        }
                      ]
                    }
                """.trimIndent(),
                channel = GitHubReleaseChannel.RELEASE,
            )
        }

        assertTrue(error is GitHubReleaseException.ApkNotFound)
    }

    @Test
    fun `versioned dev release parses vX_Y_Z-dev tag and explicit versionCode`() {
        val release = GitHubReleaseParser.parse(
            json = json,
            raw = releaseJson(
                tag = "v0.1.54-dev",
                body = "构建自 https://github.com/yaotutu/nanobot-android/commit/abc\n\nversionCode: 55",
                assetName = "app-universal-dev.apk",
                releaseName = "Nanobot Android 0.1.54-dev",
            ),
            channel = GitHubReleaseChannel.DEV,
        )

        assertEquals("0.1.54", release.versionName)
        assertEquals(55, release.versionCode)
        assertEquals("v0.1.54-dev", release.tagName)
    }

    @Test
    fun `dev release list selects highest versioned prerelease and ignores formal and draft releases`() {
        val formal = releaseJson(
            tag = "v0.1.99",
            body = "versionCode: 100",
            assetName = "app-universal-release.apk",
            releaseName = "Nanobot Android 0.1.99",
        )
        val draftPrerelease = """
            {
              "tag_name": "v0.1.88-dev",
              "name": "Nanobot Android 0.1.88-dev",
              "body": "versionCode: 89",
              "draft": true,
              "prerelease": true,
              "assets": [
                {
                  "name": "app-universal-dev.apk",
                  "browser_download_url": "https://github.com/yaotutu/nanobot-android/releases/download/v0.1.88-dev/app-universal-dev.apk",
                  "size": 1024
                }
              ]
            }
        """.trimIndent()
        val legacyDev = releaseJson(
            tag = "dev-latest",
            body = "versionCode: 54",
            assetName = "app-universal-dev.apk",
            releaseName = "Nanobot Android dev latest (0.1.53-dev)",
        )
        val newerDev = releaseJson(
            tag = "v0.1.55-dev",
            body = "versionCode: 56",
            assetName = "app-universal-dev.apk",
            releaseName = "Nanobot Android 0.1.55-dev",
        )

        val selected = GitHubReleaseParser.parseDevList(
            json = json,
            raw = "[$formal, $draftPrerelease, $legacyDev, $newerDev]",
        )

        assertEquals("v0.1.55-dev", selected.tagName)
        assertEquals("0.1.55", selected.versionName)
        assertEquals(56, selected.versionCode)
    }

    @Test
    fun `dev release list throws ReleaseNotFound when no valid prerelease exists`() {
        val formal = releaseJson(
            tag = "v0.1.38",
            body = "versionCode: 39",
            assetName = "app-universal-release.apk",
            releaseName = "NanobotKT 0.1.38",
        )

        assertThrows(GitHubReleaseException.ReleaseNotFound::class.java) {
            GitHubReleaseParser.parseDevList(json, "[$formal]")
        }
        assertThrows(GitHubReleaseException.ReleaseNotFound::class.java) {
            GitHubReleaseParser.parseDevList(json, "[]")
        }
    }

    @Test
    fun `fetchRelease for dev queries releases list endpoint and parses highest prerelease`() = runBlocking {
        val devEntry = releaseJson(
            tag = "v0.1.54-dev",
            body = "versionCode: 55",
            assetName = "app-universal-dev.apk",
            releaseName = "Nanobot Android 0.1.54-dev",
        )
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("/repos/yaotutu/nanobot-android/releases", request.url.encodedPath)
            assertEquals("20", request.url.queryParameter("per_page"))
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("[$devEntry]".toResponseBody())
                .build()
        }.build()

        val release = GitHubReleaseClient(client, json).fetchRelease(GitHubReleaseChannel.DEV)

        assertEquals("v0.1.54-dev", release.tagName)
        assertEquals("0.1.54", release.versionName)
        assertEquals(55, release.versionCode)
    }

    private fun releaseJson(
        tag: String,
        body: String,
        assetName: String,
        releaseName: String = "Nanobot Android release",
        repoPath: String = "yaotutu/nanobot-android",
    ): String = """
        {
          "tag_name": "$tag",
          "name": "$releaseName",
          "body": ${json.encodeToString(kotlinx.serialization.serializer<String>(), body)},
          "prerelease": ${tag == "dev-latest" || tag.endsWith("-dev")},
          "assets": [
            {
              "name": "$assetName",
              "browser_download_url": "https://github.com/$repoPath/releases/download/$tag/$assetName",
              "size": 1024
            }
          ]
        }
    """.trimIndent()
}
