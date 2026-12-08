package com.nanobot.android.feature.settings

import com.nanobot.android.core.network.ApiCredentialProvider
import com.nanobot.android.core.network.GatewayEndpointProvider
import com.nanobot.android.core.network.GatewayApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import com.nanobot.android.core.network.GatewayMutationTransport
import com.nanobot.android.core.network.GatewayException
import com.nanobot.android.core.network.await
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
            Json { ignoreUnknownKeys = true; explicitNulls = false },
        )

        val first = async(Dispatchers.IO) { repository.refresh() }
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS))

        val second = async(Dispatchers.IO) { repository.refresh() }
        withTimeout(2_000) { second.await() }
        withTimeout(2_000) { first.await() }

        assertEquals("new", repository.state.value.payload?.agent?.model)
    }

    @Test
    fun webSearchPatchOmitsUnspecifiedFields() = runBlocking {
        val updateRequest = java.util.concurrent.atomic.AtomicReference<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/socket/settings.web_search.update" -> {
                    updateRequest.set(request)
                    jsonResponse("""{"agent":{"model":"updated"}}""")
                }
                "/api/settings" -> jsonResponse("""{"agent":{"model":"refreshed"}}""")
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = repository()
        repository.updateWebSearch(WebSearchSettingsUpdate(provider = "brave"))

        val query = updateRequest.get().fields()
        assertEquals("brave", query["provider"]?.scalar())
        assertNull(query["max_results"]?.scalar())
        assertNull(query["timeout"]?.scalar())
        assertNull(query["use_jina_reader"]?.scalar())
        assertEquals("refreshed", repository.state.value.payload?.agent?.model)
    }

    @Test
    fun explicitEmptyPatchValuesArePreservedAsQueryParameters() = runBlocking {
        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(requests) { requests += request }
                return when (request.requestUrl?.encodedPath) {
                    "/socket/settings.web_search.update" ->
                        jsonResponse("""{"agent":{"model":"web-empty"}}""")
                    "/socket/settings.agent.update" ->
                        jsonResponse("""{"agent":{"model":"settings-empty"}}""")
                    "/api/settings" -> jsonResponse("""{"agent":{"model":"refreshed"}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val repository = repository()
        repository.updateWebSearch(WebSearchSettingsUpdate(provider = "brave", apiKey = ""))
        repository.update(SettingsUpdate(botName = ""))

        val webQuery = synchronized(requests) {
            requests.first { it.requestUrl?.encodedPath == "/socket/settings.web_search.update" }
        }.fields()
        val settingsQuery = synchronized(requests) {
            requests.first { it.requestUrl?.encodedPath == "/socket/settings.agent.update" }
        }.fields()

        // 空字符串表示显式清除配置，不能被网络层当作“未提供”而丢弃。
        assertEquals("", webQuery["api_key"]?.scalar())
        assertEquals("", settingsQuery["bot_name"]?.scalar())
    }

    @Test
    fun imagePatchOmitsUnspecifiedFields() = runBlocking {
        val updateRequest = java.util.concurrent.atomic.AtomicReference<RecordedRequest>()
        server.dispatcher = settingsMutationDispatcher("/socket/settings.image_generation.update", updateRequest)

        val repository = repository()
        repository.updateImage(ImageGenerationSettingsUpdate(enabled = false))

        val query = updateRequest.get().fields()
        assertEquals("false", query["enabled"]?.scalar())
        assertNull(query["provider"]?.scalar())
        assertNull(query["model"]?.scalar())
        assertNull(query["default_aspect_ratio"]?.scalar())
        assertNull(query["default_image_size"]?.scalar())
        assertNull(query["max_images_per_turn"]?.scalar())
    }

    @Test
    fun transcriptionPatchOmitsUnspecifiedFields() = runBlocking {
        val updateRequest = java.util.concurrent.atomic.AtomicReference<RecordedRequest>()
        server.dispatcher = settingsMutationDispatcher("/socket/settings.transcription.update", updateRequest)

        val repository = repository()
        repository.updateTranscription(TranscriptionSettingsUpdate(enabled = false))

        val query = updateRequest.get().fields()
        assertEquals("false", query["enabled"]?.scalar())
        assertNull(query["provider"]?.scalar())
        assertNull(query["model"]?.scalar())
        assertNull(query["language"]?.scalar())
        assertNull(query["max_duration_sec"]?.scalar())
        assertNull(query["max_upload_mb"]?.scalar())
    }

    @Test
    fun imagePatchMapsEveryExplicitField() = runBlocking {
        val updateRequest = java.util.concurrent.atomic.AtomicReference<RecordedRequest>()
        server.dispatcher = settingsMutationDispatcher("/socket/settings.image_generation.update", updateRequest)

        repository().updateImage(
            ImageGenerationSettingsUpdate(
                enabled = true,
                provider = "openai",
                model = "gpt-image-1",
                defaultAspectRatio = "16:9",
                defaultImageSize = "1024x1024",
                maxImagesPerTurn = 4,
            ),
        )

        val query = updateRequest.get().fields()
        assertEquals("true", query["enabled"]?.scalar())
        assertEquals("openai", query["provider"]?.scalar())
        assertEquals("gpt-image-1", query["model"]?.scalar())
        assertEquals("16:9", query["default_aspect_ratio"]?.scalar())
        assertEquals("1024x1024", query["default_image_size"]?.scalar())
        assertEquals("4", query["max_images_per_turn"]?.scalar())
    }

    @Test
    fun transcriptionPatchMapsEveryExplicitField() = runBlocking {
        val updateRequest = java.util.concurrent.atomic.AtomicReference<RecordedRequest>()
        server.dispatcher = settingsMutationDispatcher("/socket/settings.transcription.update", updateRequest)

        repository().updateTranscription(
            TranscriptionSettingsUpdate(
                enabled = true,
                provider = "assemblyai",
                model = "best",
                language = "en",
                maxDurationSec = 300,
                maxUploadMb = 25,
            ),
        )

        val query = updateRequest.get().fields()
        assertEquals("true", query["enabled"]?.scalar())
        assertEquals("assemblyai", query["provider"]?.scalar())
        assertEquals("best", query["model"]?.scalar())
        assertEquals("en", query["language"]?.scalar())
        assertEquals("300", query["max_duration_sec"]?.scalar())
        assertEquals("25", query["max_upload_mb"]?.scalar())
    }

    @Test
    fun settingsUpdateMapsExplicitFieldsAndRefreshesPayload() = runBlocking {
        val updateRequest = java.util.concurrent.atomic.AtomicReference<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/socket/settings.agent.update" -> {
                    updateRequest.set(request)
                    jsonResponse("""{"agent":{"model":"mutation-result"}}""")
                }
                "/api/settings" -> jsonResponse("""{"agent":{"model":"refreshed-result"}}""")
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = repository()
        repository.update(
            SettingsUpdate(
                modelPreset = "preset-a",
                model = "model-a",
                provider = "provider-a",
                contextWindowTokens = 8_192,
                timezone = "Asia/Kolkata",
                botName = "bot-a",
                botIcon = "🤖",
                toolHintMaxLength = 320,
            ),
        )

        val query = updateRequest.get().fields()
        assertEquals("preset-a", query["model_preset"]?.scalar())
        assertEquals("model-a", query["model"]?.scalar())
        assertEquals("provider-a", query["provider"]?.scalar())
        assertEquals("8192", query["context_window_tokens"]?.scalar())
        assertEquals("Asia/Kolkata", query["timezone"]?.scalar())
        assertEquals("bot-a", query["bot_name"]?.scalar())
        assertEquals("🤖", query["bot_icon"]?.scalar())
        assertEquals("320", query["tool_hint_max_length"]?.scalar())
        assertEquals("refreshed-result", repository.state.value.payload?.agent?.model)
        assertTrue(repository.state.value.pending.isEmpty())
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
    fun webSearchUpdateFailureExposesErrorAndClearsPending() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.requestUrl?.encodedPath == "/socket/settings.web_search.update") {
                    MockResponse()
                        .setResponseCode(503)
                        .setBody("web search update failed")
                } else {
                    MockResponse().setResponseCode(404)
                }
        }

        val repository = repository()

        repository.updateWebSearch(WebSearchSettingsUpdate(provider = "brave"))

        // mutation 失败后必须把服务端错误暴露给 UI，同时 finally 必须清理 pending；
        // 否则对应设置区会永久停留在保存中状态，用户也无法判断失败原因。
        assertEquals("web search update failed", repository.state.value.error)
        assertTrue(repository.state.value.pending.isEmpty())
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
    fun resetIgnoresLateMutationResponseAndCleanup() = runBlocking {
        val requestStarted = CountDownLatch(1)
        val responseRelease = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.requestUrl?.encodedPath == "/socket/settings.web_search.update") {
                    requestStarted.countDown()
                    assertTrue(responseRelease.await(2, TimeUnit.SECONDS))
                    jsonResponse("""{"agent":{"model":"stale"}}""")
                } else {
                    MockResponse().setResponseCode(404)
                }
        }

        val repository = repository()
        val mutation = async(Dispatchers.IO) {
            repository.updateWebSearch(WebSearchSettingsUpdate(provider = "brave"))
        }
        assertTrue(requestStarted.await(2, TimeUnit.SECONDS))

        // logout/reset 发生在保存请求返回前；旧 mutation 不能恢复 payload、error 或 pending。
        repository.reset()
        responseRelease.countDown()
        withTimeout(2_000) { mutation.await() }

        assertEquals(SettingsUiState(), repository.state.value)
    }

    @Test
    fun oauthLogoutReplacesPayloadClearsOAuthAndRefreshesSettings() = runBlocking {
        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(requests) { requests += request }
                return when (request.requestUrl?.encodedPath) {
                    "/socket/settings.provider.oauth_login" -> jsonResponse(
                        """{"status":"pending","provider":"openai","flow_id":"flow-logout"}""",
                    )
                    "/socket/settings.provider.oauth_logout" -> jsonResponse(
                        """{"agent":{"model":"logout-result"}}""",
                    )
                    "/api/settings" -> jsonResponse(
                        """{"agent":{"model":"refreshed-after-logout"}}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val repository = repository()
        repository.oauthLogin("openai")
        assertEquals("flow-logout", repository.state.value.oauth?.flowId)

        repository.oauthLogout("openai")

        assertEquals("refreshed-after-logout", repository.state.value.payload?.agent?.model)
        assertNull(repository.state.value.oauth)
        assertTrue(repository.state.value.pending.isEmpty())
        assertNull(repository.state.value.error)
        val logoutRequest = synchronized(requests) {
            requests.first { it.requestUrl?.encodedPath == "/socket/settings.provider.oauth_logout" }
        }
        assertEquals("openai", logoutRequest.fields()["provider"]?.scalar())
        assertEquals(1, synchronized(requests) {
            requests.count { it.requestUrl?.encodedPath == "/api/settings" }
        })
    }

    @Test
    fun resetIgnoresLateRefreshStartedAfterMutationResponse() = runBlocking {
        val refreshStarted = CountDownLatch(1)
        val refreshRelease = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                when (request.requestUrl?.encodedPath) {
                    "/socket/settings.web_search.update" ->
                        jsonResponse("""{"agent":{"model":"mutation-result"}}""")
                    "/api/settings" -> {
                        refreshStarted.countDown()
                        assertTrue(refreshRelease.await(2, TimeUnit.SECONDS))
                        jsonResponse("""{"agent":{"model":"stale-after-reset"}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
        }

        val repository = repository()
        val mutation = async(Dispatchers.IO) {
            repository.updateWebSearch(WebSearchSettingsUpdate(provider = "brave"))
        }
        assertTrue(refreshStarted.await(2, TimeUnit.SECONDS))
        assertTrue(repository.state.value.loading)

        // mutation 已经成功，但其自动 refresh 仍在途；reset 必须让这个过期响应失效。
        repository.reset()
        assertEquals(SettingsUiState(), repository.state.value)
        refreshRelease.countDown()
        withTimeout(2_000) { mutation.await() }

        assertEquals(SettingsUiState(), repository.state.value)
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
            Json { ignoreUnknownKeys = true; explicitNulls = false },
        )

        repository.refresh()
        assertEquals("loaded", repository.state.value.payload?.agent?.model)

        repository.reset()

        assertEquals(SettingsUiState(), repository.state.value)
    }


    @Test
    fun providerUpdateSendsFlatProviderFields() = runBlocking {
        val requestRef = java.util.concurrent.atomic.AtomicReference<RecordedRequest>()
        server.dispatcher = settingsMutationDispatcher(
            path = "/socket/settings.provider.update",
            updateRequest = requestRef,
        )

        repository().updateProvider(
            ProviderUpdate(
                provider = "openai",
                displayName = "Open AI",
                apiKey = "secret-value",
                apiBase = "https://api.example.test/v1",
                apiType = "responses",
                proxy = "http://proxy.example.test",
            ),
        )

        val request = requestRef.get()
        assertEquals("openai", request.fields()["provider"]?.scalar())
        val encodedValues = request.fields().toString()
        assertTrue(encodedValues?.contains("apiKey") == true)
        assertTrue(encodedValues?.contains("https://api.example.test/v1") == true)
    }

    @Test
    fun oauthLoginStoresFlowAndCompleteSendsAuthorizationResponse() = runBlocking {
        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(requests) { requests += request }
                return when (request.requestUrl?.encodedPath) {
                    "/socket/settings.provider.oauth_login" -> jsonResponse(
                        """{"status":"pending","provider":"openai","flow_id":"flow-1","authorization_url":"https://login.example.test"}""",
                    )
                    "/socket/settings.provider.oauth_complete" -> jsonResponse(
                        """{"agent":{"model":"oauth-model"}}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val repository = repository()

        repository.oauthLogin("openai")
        assertEquals("flow-1", repository.state.value.oauth?.flowId)
        assertEquals("pending", repository.state.value.oauth?.status)

        repository.oauthComplete("openai", "flow-1", "auth-code")

        assertEquals("oauth-model", repository.state.value.payload?.agent?.model)
        assertNull(repository.state.value.oauth)
        val complete = requests.first { it.requestUrl?.encodedPath == "/socket/settings.provider.oauth_complete" }
        assertEquals("openai", complete.fields()["provider"]?.scalar())
        assertEquals("flow-1", complete.fields()["flow_id"]?.scalar())
        assertEquals("auth-code", complete.fields()["authorization_response"]?.scalar())
    }

    @Test
    fun networkSafetySendsBooleanAndModeAndRefreshesSettings() = runBlocking {
        val requestRef = java.util.concurrent.atomic.AtomicReference<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/socket/settings.network_safety.update" -> {
                    requestRef.set(request)
                    jsonResponse("""{"agent":{"model":"safe"}}""")
                }
                "/api/settings" -> jsonResponse("""{"agent":{"model":"refreshed-safe"}}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = repository()

        repository.networkSafety(local = true, mode = "strict")

        val query = requestRef.get().fields()
        assertEquals("true", query["webui_allow_local_service_access"]?.scalar())
        assertEquals("strict", query["webui_default_access_mode"]?.scalar())
        assertEquals("refreshed-safe", repository.state.value.payload?.agent?.model)
    }

    @Test
    fun modelConfigurationMutationsMapQueryFieldsAndJsonOrder() = runBlocking {
        val requests = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(requests) { requests += request }
                return when (request.requestUrl?.encodedPath) {
                    "/socket/settings.model_configuration.create",
                    "/socket/settings.model_configuration.update",
                    "/socket/settings.model_configuration.delete",
                    "/socket/settings.model_call_order.update" -> jsonResponse("""{"agent":{"model":"updated"}}""")
                    "/api/settings" -> jsonResponse("""{"agent":{"model":"refreshed"}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val repository = repository()

        repository.createModelConfiguration(
            ModelConfigurationCreate(
                label = "Fast model",
                name = "fast-model",
                model = "gpt-test",
                provider = "openai",
                maxTokens = 512,
                contextWindowTokens = 8_192,
                temperature = 0.2,
            ),
        )
        repository.updateModelConfiguration(ModelConfigurationUpdate(name = "fast-model", reasoningEffort = ""))
        repository.updateModelCallOrder(ModelCallOrderUpdate(listOf("fast-model", "default")))
        repository.deleteModelConfiguration("unused-model")

        val create = requests.first { it.requestUrl?.encodedPath == "/socket/settings.model_configuration.create" }.fields()
        assertEquals("Fast model", create["label"]?.scalar())
        assertEquals("fast-model", create["name"]?.scalar())
        assertEquals("512", create["max_tokens"]?.scalar())
        assertEquals("8192", create["context_window_tokens"]?.scalar())
        assertEquals("0.2", create["temperature"]?.scalar())

        val update = requests.first { it.requestUrl?.encodedPath == "/socket/settings.model_configuration.update" }.fields()
        assertEquals("", update["reasoning_effort"]?.scalar())
        val order = requests.first { it.requestUrl?.encodedPath == "/socket/settings.model_call_order.update" }.fields()
        assertEquals("[\"fast-model\",\"default\"]", order["order"]?.scalar())
        val delete = requests.first { it.requestUrl?.encodedPath == "/socket/settings.model_configuration.delete" }.fields()
        assertEquals("unused-model", delete["name"]?.scalar())
    }

    @Test
    fun modelConfigurationMigrationUsesEndpointAndReplacesFullPayload() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/socket/settings.model_configuration.migrate" -> jsonResponse(
                    """{
                      "model_presets": [{
                        "name": "legacy-primary",
                        "label": "Legacy primary",
                        "active": true,
                        "is_default": false,
                        "model": "gpt-test",
                        "provider": "openai"
                      }],
                      "model_call_order": ["legacy-primary"],
                      "model_call_order_editable": true
                    }""".trimIndent(),
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = repository()
        repository.migrateModelConfigurations()

        val request = server.takeRequest(2, TimeUnit.SECONDS)
            ?: error("migration request was not received")
        assertEquals("/socket/settings.model_configuration.migrate", request.requestUrl?.encodedPath)
        assertEquals(listOf("legacy-primary"), repository.state.value.payload?.modelCallOrder)
        assertTrue(repository.state.value.payload?.modelCallOrderEditable == true)
        assertEquals("legacy-primary", repository.state.value.payload?.modelPresets?.single()?.name)
        assertTrue(repository.state.value.pending.isEmpty())
    }

    @Test
    fun customProviderCreateUsesPrivateValuesHeader() = runBlocking {
        val requestRef = java.util.concurrent.atomic.AtomicReference<RecordedRequest>()
        server.dispatcher = settingsMutationDispatcher("/socket/settings.provider.create", requestRef)

        repository().createProvider(
            CustomProviderCreate(
                displayName = "My Gateway",
                apiBase = "https://provider.example.test/v1",
                apiKey = "secret-value",
                proxy = "http://proxy.example.test",
                thinkingStyle = "enable_thinking",
                extraHeaders = "{\"X-Tenant\":\"engineering\"}",
                extraBody = "{\"service_tier\":\"priority\"}",
                extraQuery = "{\"api-version\":\"2026-01-01\"}",
            ),
        )

        val request = requestRef.get()
        assertEquals("My Gateway", request.fields()["name"]?.scalar())
        val header = request.fields().toString()
        assertTrue(header?.contains("apiBase") == true)
        assertTrue(header?.contains("apiKey") == true)
        assertTrue(header?.contains("thinkingStyle") == true)
        assertTrue(header?.contains("extraHeaders") == true)
        assertTrue(header?.contains("extraBody") == true)
        assertTrue(header?.contains("extraQuery") == true)
        assertTrue(header?.contains("X-Tenant") == true)
        assertTrue(header?.contains("https://provider.example.test/v1") == true)
    }

    // 仅测试用：把动作和原始 JSON 送入同一 MockWebServer 记录器，便于验证次序和挂起期间的状态。
    private val mutationRecorder = GatewayMutationTransport { action, payload, _, _ ->
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(server.url("/socket/$action"))
                .post(payload.toString().toRequestBody())
                .build()
            OkHttpClient().newCall(request).await().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw GatewayException.Http(response.code, body)
                Json.parseToJsonElement(body)
            }
        }
    }

    private fun RecordedRequest.fields() = Json.parseToJsonElement(body.clone().readUtf8()).jsonObject

    private fun JsonElement.scalar(): String = if (this is JsonPrimitive) content else toString()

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
            mutationRecorder,
        ),
        Json { ignoreUnknownKeys = true; explicitNulls = false },
    )

    private fun settingsMutationDispatcher(
        path: String,
        updateRequest: java.util.concurrent.atomic.AtomicReference<RecordedRequest>,
    ): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
            path -> {
                updateRequest.set(request)
                jsonResponse("""{"agent":{"model":"updated"}}""")
            }
            "/api/settings" -> jsonResponse("""{"agent":{"model":"refreshed"}}""")
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun jsonResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setBody(body)
}
