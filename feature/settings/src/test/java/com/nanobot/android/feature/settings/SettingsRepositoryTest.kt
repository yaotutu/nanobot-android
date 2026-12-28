package com.nanobot.android.feature.settings

import com.nanobot.android.core.network.ApiCredentialProvider
import com.nanobot.android.core.network.GatewayEndpointProvider
import com.nanobot.android.core.network.GatewayApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import com.nanobot.android.core.network.await
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SettingsRepositoryTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun newerRefreshCannotBeOverwrittenByOlderResponse() = runBlocking {
        val firstStarted = CountDownLatch(1)
        val requestCount = AtomicInteger(0)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/settings" -> {
                    if (requestCount.incrementAndGet() == 1) {
                        firstStarted.countDown()
                        jsonResponse("""{"agent":{"model":"old"}}""")
                            .setBodyDelay(500, TimeUnit.MILLISECONDS)
                    } else {
                        jsonResponse("""{"agent":{"model":"new"}}""")
                    }
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = DefaultSettingsRepository(
            GatewayApiClient(
                OkHttpClient(),
                Json { ignoreUnknownKeys = true; explicitNulls = false },
                object : GatewayEndpointProvider {
                    override val baseUrl: String = server.url("/").toString()
                },
                object : ApiCredentialProvider {
                    override suspend fun tokenForRequest(): String = "test-api-token"
                    override suspend fun tokenAfterUnauthorized(rejectedToken: String): String = "test-api-token"
                },
            ),
        )

        val first = async(Dispatchers.IO) { repository.refresh() }
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS))

        val second = async(Dispatchers.IO) { repository.refresh() }
        withTimeout(2_000) { second.await() }
        withTimeout(2_000) { first.await() }

        assertEquals("new", repository.state.value.payload?.agent?.model)
    }

    @Test
    fun refreshFailureClearsLoadingAndExposesError() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/api/settings" -> MockResponse().setResponseCode(500).setBody("settings unavailable")
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = repository()
        repository.refresh()

        assertTrue(!repository.state.value.loading)
        assertEquals("settings unavailable", repository.state.value.error)
        assertNull(repository.state.value.payload)
    }

    @Test
    fun versionCheckSuccessStoresAllReturnedVersionFieldsWithoutRefreshingSettings() = runBlocking {
        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(requests) { requests += request }
                return if (request.requestUrl?.encodedPath == "/api/settings/version-check") {
                    jsonResponse(
                        """{"updateAvailable":{"currentVersion":"1.0.0","latestVersion":"1.1.0","pypiUrl":"https://pypi.org/project/nanobot"}}""",
                    )
                } else {
                    MockResponse().setResponseCode(404)
                }
            }
        }

        val repository = repository()
        repository.checkVersion()

        val update = repository.state.value.versionCheck?.updateAvailable
        assertEquals("1.0.0", update?.currentVersion)
        assertEquals("1.1.0", update?.latestVersion)
        assertEquals("https://pypi.org/project/nanobot", update?.pypiUrl)
        assertTrue(repository.state.value.pending.isEmpty())
        assertNull(repository.state.value.error)
        // 版本检查是独立动作，成功后不应隐式再次拉取整个 Settings payload。
        assertEquals(listOf("/api/settings/version-check"), synchronized(requests) {
            requests.mapNotNull { it.requestUrl?.encodedPath }
        })
    }

    @Test
    fun versionCheckFailureExposesErrorAndClearsPending() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.requestUrl?.encodedPath == "/api/settings/version-check") {
                    MockResponse()
                        .setResponseCode(500)
                        .setBody("version check failed")
                } else {
                    MockResponse().setResponseCode(404)
                }
        }

        val repository = repository()

        repository.checkVersion()

        // 版本检查不执行成功后的 refresh，单独覆盖该分支，确保失败路径仍统一写入
        // state.error，并在请求结束后移除 "version" pending 标记。
        assertEquals("version check failed", repository.state.value.error)
        assertTrue(repository.state.value.pending.isEmpty())
    }

    @Test
    fun resetIgnoresLateRefreshResponseAndCleanup() = runBlocking {
        val requestStarted = CountDownLatch(1)
        val responseRelease = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.requestUrl?.encodedPath) {
                    "/api/settings" -> {
                        requestStarted.countDown()
                        assertTrue(responseRelease.await(2, TimeUnit.SECONDS))
                        jsonResponse("""{"agent":{"model":"stale-refresh"}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
        }

        val repository = repository()
        val refresh = async(Dispatchers.IO) { repository.refresh() }
        assertTrue(requestStarted.await(2, TimeUnit.SECONDS))

        // refresh 已经把 loading 置为 true，但设置 payload 的旧响应仍被闩锁阻塞；此时模拟
        // logout/reset 切换会话，reset 必须立即清空 payload、loading、error 和 pending。
        assertTrue(repository.state.value.loading)
        repository.reset()
        assertEquals(SettingsUiState(), repository.state.value)

        // 放行 reset 前发出的旧 refresh。即使服务端正常返回 payload，响应写入和请求收尾
        // 都必须被会话代次拦截，不能再次恢复旧 payload/loading/error/pending 状态。
        responseRelease.countDown()
        withTimeout(2_000) { refresh.await() }

        assertEquals(SettingsUiState(), repository.state.value)
    }

    @Test
    fun resetClearsState() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/settings" -> jsonResponse("""{"agent":{"model":"loaded"}}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = DefaultSettingsRepository(
            GatewayApiClient(
                OkHttpClient(),
                Json { ignoreUnknownKeys = true; explicitNulls = false },
                object : GatewayEndpointProvider {
                    override val baseUrl: String = server.url("/").toString()
                },
                object : ApiCredentialProvider {
                    override suspend fun tokenForRequest(): String = "test-api-token"
                    override suspend fun tokenAfterUnauthorized(rejectedToken: String): String = "test-api-token"
                },
            ),
        )

        repository.refresh()
        assertEquals("loaded", repository.state.value.payload?.agent?.model)

        repository.reset()

        assertEquals(SettingsUiState(), repository.state.value)
    }


    private fun repository(): DefaultSettingsRepository = DefaultSettingsRepository(
        GatewayApiClient(
            OkHttpClient(),
            Json { ignoreUnknownKeys = true; explicitNulls = false },
            object : GatewayEndpointProvider {
                override val baseUrl: String = server.url("/").toString()
            },
            object : ApiCredentialProvider {
                override suspend fun tokenForRequest(): String = "test-api-token"
                override suspend fun tokenAfterUnauthorized(rejectedToken: String): String = "test-api-token"
            },
        ),
    )

    private fun jsonResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setBody(body)
}
