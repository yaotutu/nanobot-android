package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.data.DefaultChatRepository
import com.nanobot.android.feature.chat.model.ModelCatalogStatus
import com.nanobot.android.feature.chat.timeline.ChatTimelineItem
import com.nanobot.android.feature.chat.timeline.buildChatTimelineItems
import com.nanobot.android.core.model.GatewayProfileProvider
import com.nanobot.android.core.model.GatewayRuntimeSnapshot
import com.nanobot.android.core.model.GatewayRuntimeSnapshotProvider
import com.nanobot.android.core.model.IngressLimitsProvider
import com.nanobot.android.core.model.OutboundMedia
import com.nanobot.android.core.model.UiMessage
import com.nanobot.android.core.model.WebUiThreadPayload
import com.nanobot.android.core.model.WorkspaceAccessMode
import com.nanobot.android.core.model.WorkspaceScope
import com.nanobot.android.core.model.WorkspacesPayload
import com.nanobot.android.core.network.ApiCredentialProvider
import com.nanobot.android.core.network.GatewayEndpointProvider
import com.nanobot.android.core.network.GatewayApiClient
import com.nanobot.android.core.persistence.SidebarStartupSnapshot
import com.nanobot.android.core.persistence.StartupCacheStore
import com.nanobot.android.core.persistence.StoredChatThreadSnapshot
import com.nanobot.android.core.persistence.StoredSidebarStartupSnapshot
import com.nanobot.android.core.transport.NanobotTransport
import com.nanobot.android.core.transport.WebSocketCredentialProvider
import com.nanobot.android.core.transport.TransportStatus
import com.nanobot.android.core.workspace.WorkspaceAccessProvider
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DefaultChatRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var httpClient: OkHttpClient
    private lateinit var transport: NanobotTransport
    private lateinit var currentRepository: DefaultChatRepository
    private val modelCommands = Channel<JsonObject>(Channel.UNLIMITED)
    private val modelCommandSocket = CompletableDeferred<WebSocket>()
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        httpClient = OkHttpClient()
        transport = NanobotTransport(
            client = httpClient,
            json = json,
            credentials = TestCredentials(server.url("/ws").toString()),
        )
    }

    @After
    fun tearDown() {
        transport.close()
        httpClient.dispatcher.executorService.shutdownNow()
        httpClient.connectionPool.evictAll()
        server.shutdown()
    }

    @Test
    fun `openSession requests latest thread with encoded path and query and publishes state`() = runBlocking {
        val sessionKey = "webui:folder /中文?"
        val requestRef = AtomicReference<RecordedRequest>()
        server.dispatcher = threadDispatcher { request ->
            requestRef.set(request)
            jsonResponse(
                """
                {
                  "schemaVersion": 1,
                  "sessionKey": "$sessionKey",
                  "messages": [
                    {"id":"latest-1","role":"user","content":"hello","createdAt":1}
                  ],
                  "page": {"before_cursor":"before-1","has_more_before":true,"user_message_offset":1}
                }
                """.trimIndent(),
            )
        }

        val repository = newRepository()
        repository.openSession(sessionKey, "chat-latest")

        val loaded = awaitState {
            it.sessionKey == sessionKey && !it.loading && it.messages.map { message -> message.id } == listOf("latest-1")
        }
        val request = requestRef.get()

        assertEquals("chat-latest", loaded.chatId)
        assertFalse(loaded.loading)
        assertEquals(listOf("latest-1"), loaded.messages.map { it.id })
        assertTrue(loaded.hasMoreBefore)
        assertEquals("before-1", loaded.beforeCursor)
        // sessionKey 里的斜杠、空格、中文和问号都必须留在 path segment 中，不能改变路由边界。
        assertEquals(
            "/api/sessions/webui%3Afolder%20%2F%E4%B8%AD%E6%96%87%3F/webui-thread",
            request.path?.substringBefore('?'),
        )
        assertEquals("160", request.requestUrl?.queryParameter("limit"))
        assertEquals("latest", request.requestUrl?.queryParameter("direction"))
        assertNull(request.requestUrl?.queryParameter("before"))
    }

    @Test
    fun `cached settled thread renders before authentication and equivalent remote data keeps message identity`() = runBlocking {
        val sessionKey = "webui:cached"
        val cachedPayload = cachedThread(sessionKey, "cached-message")
        val cache = FakeStartupCacheStore().apply {
            threads["profile-a" to sessionKey] = StoredChatThreadSnapshot(
                sessionKey = sessionKey,
                chatId = "cached-chat",
                payload = cachedPayload,
                contentHash = "cached-hash",
                savedAtEpochMillis = 1L,
            )
        }
        val threadRequests = AtomicInteger(0)
        server.dispatcher = threadDispatcher {
            threadRequests.incrementAndGet()
            jsonResponse(
                """{
                  "schemaVersion":1,
                  "sessionKey":"$sessionKey",
                  "savedAt":"2026-08-26T10:00:00Z",
                  "messages":[{"id":"cached-message","role":"user","content":"cached-message","createdAt":1}]
                }""".trimIndent(),
            )
        }
        val repository = newRepository(cache = cache, profileId = "profile-a")

        repository.openSession(sessionKey, "cached-chat")
        val cachedState = awaitState { !it.loading && it.messages.singleOrNull()?.id == "cached-message" }
        val cachedMessages = cachedState.messages
        // Bootstrap 前只允许读取 Room；即使 MockWebServer 可用，也不能提前发 HTTP。
        assertEquals(0, threadRequests.get())

        repository.onAuthenticated(1L)
        // 等价远端快照刻意不发布新的 StateFlow 对象，因此轮询请求计数而不是等待状态流再次 emit。
        withTimeout(ASYNC_STATE_TIMEOUT_MS) {
            while (threadRequests.get() < 1) delay(10)
        }

        assertSame(cachedMessages, repository.state.value.messages)
        assertEquals(0, cache.chatSaveCount.get())
    }

    @Test
    fun `settled remote thread clears stale streaming flags and remains available offline`() = runBlocking {
        val sessionKey = "webui:stale-streaming"
        val cacheLoadStarted = CountDownLatch(1)
        val releaseCacheLoad = CountDownLatch(1)
        val cache = FakeStartupCacheStore().apply {
            beforeChatLoadReturn = {
                cacheLoadStarted.countDown()
                check(releaseCacheLoad.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    "cache_restore_release_timeout"
                }
            }
        }
        val threadRequests = AtomicInteger(0)
        server.dispatcher = threadDispatcher {
            threadRequests.incrementAndGet()
            jsonResponse(
                """{
                  "schemaVersion":1,
                  "sessionKey":"$sessionKey",
                  "messages":[{
                    "id":"settled-assistant","role":"assistant","content":"done","createdAt":1,
                    "isStreaming":true,"reasoningStreaming":true,"turnId":"turn-done"
                  }]
                }""".trimIndent(),
            )
        }
        val repository = newRepository(cache = cache, profileId = "profile-a")

        repository.openSession(sessionKey, "settled-chat")
        assertTrue(cacheLoadStarted.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        // 固定复现 openSession 的 Room 恢复与 onAuthenticated 交错：认证路径先发出首轮请求后，
        // 才允许本地恢复继续。两条路径必须事先协商刷新所有权，不能各自再发一次 latest 请求。
        repository.onAuthenticated(1L)
        releaseCacheLoad.countDown()
        val online = awaitState {
            !it.loading && it.messages.singleOrNull()?.id == "settled-assistant"
        }

        // active_turn_id 缺失是服务端对 settled 的规范结论；历史消息残留的 streaming 标记
        // 必须在进入 UI 和 Room 前清空，否则在线会显示幽灵活动，离线冷启动也拿不到快照。
        assertNull(online.messages.single().isStreaming)
        assertNull(online.messages.single().reasoningStreaming)
        withTimeout(ASYNC_STATE_TIMEOUT_MS) {
            while (cache.chatSaveCount.get() < 1) delay(10)
        }
        val stored = requireNotNull(cache.threads["profile-a" to sessionKey])
        assertNull(stored.payload.messages.single().isStreaming)
        assertNull(stored.payload.messages.single().reasoningStreaming)

        repository.reset()
        // 生产组合根在 reset 后立即关闭 Transport；测试也保持同一顺序，避免旧连接状态
        // 额外触发一次在线 canonical refresh，污染“仅从 Room 恢复”的断言窗口。
        transport.close()
        repository.openSession(sessionKey, "settled-chat")
        val offline = awaitState {
            !it.loading && it.messages.singleOrNull()?.id == "settled-assistant"
        }
        assertNull(offline.activeTurnId)
        assertEquals(1, threadRequests.get())
    }

    @Test
    fun `active remote thread is never cached and missing remote thread deletes stale cache`() = runBlocking {
        val activeSession = "webui:active"
        val releaseNotFound = CountDownLatch(1)
        val cacheDeleted = CountDownLatch(1)
        val cache = FakeStartupCacheStore().apply {
            afterChatDelete = { cacheDeleted.countDown() }
        }
        server.dispatcher = threadDispatcher { request ->
            when {
                request.path?.contains("webui%3Aactive") == true -> jsonResponse(
                    """{
                      "schemaVersion":1,
                      "sessionKey":"$activeSession",
                      "active_turn_id":"turn-1",
                      "messages":[{
                        "id":"streaming","role":"assistant","content":"partial","createdAt":1,
                        "isStreaming":true,"turnId":"turn-1"
                      }]
                    }""".trimIndent(),
                )
                else -> {
                    // 等测试看到缓存态再返回 404，避免 StateFlow 合并过快的状态而漏掉断言窗口。
                    check(releaseNotFound.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                        "cached thread was not observed before the 404 response"
                    }
                    MockResponse().setResponseCode(404)
                }
            }
        }
        val repository = newRepository(cache = cache, profileId = "profile-a")
        repository.openSession(activeSession, "active-chat")
        repository.onAuthenticated(1L)
        awaitState { it.sessionKey == activeSession && !it.loading && it.activeTurnId == "turn-1" }
        assertEquals(0, cache.chatSaveCount.get())

        val missingSession = "webui:missing"
        cache.threads["profile-a" to missingSession] = StoredChatThreadSnapshot(
            sessionKey = missingSession,
            chatId = "missing-chat",
            payload = cachedThread(missingSession, "stale"),
            contentHash = "stale-hash",
            savedAtEpochMillis = 1L,
        )
        try {
            repository.openSession(missingSession, "missing-chat")
            awaitState { it.sessionKey == missingSession && it.messages.singleOrNull()?.id == "stale" }
        } finally {
            // 即使中间态断言超时，也要解锁 MockWebServer 请求，避免测试清理阶段被挂住。
            releaseNotFound.countDown()
        }
        awaitState { it.sessionKey == missingSession && !it.loading && it.messages.isEmpty() }
        // UI 清空先于磁盘删除，等待存储副作用完成再检查实际删除范围。
        assertTrue(cacheDeleted.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        // openSession 与 Transport 恢复协调器都可能观察到同一个 404；删除缓存本身是幂等操作，
        // 测试只约束所有删除都指向当前 profile/session，并确认旧快照已经不可再恢复。
        assertEquals(setOf("profile-a" to missingSession), cache.deletedThreads.toSet())
        assertNull(cache.threads["profile-a" to missingSession])
    }

    @Test
    fun `old profile remote response cannot populate an identical new profile session`() = runBlocking {
        val sessionKey = "webui:shared-key"
        val requestStarted = CountDownLatch(1)
        val releaseOldResponse = CountDownLatch(1)
        val releaseNewResponse = CountDownLatch(1)
        val requestCount = AtomicInteger(0)
        val profileId = AtomicReference("profile-a")
        server.dispatcher = threadDispatcher {
            if (requestCount.incrementAndGet() == 1) {
                requestStarted.countDown()
                check(releaseOldResponse.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    "old profile response was not released"
                }
                jsonResponse(threadPayload(sessionKey, messageId = "profile-a-message", before = null))
            } else {
                // Transport/显式刷新可能已经在 canonical Mutex 后排队。把新 profile 的合法请求保持
                // 在途，确保断言观察窗口内只有第一条旧响应有机会写入，而不是被后续 404 掩盖。
                check(releaseNewResponse.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    "new profile response was not released"
                }
                jsonResponse(threadPayload(sessionKey, messageId = "profile-b-message", before = null))
            }
        }
        val repository = newRepository(
            cache = FakeStartupCacheStore(),
            profileProvider = object : GatewayProfileProvider {
                override fun currentProfileId(): String = profileId.get()
            },
        )

        repository.openSession(sessionKey, "shared-chat")
        repository.onAuthenticated(1L)
        assertTrue(requestStarted.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS))

        // 模拟 Gateway 切换后新账号碰巧复用了同一 sessionKey/chatId。旧请求仍在服务器等待，
        // reset 与 profileId 核验必须共同保证它返回后不能通过“会话标识相同”的检查。
        profileId.set("profile-b")
        repository.reset()
        // 生产组合根在 Repository reset 后会立即关闭旧 Transport；测试也保持同一顺序，避免旧连接的
        // dirty 恢复协调器为新 profile 合法发起第二个 HTTP 请求，混淆“旧响应不得串写”的单一断言。
        transport.close()
        repository.openSession(sessionKey, "shared-chat")
        releaseOldResponse.countDown()
        try {
            delay(200)

            assertEquals("profile-b", profileId.get())
            assertEquals(sessionKey, repository.state.value.sessionKey)
            assertTrue(repository.state.value.messages.isEmpty())
            assertTrue(repository.state.value.loading)
        } finally {
            // 无论断言是否通过都释放可能已经排队的新 profile 请求，避免 MockWebServer teardown 等待。
            releaseNewResponse.countDown()
        }
    }

    @Test
    fun `response from first opening cannot populate same session after switching away and back`() = runBlocking {
        val key = "webui:reopened"
        val requestStarted = CountDownLatch(1)
        val releaseOldResponse = CountDownLatch(1)
        val releaseFollowingResponses = CountDownLatch(1)
        val followingRequestStarted = CountDownLatch(1)
        val requestCount = AtomicInteger(0)
        server.dispatcher = threadDispatcher {
            if (requestCount.incrementAndGet() == 1) {
                requestStarted.countDown()
                check(releaseOldResponse.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                jsonResponse(threadPayload(key, messageId = "obsolete-opening", before = null))
            } else {
                // 保持后续请求在途，避免新的快照覆盖错误写入后让断言误通过。
                followingRequestStarted.countDown()
                check(releaseFollowingResponses.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                jsonResponse(threadPayload(key, messageId = "fresh-opening", before = null))
            }
        }
        val repository = newRepository(cache = FakeStartupCacheStore(), profileId = "profile-a")
        repository.openSession(key, "chat-a")
        repository.onAuthenticated(1L)
        try {
            assertTrue(requestStarted.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
            repository.openSession("webui:other", "chat-b")
            repository.openSession(key, "chat-a")
            releaseOldResponse.countDown()
            assertTrue(followingRequestStarted.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
            assertTrue(repository.state.value.messages.isEmpty())
            assertTrue(repository.state.value.loading)
        } finally {
            releaseOldResponse.countDown()
            releaseFollowingResponses.countDown()
        }
    }

    @Test
    fun `remote missing result wins when cached load completes late`() = runBlocking {
        val sessionKey = "webui:late-cache"
        val cacheLoadStarted = CountDownLatch(1)
        val releaseCacheLoad = CountDownLatch(1)
        val cache = FakeStartupCacheStore().apply {
            threads["profile-a" to sessionKey] = StoredChatThreadSnapshot(
                sessionKey = sessionKey,
                chatId = "late-chat",
                payload = cachedThread(sessionKey, "stale-message"),
                contentHash = "stale-hash",
                savedAtEpochMillis = 1L,
            )
            beforeChatLoadReturn = {
                cacheLoadStarted.countDown()
                check(releaseCacheLoad.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    "delayed cache load was not released"
                }
            }
        }
        server.dispatcher = threadDispatcher { MockResponse().setResponseCode(404) }
        val repository = newRepository(cache = cache, profileId = "profile-a")

        repository.openSession(sessionKey, "late-chat")
        assertTrue(cacheLoadStarted.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
        repository.onAuthenticated(1L)
        awaitState { it.sessionKey == sessionKey && !it.loading && it.messages.isEmpty() }

        // 远端 404 已经成为当前会话的 canonical 结论。此时才释放早先读到的 Room 快照，
        // 它也只能被代次保护丢弃，不能让已删除的历史在 UI 中“复活”。
        releaseCacheLoad.countDown()
        delay(100)
        assertTrue(repository.state.value.messages.isEmpty())
        assertNull(cache.threads["profile-a" to sessionKey])
    }

    @Test
    fun `model command targets the session that started it and ignores failure after switching away`() = runBlocking {
        val socket = connectModelCommandSocket()
        val repository = newRepository()
        repository.openSession("websocket:a", "a", modelPreset = "original-a")
        val switchSession = async(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            // 在 pending 首次发布时立即切会话，稳定复现展示状态写入与读取命令目标之间的交错。
            repository.state.first { it.model.pendingPreset == "fast" }
            repository.openSession("websocket:b", "b", modelPreset = "original-b")
        }
        val change = async { runCatching { repository.changeModelPreset("fast") } }
        val frame = receiveModelCommand()

        switchSession.await()
        assertEquals("a", frame.getValue("chat_id").jsonPrimitive.content)
        assertEquals("/model fast", frame.getValue("content").jsonPrimitive.content)
        assertNull(repository.state.value.model.pendingPreset)
        replyToModelCommand(socket, frame, failed = true)
        assertTrue(withTimeout(ASYNC_STATE_TIMEOUT_MS) { change.await() }.isFailure)
        assertEquals("original-b", repository.state.value.model.activePreset)
        assertNull(repository.state.value.model.error)
    }

    @Test
    fun `late model failure cannot clear a new request after reopening the same session`() = runBlocking {
        val socket = connectModelCommandSocket()
        val repository = newRepository()
        repository.openSession("websocket:a", "a", modelPreset = "original-a")
        val old = async { runCatching { repository.changeModelPreset("old") } }
        val oldFrame = receiveModelCommand()

        // A → B → A 时 key/chatId 恢复原值，只有打开代次能区分两次请求。
        repository.openSession("websocket:b", "b", modelPreset = "original-b")
        repository.openSession("websocket:a", "a", modelPreset = "original-a")
        val current = async { repository.changeModelPreset("current") }
        val currentFrame = receiveModelCommand()
        replyToModelCommand(socket, oldFrame, failed = true)
        assertTrue(withTimeout(ASYNC_STATE_TIMEOUT_MS) { old.await() }.isFailure)
        assertEquals("current", repository.state.value.model.pendingPreset)
        assertNull(repository.state.value.model.error)

        replyToModelCommand(socket, currentFrame, failed = false)
        withTimeout(ASYNC_STATE_TIMEOUT_MS) { current.await() }
        assertEquals("current", repository.state.value.model.activePreset)
        assertNull(repository.state.value.model.pendingPreset)
    }

    @Test
    fun `model failure pauses queue until the official recovery decision resolves`() = runBlocking {
        val socket = connectModelCommandSocket()
        val repository = newRepository()
        repository.openSession("websocket:a", "a", modelPreset = "original-a")
        assertTrue(socket.send("""{"event":"attached","chat_id":"a"}"""))
        awaitState { !it.loading && it.recoveryConnectionGeneration != null }
        assertTrue(socket.send("""{"event":"retry_status","chat_id":"a","turn_id":"t","state":"waiting","attempt":2,"max_attempts":3,"retry_after_s":5,"error_kind":"rate_limit"}"""))
        awaitState { it.modelRetry?.event?.attempt == 2 }
        assertTrue(socket.send("""{"event":"turn_end","chat_id":"a","turn_id":"t","outcome":"failed","failure_kind":"model","failure_error_kind":"rate_limit","failure_attempts":3}"""))
        val failure = awaitState { it.turnFailure?.errorKind == "rate_limit" }
        // 失败终态与队首门禁同帧可见；既有时间线加载与送达错误字段不被复用。
        assertTrue(failure.blocksQueuedSend)
        assertNull(failure.modelRetry)
        assertNull(failure.error)
        repository.dismissTurnFailure(checkNotNull(failure.turnFailure))
        assertNull(repository.state.value.turnFailure)
        assertTrue(repository.state.value.blocksQueuedSend)

        // 模拟重新挂接时的服务端快照，同一失败仍可恢复。
        assertTrue(socket.send("""{"event":"attached","chat_id":"a","recovery_state":{"recovery_id":"r","status":"awaiting_user","reason":"model_request_failed","failure_error_kind":"rate_limit"}}"""))
        val restored = awaitState { it.recovery?.id == "r" && it.recoveryConnectionGeneration != null }
        assertTrue(restored.blocksQueuedSend)
        val continuation = async { repository.resolveRecovery("r", resume = true) }
        val frame = receiveModelCommand()
        assertEquals("recovery.continue", frame.getValue("action").jsonPrimitive.content)
        assertEquals("a", frame.getValue("payload").jsonObject.getValue("chat_id").jsonPrimitive.content)
        assertEquals("r", frame.getValue("payload").jsonObject.getValue("recovery_id").jsonPrimitive.content)
        val requestId = frame.getValue("request_id")
        // 终态广播可以早于操作回执。较晚的 resuming 回执不能把已恢复的会话退回处理中。
        assertTrue(socket.send("""{"event":"recovery_state","chat_id":"a","recovery_id":"r","status":"recovered","reason":"continued"}"""))
        awaitState { it.recoveryActionPending && it.recovery == null }
        assertTrue(socket.send("""{"event":"webui_response","request_id":$requestId,"ok":true,"result":{"recovery_id":"r","status":"resuming"}}"""))
        continuation.await()
        assertNull(repository.state.value.recovery)
        assertFalse(repository.state.value.blocksQueuedSend)

        // Gateway 缺少可继续上下文时仍允许关闭；不能向服务端提交继续或额外发送原消息。
        assertTrue(socket.send("""{"event":"recovery_state","chat_id":"a","recovery_id":"r2","status":"awaiting_user","can_continue":false}"""))
        awaitState { it.recovery?.id == "r2" }
        repository.resolveRecovery("r2", resume = true)
        assertNull(modelCommands.tryReceive().getOrNull())
        val dismissal = async { repository.resolveRecovery("r2", resume = false) }
        val dismissFrame = receiveModelCommand()
        assertEquals("recovery.dismiss", dismissFrame.getValue("action").jsonPrimitive.content)
        val dismissId = dismissFrame.getValue("request_id")
        assertTrue(socket.send("""{"event":"webui_response","request_id":$dismissId,"ok":true,"result":{"recovery_id":"r2","status":"recovered","reason":"dismissed"}}"""))
        dismissal.await()
        assertFalse(repository.state.value.blocksQueuedSend)
        assertNull(modelCommands.tryReceive().getOrNull())
    }

    @Test
    fun `model error message without command confirmation leaves the previous model selected`() = runBlocking {
        val socket = connectModelCommandSocket()
        val repository = newRepository()
        repository.openSession("websocket:a", "a", modelPreset = "original-a")
        val change = async { runCatching { repository.changeModelPreset("fast") } }
        val frame = receiveModelCommand()
        val chatId = frame.getValue("chat_id")
        val turnId = frame.getValue("turn_id")
        // 旧逻辑会把这一帧当成成功，即使 Gateway 正文是在说明配置或命令错误。
        assertTrue(socket.send("""{"event":"message","chat_id":$chatId,"turn_id":$turnId,"text":"Unavailable preset"}"""))
        assertTrue(withTimeout(ASYNC_STATE_TIMEOUT_MS) { change.await() }.isFailure)
        assertEquals("original-a", repository.state.value.model.activePreset)
    }

    @Test
    fun `opening the model picker refreshes configured presets and exposes failures`() = runBlocking {
        val presetName = AtomicReference<String?>("initial")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.requestUrl?.encodedPath != "/api/settings") return MockResponse().setResponseCode(404)
                val name = presetName.get() ?: return MockResponse().setResponseCode(503)
                return jsonResponse("""{"model_presets":[{"name":"$name","active":false,"is_default":false,"model":"qa-model","provider":"qa"}]}""")
            }
        }
        val repository = newRepository()
        repository.onAuthenticated(1L)
        awaitState { it.model.presets.singleOrNull()?.name == "initial" }

        // Gateway 配置可能由其他端改变，重开选择器必须看到新目录；失败时保留快照供查看并允许重试。
        presetName.set(null)
        repository.refreshModelCatalog()
        val failed = awaitState { it.model.catalogStatus == ModelCatalogStatus.Failed }
        assertEquals("initial", failed.model.presets.single().name)
        presetName.set("updated")
        repository.refreshModelCatalog()
        val updated = awaitState { it.model.catalogStatus == ModelCatalogStatus.Ready }
        assertEquals("updated", updated.model.presets.single().name)
    }

    @Test
    fun `first message waits for gateway confirmation of the chosen draft model`() = runBlocking {
        val socket = connectModelCommandSocket(createdChatId = "created")
        val repository = newRepository()
        repository.startNewTopic()
        repository.changeModelPreset("draft-preset")
        val send = async { repository.send("synthetic first message") }

        val command = receiveModelCommand()
        assertEquals("created", command.getValue("chat_id").jsonPrimitive.content)
        assertEquals("/model draft-preset", command.getValue("content").jsonPrimitive.content)
        // 在结构化回执之前既不切换当前会话，也不中途用 Gateway 默认模型发送正文。
        assertNull(repository.state.value.chatId)
        assertNull(modelCommands.tryReceive().getOrNull())
        replyToModelCommand(socket, command, failed = false)
        val message = receiveModelCommand()
        assertEquals("synthetic first message", message.getValue("content").jsonPrimitive.content)
        val turnId = message.getValue("turn_id")
        assertTrue(socket.send("""{"event":"message_accepted","chat_id":"created","turn_id":$turnId}"""))
        assertEquals(ChatSendOutcome.Accepted, withTimeout(ASYNC_STATE_TIMEOUT_MS) { send.await() })
        assertEquals("draft-preset", repository.state.value.model.activePreset)
    }

    @Test
    fun `new topic preset stays local until there is a chat id`() = runBlocking {
        val repository = newRepository()
        repository.startNewTopic()

        // 无远端会话时直接记录草稿选择，不会等待 Socket 或注册在途命令。
        repository.changeModelPreset("draft-preset")
        assertEquals("draft-preset", repository.state.value.model.activePreset)
        assertNull(repository.state.value.model.pendingPreset)
        repository.openSession("websocket:a", "a", modelPreset = "session-preset")
        assertEquals("session-preset", repository.state.value.model.activePreset)
    }

    @Test
    fun `background model projection cannot overwrite a concurrently opened session`() = runBlocking<Unit> {
        val sessionKey = "webui:atomic-model"
        val runtimeSnapshotProvider = BlockingRuntimeSnapshotProvider()
        server.dispatcher = threadDispatcher {
            jsonResponse(threadPayload(sessionKey, messageId = "atomic-message", before = null))
        }

        val repository = newRepository(runtimeSnapshotProvider = runtimeSnapshotProvider)
        try {
            // 先让 Transport 状态 collector 读取旧的空会话，并阻塞在模型信息读取中。
            // 随后打开真实会话，稳定复现旧实现“后台 copy 回灌旧 ChatUiState”的竞态窗口。
            assertTrue(runtimeSnapshotProvider.firstReadStarted.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
            repository.openSession(sessionKey, "atomic-chat")
            assertEquals(sessionKey, repository.state.value.sessionKey)

            runtimeSnapshotProvider.releaseFirstRead.countDown()
            val projected = awaitState {
                it.model.displayLabel == BlockingRuntimeSnapshotProvider.CURRENT_MODEL ||
                    it.model.displayLabel == BlockingRuntimeSnapshotProvider.STALE_MODEL
            }

            // 原子 update 在 CAS 冲突后必须基于新会话重新计算模型，因此只能得到 CURRENT_MODEL；
            // 如果仍使用 value = stale.copy(...)，这里会得到 STALE_MODEL 且 sessionKey 被清空。
            assertEquals(BlockingRuntimeSnapshotProvider.CURRENT_MODEL, projected.model.displayLabel)
            assertEquals(sessionKey, projected.sessionKey)
            assertEquals("atomic-chat", projected.chatId)
            awaitState { it.sessionKey == sessionKey && !it.loading }
        } finally {
            // 前置断言失败时也释放后台 collector，避免阻塞线程污染后续测试。
            runtimeSnapshotProvider.releaseFirstRead.countDown()
        }
    }

    @Test
    fun `loadFilePreview uses encoded session path and file query`() = runBlocking {
        val sessionKey = "webui:folder /中文?"
        val requestRef = AtomicReference<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.substringBefore('?')?.endsWith("/webui-thread") == true ->
                    jsonResponse(threadPayload(sessionKey, messageId = "initial", before = null, hasMoreBefore = false))
                request.path?.substringBefore('?')?.endsWith("/file-preview") == true -> {
                    requestRef.set(request)
                    jsonResponse(
                        """{
                          "path":"/workspace/src/main.kt",
                          "display_path":"src/main.kt",
                          "project_path":"/workspace",
                          "language":"kotlin",
                          "content":"fun main() {}",
                          "size":13,
                          "truncated":false
                        }""".trimIndent(),
                    )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = newRepository()
        repository.openSession(sessionKey, "chat-preview")
        awaitState { it.sessionKey == sessionKey && !it.loading }

        repository.loadFilePreview("/workspace/src/main.kt")
        val loaded = awaitState { it.filePreview?.content == "fun main() {}" && !it.filePreviewLoading }
        val request = requestRef.get()

        assertEquals("chat-preview", loaded.chatId)
        assertEquals("src/main.kt", loaded.filePreview?.displayPath)
        assertEquals(
            "/api/sessions/webui%3Afolder%20%2F%E4%B8%AD%E6%96%87%3F/file-preview",
            request.path?.substringBefore('?'),
        )
        assertEquals("/workspace/src/main.kt", request.requestUrl?.queryParameter("path"))
    }

    @Test
    fun `late preview response from an older request cannot overwrite a newer file in the same session`() = runBlocking {
        val sessionKey = "webui:same-session"
        val firstStarted = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val requestCount = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.substringBefore('?')?.endsWith("/webui-thread") == true ->
                    jsonResponse(threadPayload(sessionKey, messageId = "initial", before = null, hasMoreBefore = false))
                request.path?.substringBefore('?')?.endsWith("/file-preview") == true -> {
                    if (requestCount.incrementAndGet() == 1) {
                        firstStarted.countDown()
                        assertTrue(releaseFirst.await(2, TimeUnit.SECONDS))
                        jsonResponse(filePreviewJson("old.kt", "old content"))
                    } else {
                        secondStarted.countDown()
                        jsonResponse(filePreviewJson("new.kt", "new content"))
                    }
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = newRepository()
        repository.openSession(sessionKey, "chat-same")
        awaitState { it.sessionKey == sessionKey && !it.loading }

        repository.loadFilePreview("/workspace/old.kt")
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS))
        repository.loadFilePreview("/workspace/new.kt")
        assertTrue(secondStarted.await(2, TimeUnit.SECONDS))
        awaitState { it.filePreview?.displayPath == "new.kt" && !it.filePreviewLoading }

        releaseFirst.countDown()
        delay(100)

        assertEquals("new.kt", repository.state.value.filePreview?.displayPath)
        assertEquals("new content", repository.state.value.filePreview?.content)
    }

    @Test
    fun `late file preview response cannot write into a newly opened session`() = runBlocking {
        val firstSession = "webui:first"
        val secondSession = "webui:second"
        val previewStarted = CountDownLatch(1)
        val releasePreview = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.substringBefore('?')?.endsWith("/file-preview") == true -> {
                    previewStarted.countDown()
                    releasePreview.await(2, TimeUnit.SECONDS)
                    jsonResponse(
                        """{
                          "path":"/workspace/old.kt",
                          "display_path":"old.kt",
                          "project_path":"/workspace",
                          "language":"kotlin",
                          "content":"old session",
                          "size":11,
                          "truncated":false
                        }""".trimIndent(),
                    )
                }
                request.path?.substringBefore('?')?.endsWith("/webui-thread") == true ->
                    jsonResponse(threadPayload(
                        if (request.requestUrl?.encodedPath?.contains("second") == true) secondSession else firstSession,
                        messageId = "thread",
                        before = null,
                        hasMoreBefore = false,
                    ))
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = newRepository()
        repository.openSession(firstSession, "chat-first")
        awaitState { it.sessionKey == firstSession && !it.loading }
        repository.loadFilePreview("/workspace/old.kt")
        assertTrue(previewStarted.await(2, TimeUnit.SECONDS))

        repository.openSession(secondSession, "chat-second")
        releasePreview.countDown()
        val secondState = awaitState { it.sessionKey == secondSession && !it.loading }
        delay(100)

        assertEquals("chat-second", secondState.chatId)
        assertNull(repository.state.value.filePreview)
        assertNull(repository.state.value.filePreviewError)
    }

    @Test
    fun `openSession 404 clears previous thread and loading state`() = runBlocking {
        val firstSession = "webui:first"
        val secondSession = "webui:missing"
        var threadRequestCount = 0
        server.dispatcher = threadDispatcher { request ->
            threadRequestCount += 1
            if (threadRequestCount == 1) {
                jsonResponse(threadPayload(firstSession, messageId = "old-message", before = "old-before"))
            } else {
                MockResponse().setResponseCode(404)
            }
        }

        val repository = newRepository()
        repository.openSession(firstSession, "chat-first")
        awaitState { it.sessionKey == firstSession && !it.loading && it.messages.isNotEmpty() }

        repository.openSession(secondSession, "chat-missing")
        val cleared = awaitState {
            it.sessionKey == secondSession &&
                !it.loading &&
                !it.loadingOlder &&
                it.messages.isEmpty() &&
                !it.hasMoreBefore &&
                it.beforeCursor == null
        }

        assertEquals("chat-missing", cleared.chatId)
        assertTrue(cleared.messages.isEmpty())
        assertFalse(cleared.loading)
        assertFalse(cleared.loadingOlder)
        assertNull(cleared.error)
    }

    @Test
    fun `openSession 5xx clears loading and exposes refresh error without stale messages`() = runBlocking {
        val firstSession = "webui:first"
        val failingSession = "webui:failing"
        server.dispatcher = threadDispatcher { request ->
            // 按 session path 返回响应，避免初始化期间的并发刷新让测试依赖请求到达顺序。
            if (request.path?.contains("webui%3Afailing") == true) {
                MockResponse()
                    .setResponseCode(503)
                    .setBody("thread backend unavailable")
            } else {
                jsonResponse(threadPayload(firstSession, messageId = "stale-message", before = "stale-before"))
            }
        }

        val repository = newRepository()
        repository.openSession(firstSession, "chat-first")
        awaitState { it.sessionKey == firstSession && !it.loading && it.messages.isNotEmpty() }

        repository.openSession(failingSession, "chat-failing")
        val failed = awaitState {
            it.sessionKey == failingSession && !it.loading && it.error != null
        }

        assertEquals("chat-failing", failed.chatId)
        assertTrue(failed.messages.isEmpty())
        assertFalse(failed.loading)
        assertFalse(failed.loadingOlder)
        assertTrue(failed.error.orEmpty().contains("thread backend unavailable"))
    }

    @Test
    fun `late new chat receipt cannot replace a session opened again`() = runBlocking {
        val creation = CompletableDeferred<Pair<WebSocket, kotlinx.serialization.json.JsonElement>>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path?.substringBefore('?') == "/ws") {
                    MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val frame = json.parseToJsonElement(text).jsonObject
                            if (frame["type"]?.jsonPrimitive?.content == "new_chat") {
                                creation.complete(webSocket to frame.getValue("request_id"))
                            }
                        }
                    })
                } else MockResponse().setResponseCode(404)
        }
        val repository = newRepository()
        transport.connect()
        withTimeout(2_000) { transport.state.first { it.status == TransportStatus.OPEN } }
        repository.openSession("webui:a", "a")
        val creating = async { runCatching { repository.newChat() } }
        val (socket, requestId) = withTimeout(2_000) { creation.await() }

        // 同一个 key 再次打开已经是另一代选择，仍不能接受旧创建回执。
        repository.openSession("webui:b", "b")
        repository.openSession("webui:a", "a")
        socket.send("""{"event":"attached","chat_id":"stale-created","request_id":$requestId}""")

        assertEquals("session_changed", withTimeout(2_000) { creating.await() }.exceptionOrNull()?.message)
        assertEquals("webui:a", repository.state.value.sessionKey)
    }

    @Test
    fun `queued upload never sends before accepted preconditions and old stop cannot cross reconnect`() = runBlocking {
        val activeTurn = AtomicReference("turn-a")
        val uploadCount = AtomicInteger()
        val emittedMessages = AtomicInteger()
        val secondUploadStarted = CountDownLatch(1)
        val finishUpload = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path?.substringBefore('?')) {
                "/ws" -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                        webSocket.send("""{"event":"ready","chat_id":"default","client_id":"test",
                            "upload":{"path":"/api/attachments","token":"upload-test"}}""")
                    }
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(code, reason)
                    }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val frame = json.parseToJsonElement(text).jsonObject
                        if (frame["type"]?.jsonPrimitive?.content == "message") {
                            emittedMessages.incrementAndGet()
                            val turnId = frame.getValue("turn_id").jsonPrimitive.content
                            webSocket.send("""{"event":"error","chat_id":"a","turn_id":"$turnId","detail":"send_rejected"}""")
                        }
                    }
                })
                "/api/attachments" -> if (uploadCount.incrementAndGet() == 1) {
                    MockResponse().setResponseCode(413)
                } else {
                    secondUploadStarted.countDown()
                    if (finishUpload.await(3, TimeUnit.SECONDS)) jsonResponse("""{"reference":"staged"}""")
                    else MockResponse().setResponseCode(503)
                }
                "/api/sessions/webui%3Aa/webui-thread" -> jsonResponse(
                    """{"schemaVersion":1,"sessionKey":"webui:a","active_turn_id":"${activeTurn.get()}","messages":[]}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository()
        transport.connect()
        withTimeout(2_000) { transport.state.first { it.status == TransportStatus.OPEN } }
        repository.openSession("webui:a", "a")
        awaitState { it.activeTurnId == "turn-a" }
        val options = ChatSendOptions(continueActiveTurn = true, sessionGuard = ChatSessionGuard("webui:a", "a"),
            persistedTurnId = "queue-id", expectedActiveTurnId = "turn-a")
        val attachments = listOf(OutboundMedia("data:text/plain;base64,YQ==", "test.txt"))
        assertEquals(ChatSendOutcome.NotAccepted("attachment_upload_failed_413"),
            repository.send("guide", attachments, options = options))

        // 上传过程中另一个回合成为活动回合，不能把旧补充消息送进新回合。
        val sending = async(kotlinx.coroutines.Dispatchers.IO) { repository.send("guide", attachments, options = options) }
        try {
            assertTrue(secondUploadStarted.await(2, TimeUnit.SECONDS))
            activeTurn.set("turn-b")
            repository.refresh()
            awaitState { it.activeTurnId == "turn-b" }
        } finally {
            finishUpload.countDown()
        }
        assertEquals(ChatSendOutcome.NotAccepted("queue_turn_changed"), withTimeout(2_000) { sending.await() })

        assertEquals(0, emittedMessages.get())
        // 明确拒绝也可重新排队；时间线错误不能把队列的手动发送入口禁用。
        assertEquals(ChatSendOutcome.NotAccepted("send_rejected"), repository.send(
            "guide", attachments, options = options.copy(expectedActiveTurnId = "turn-b"),
        ))
        assertNull(repository.state.value.error)

        val stop = checkNotNull(repository.captureStopRequest())
        transport.reconnect()
        withTimeout(3_000) {
            transport.state.first { it.status == TransportStatus.OPEN && it.canonicalRefreshGeneration != stop.connectionGeneration }
        }
        assertFalse(repository.stop(stop))
        assertEquals(1, emittedMessages.get())
    }

    @Test
    fun `first send after switching draft workspace creates chat and emits message`() = runBlocking {
        val selectedScope = WorkspaceScope(
            projectPath = "/Users/test/projects/selected",
            projectName = "selected",
            accessMode = WorkspaceAccessMode.RESTRICTED,
            restrictToWorkspace = true,
        )
        val newChatScope = AtomicReference<String>()
        val messageScope = AtomicReference<String>()
        val sentMessage = CountDownLatch(1)
        val socketRef = AtomicReference<WebSocket>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path?.substringBefore('?')
                return when {
                    path == "/ws" -> MockResponse().withWebSocketUpgrade(
                        object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                                socketRef.set(webSocket)
                            }

                            override fun onMessage(webSocket: WebSocket, text: String) {
                                val frame = json.parseToJsonElement(text).jsonObject
                                when (frame["type"]?.jsonPrimitive?.content) {
                                    "new_chat" -> {
                                        newChatScope.set(
                                            frame.getValue("workspace_scope")
                                                .jsonObject
                                                .getValue("project_path")
                                                .jsonPrimitive
                                                .content,
                                        )
                                        webSocket.send("""{"event":"attached","chat_id":"draft-workspace-chat","request_id":${frame.getValue("request_id")}}""")
                                    }
                                    "message" -> {
                                        messageScope.set(
                                            frame.getValue("workspace_scope")
                                                .jsonObject
                                                .getValue("project_path")
                                                .jsonPrimitive
                                                .content,
                                        )
                                        val turnId = frame.getValue("turn_id").jsonPrimitive.content
                                        webSocket.send(
                                            """{"event":"message_accepted","chat_id":"draft-workspace-chat","turn_id":"$turnId"}""",
                                        )
                                        sentMessage.countDown()
                                    }
                                }
                            }
                        },
                    )
                    path?.endsWith("/webui-thread") == true ->
                        jsonResponse(
                            """{"schemaVersion":1,"sessionKey":"websocket:draft-workspace-chat","messages":[]}""",
                        )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        transport.connect()
        withTimeout(2_000) {
            transport.state.first { transportState -> transportState.status == TransportStatus.OPEN }
        }

        val repository = newRepository()
        repository.startNewTopic()
        repository.setWorkspaceScope(selectedScope)
        val outcome = withTimeout(2_000) {
            repository.send(
                text = "hello selected workspace",
                options = ChatSendOptions(
                    workspaceScope = selectedScope,
                    sessionGuard = ChatSessionGuard(sessionKey = null, chatId = null),
                ),
            )
        }

        assertEquals(ChatSendOutcome.Accepted, outcome)
        assertTrue(sentMessage.await(2, TimeUnit.SECONDS))
        assertEquals(selectedScope.projectPath, newChatScope.get())
        assertEquals(selectedScope.projectPath, messageScope.get())
        assertEquals("websocket:draft-workspace-chat", repository.state.value.sessionKey)
        assertEquals("draft-workspace-chat", repository.state.value.chatId)
        // 首发使用明确的 Gateway 创建结果；随后打开另一条已有会话不能再次报告创建。
        assertEquals(ChatCreation.NEW, repository.state.value.createdSession)
        repository.openSession("webui:existing", "existing")
        assertEquals(null, repository.state.value.createdSession)
        // 该测试验证的是首次发送创建链路，主动关闭长连接，避免 MockWebServer teardown 等待。
        socketRef.get()?.close(1000, "test_done")
        Unit
    }

    @Test
    fun `send with stale session guard cannot mutate current session or emit message frame`() = runBlocking {
        val firstSession = "webui:first"
        val secondSession = "webui:second"
        val secondAttachSeen = CountDownLatch(1)
        val sentMessageFrameCount = AtomicInteger(0)
        val socketRef = AtomicReference<WebSocket>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path?.substringBefore('?')
                return when {
                    path == "/ws" -> MockResponse().withWebSocketUpgrade(
                        object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                                socketRef.set(webSocket)
                            }

                            override fun onMessage(webSocket: WebSocket, text: String) {
                                val frame = json.parseToJsonElement(text).jsonObject
                                when (frame["type"]?.jsonPrimitive?.content) {
                                    "attach" -> if (frame["chat_id"]?.jsonPrimitive?.content == "chat-second") {
                                        secondAttachSeen.countDown()
                                    }
                                    "message" -> sentMessageFrameCount.incrementAndGet()
                                }
                            }
                        },
                    )
                    path?.endsWith("/webui-thread") == true -> when {
                        path.contains("webui%3Afirst") -> jsonResponse(
                            threadPayload(firstSession, messageId = "first-only", before = null),
                        )
                        path.contains("webui%3Asecond") -> jsonResponse(
                            threadPayload(secondSession, messageId = "second-only", before = null),
                        )
                        else -> MockResponse().setResponseCode(404)
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        transport.connect()
        withTimeout(2_000) {
            transport.state.first { transportState -> transportState.status == TransportStatus.OPEN }
        }

        val repository = newRepository()
        repository.openSession(firstSession, "chat-first")
        val firstState = awaitState {
            it.sessionKey == firstSession &&
                !it.loading &&
                it.messages.map { message -> message.id } == listOf("first-only")
        }
        // Repository 的公开状态没有直接暴露 sessionGuard；生产 ViewModel 也是在入队时
        // 从当前 sessionKey/chatId 构造 guard，因此测试按同一真实边界捕获会话 A 身份。
        val staleGuard = ChatSessionGuard(
            sessionKey = firstState.sessionKey,
            chatId = firstState.chatId,
        )

        repository.openSession(secondSession, "chat-second")
        val secondStateBeforeSend = awaitState {
            it.sessionKey == secondSession &&
                !it.loading &&
                it.messages.map { message -> message.id } == listOf("second-only")
        }
        // 等待 B 的 attach 已经真正经过 WebSocket，避免把连接尚未刷新的时间差误判成
        // stale send 没有发帧；从这里开始，任何 message frame 都只能来自下面的 send。
        assertTrue(secondAttachSeen.await(2, TimeUnit.SECONDS))
        val messageFrameCountBeforeSend = sentMessageFrameCount.get()

        val failure = runCatching {
            withTimeout(2_000) {
                repository.send(
                    text = "must stay in session A",
                    options = ChatSendOptions(sessionGuard = staleGuard),
                )
            }
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        assertEquals("session_changed", failure?.message)
        // guard 必须在 enqueueMessage 之前失败；否则 B 会出现本地乐观消息、活跃 turn
        // 或 sendingTurnIds。这里只比较发送相关字段，避免并发 composer catalog 刷新干扰断言。
        delay(250)
        val secondStateAfterSend = repository.state.value
        assertEquals(secondSession, secondStateAfterSend.sessionKey)
        assertEquals("chat-second", secondStateAfterSend.chatId)
        assertEquals(secondStateBeforeSend.messages, secondStateAfterSend.messages)
        assertEquals(secondStateBeforeSend.sendingTurnIds, secondStateAfterSend.sendingTurnIds)
        assertEquals(secondStateBeforeSend.activeTurnId, secondStateAfterSend.activeTurnId)
        // 传输层断言补足状态断言：即使未来乐观状态实现变化，旧 guard 也绝不能向 B 发 message。
        assertEquals(messageFrameCountBeforeSend, sentMessageFrameCount.get())
        assertEquals(0, sentMessageFrameCount.get())
        // 该测试只验证 stale guard，主动取消 WebSocket 可避免 MockWebServer 在 tearDown 时等待长连接。
        socketRef.get()?.close(1000, "test_done")
        Unit
    }

    @Test
    fun `loadOlder sends before cursor and page limit and prepends older messages`() = runBlocking {
        val sessionKey = "webui:paged"
        val olderRequestRef = AtomicReference<RecordedRequest>()
        server.dispatcher = threadDispatcher { request ->
            if (request.requestUrl?.queryParameter("before") == "before-1") {
                olderRequestRef.set(request)
                jsonResponse(
                    threadPayload(
                        sessionKey = sessionKey,
                        messageId = "older-1",
                        before = null,
                        hasMoreBefore = false,
                    ),
                )
            } else {
                jsonResponse(
                    threadPayload(
                        sessionKey = sessionKey,
                        messageId = "latest-1",
                        before = "before-1",
                        hasMoreBefore = true,
                    ),
                )
            }
        }

        val repository = newRepository()
        repository.openSession(sessionKey, "chat-paged")
        awaitState { it.sessionKey == sessionKey && !it.loading && it.hasMoreBefore }

        repository.loadOlder()
        val loaded = awaitState {
            it.sessionKey == sessionKey &&
                !it.loadingOlder &&
                it.messages.map { message -> message.id } == listOf("older-1", "latest-1")
        }
        val request = olderRequestRef.get()

        assertEquals("120", request.requestUrl?.queryParameter("limit"))
        assertEquals("before-1", request.requestUrl?.queryParameter("before"))
        assertNull(request.requestUrl?.queryParameter("direction"))
        assertFalse(loaded.loadingOlder)
        assertFalse(loaded.hasMoreBefore)
        assertNull(loaded.beforeCursor)
    }

    @Test
    fun `older page failure keeps session usable and retry follows a refreshed cursor`() = runBlocking {
        val sessionKey = "webui:older-failure"
        val failOlder = AtomicBoolean(true)
        val latestCursor = AtomicReference("older-cursor")
        server.dispatcher = threadDispatcher { request ->
            when (request.requestUrl?.queryParameter("before")) {
                "older-cursor" -> MockResponse().setResponseCode(400)
                "refreshed-cursor" -> if (failOlder.get()) MockResponse().setResponseCode(400)
                    else jsonResponse(threadPayload(sessionKey, "older", before = null))
                null -> jsonResponse(threadPayload(sessionKey, "latest", before = latestCursor.get()))
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository()
        repository.openSession(sessionKey, "chat-older-failure")
        awaitState { it.sessionKey == sessionKey && !it.loading && it.hasMoreBefore }

        repository.loadOlder()
        val failed = awaitState { it.olderPageFailed }
        // 错误只属于较早分页，主时间线继续可用，原游标保留用于用户点击重试。
        assertNull(failed.error)
        assertFalse(failed.loadingOlder)
        assertEquals("older-cursor", failed.beforeCursor)
        assertEquals(listOf("latest"), failed.messages.map { it.id })

        // 重连后最新页可能换发游标，提示仍然可用，重试按这次刷新返回的游标发起。
        latestCursor.set("refreshed-cursor")
        repository.refresh()
        val refreshed = awaitState { it.beforeCursor == "refreshed-cursor" }
        assertTrue(refreshed.olderPageFailed)
        failOlder.set(false)
        repository.loadOlder()
        val loaded = awaitState { it.messages.map { message -> message.id } == listOf("older", "latest") }
        assertFalse(loaded.olderPageFailed)
        assertFalse(loaded.hasMoreBefore)
    }

    @Test
    fun `late loadOlder response from previous session cannot overwrite current session`() = runBlocking {
        val firstSession = "webui:first"
        val secondSession = "webui:second"
        val olderStarted = CountDownLatch(1)
        val releaseOlderResponse = CountDownLatch(1)
        val olderReturned = CountDownLatch(1)
        var threadRequestCount = 0

        server.dispatcher = threadDispatcher { request ->
            threadRequestCount += 1
            when {
                threadRequestCount == 1 -> jsonResponse(
                    threadPayload(firstSession, messageId = "first-latest", before = "first-before"),
                )
                request.requestUrl?.queryParameter("before") == "first-before" -> {
                    olderStarted.countDown()
                    releaseOlderResponse.await(2, TimeUnit.SECONDS)
                    olderReturned.countDown()
                    jsonResponse(threadPayload(firstSession, messageId = "first-older", before = null, hasMoreBefore = false))
                }
                else -> jsonResponse(threadPayload(secondSession, messageId = "second-only", before = null, hasMoreBefore = false))
            }
        }

        val repository = newRepository()
        repository.openSession(firstSession, "chat-first")
        awaitState { it.sessionKey == firstSession && !it.loading && it.hasMoreBefore }

        repository.loadOlder()
        assertTrue(olderStarted.await(2, TimeUnit.SECONDS))

        repository.openSession(secondSession, "chat-second")
        val current = awaitState {
            it.sessionKey == secondSession &&
                !it.loading &&
                it.messages.map { message -> message.id } == listOf("second-only")
        }

        releaseOlderResponse.countDown()
        assertTrue(olderReturned.await(2, TimeUnit.SECONDS))
        // 旧请求返回后，当前会话的消息、分页游标和 loading 状态都必须保持不变。
        assertEquals("chat-second", current.chatId)
        assertEquals(listOf("second-only"), repository.state.value.messages.map { it.id })
        assertFalse(repository.state.value.loading)
        assertFalse(repository.state.value.loadingOlder)
        assertEquals(secondSession, repository.state.value.sessionKey)
    }

    @Test
    fun `late loadOlder response is discarded after latest refresh in the same session`() = runBlocking {
        val sessionKey = "webui:same-session-refresh"
        val olderStarted = CountDownLatch(1)
        val releaseOlderResponse = CountDownLatch(1)
        val olderReturned = CountDownLatch(1)
        val latestRequestCount = AtomicInteger(0)

        server.dispatcher = threadDispatcher { request ->
            if (request.requestUrl?.queryParameter("before") == "before-1") {
                olderStarted.countDown()
                releaseOlderResponse.await(2, TimeUnit.SECONDS)
                olderReturned.countDown()
                jsonResponse(
                    threadPayload(sessionKey, messageId = "stale-older", before = null, hasMoreBefore = false),
                )
            } else if (latestRequestCount.incrementAndGet() == 1) {
                jsonResponse(
                    threadPayload(sessionKey, messageId = "initial-latest", before = "before-1", hasMoreBefore = true),
                )
            } else {
                jsonResponse(
                    threadPayload(sessionKey, messageId = "refreshed-latest", before = null, hasMoreBefore = false),
                )
            }
        }

        val repository = newRepository()
        repository.openSession(sessionKey, "chat-same-session")
        awaitState { it.sessionKey == sessionKey && !it.loading && it.hasMoreBefore }

        repository.loadOlder()
        assertTrue(olderStarted.await(2, TimeUnit.SECONDS))

        // 锁屏恢复触发 latest refresh；它提交新 canonical 窗口时会推进 lineage，并主动结束
        // 旧分页的 loading 状态。随后返回的旧 cursor 响应必须被完整丢弃。
        repository.refresh()
        awaitState {
            !it.loading &&
                !it.loadingOlder &&
                it.messages.map { message -> message.id } == listOf("refreshed-latest")
        }

        releaseOlderResponse.countDown()
        assertTrue(olderReturned.await(2, TimeUnit.SECONDS))
        delay(250)

        val finalState = repository.state.value
        assertEquals(listOf("refreshed-latest"), finalState.messages.map { it.id })
        assertFalse(finalState.loadingOlder)
        assertFalse(finalState.hasMoreBefore)
        assertNull(finalState.beforeCursor)
    }

    @Test
    fun `lost acceptance is confirmed by original turn in gateway history without resending`() = runBlocking {
        val receivedTurn = AtomicReference<String?>(null)
        val messageCount = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.substringBefore('?') == "/ws" ->
                    MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val frame = json.parseToJsonElement(text).jsonObject
                            if (frame["type"]?.jsonPrimitive?.content != "message") return
                            messageCount.incrementAndGet()
                            receivedTurn.set(frame.getValue("turn_id").jsonPrimitive.content)
                            // 服务端记录原回合后关闭连接，不回写 acceptance，模拟移动网络丢失回执。
                            webSocket.close(1000, "lost_ack")
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }
                    })
                request.path?.substringBefore('?')?.endsWith("/webui-thread") == true -> {
                    val turnId = receivedTurn.get()
                    jsonResponse(
                        """{"schemaVersion":1,"sessionKey":"webui:lost","messages":[
                            {"id":"history","role":"user","content":"history","createdAt":1,
                             "turnId":${turnId?.let { json.encodeToString(kotlinx.serialization.serializer<String>(), it) } ?: "null"}}
                        ]}""",
                    )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = newRepository()
        transport.connect()
        withTimeout(2_000) { transport.state.first { it.status == TransportStatus.OPEN } }
        repository.openSession("webui:lost", "lost")
        awaitState { it.sessionKey == "webui:lost" && !it.loading }

        val outcome = withTimeout(10_000) {
            repository.send("confirm this message", options = ChatSendOptions(retainFailureInTimeline = false))
        }
        assertEquals(ChatSendOutcome.Accepted, outcome)
        assertEquals(1, messageCount.get())
        assertTrue(repository.state.value.failedMessageIds.isEmpty())
    }

    @Test
    fun `rejected send remains failed and retry preserves original payload without duplicates`() = runBlocking {
        val socketRef = AtomicReference<WebSocket>()
        val socketOpened = CountDownLatch(1)
        val socketClosed = CountDownLatch(1)
        val messageCount = AtomicInteger(0)
        val webSocketListener =
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                    socketRef.set(webSocket)
                    webSocket.send("""{"event":"ready","chat_id":"default","client_id":"mock",
                        "upload":{"path":"/api/attachments","token":"test-upload"}}""")
                    socketOpened.countDown()
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = json.parseToJsonElement(text).jsonObject
                    if (frame["type"]?.jsonPrimitive?.content != "message") return
                    // 聊天帧只携带引用；二进制正文在独立 HTTP 请求中验证。
                    val attachment = (frame.getValue("media") as kotlinx.serialization.json.JsonArray).single().jsonObject
                    assertEquals("staged-video", attachment.getValue("reference").jsonPrimitive.content)
                    assertFalse("data_url" in attachment)
                    val chatId = frame.getValue("chat_id").jsonPrimitive.content
                    val turnId = frame.getValue("turn_id").jsonPrimitive.content
                    if (messageCount.incrementAndGet() == 1) {
                        webSocket.send(
                            """{"event":"error","chat_id":"$chatId","turn_id":"$turnId","detail":"send_rejected"}""",
                        )
                    } else {
                        webSocket.send(
                            """{"event":"message_accepted","chat_id":"$chatId","turn_id":"$turnId"}""",
                        )
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    socketClosed.countDown()
                }
            }
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    when {
                        request.path?.substringBefore('?') == "/ws" ->
                            MockResponse().withWebSocketUpgrade(webSocketListener)
                        request.path == "/api/attachments" -> {
                            assertEquals("Bearer test-upload", request.getHeader("Authorization"))
                            assertEquals("clip.mp4", request.getHeader("X-Attachment-Name"))
                            assertEquals(3L, request.bodySize)
                            jsonResponse("""{"reference":"staged-video"}""")
                        }
                        request.path?.substringBefore('?')?.endsWith("/webui-thread") == true ->
                            jsonResponse(
                                threadPayload(
                                    "webui:failed",
                                    messageId = "initial",
                                    before = null,
                                    hasMoreBefore = false,
                                ),
                            )
                        else -> MockResponse().setResponseCode(404)
                    }
            }

        val repository = newRepository()
        transport.connect()
        withTimeout(2_000) {
            transport.state.first { it.status == TransportStatus.OPEN }
        }
        repository.openSession("webui:failed", "failed-chat")
        awaitState { it.sessionKey == "webui:failed" && !it.loading }
        assertTrue(socketOpened.await(2, TimeUnit.SECONDS))

        val firstOutcome =
            repository.send(
                text = "send video",
                media = listOf(OutboundMedia("data:video/mp4;base64,AAAA", "clip.mp4")),
                quotedContext = "quoted answer",
            )
        assertTrue(firstOutcome is ChatSendOutcome.FailedRetained)
        val failedId = (firstOutcome as ChatSendOutcome.FailedRetained).messageId
        val failedState = repository.state.value
        val failedMessage = failedState.messages.single { it.id == failedId }
        assertEquals(setOf(failedId), failedState.failedMessageIds)
        assertNull(failedState.activeTurnId)
        assertTrue(failedState.sendingTurnIds.isEmpty())
        assertNull(failedState.error)
        assertEquals("video", failedMessage.media?.single()?.kind)
        assertEquals("clip.mp4", failedMessage.media?.single()?.name)

        val retryOutcome = repository.retry(failedId)
        assertEquals(ChatSendOutcome.Accepted, retryOutcome)
        val retriedState = repository.state.value
        val retriedLocalMessages = retriedState.messages.filter { it.id.startsWith("local:") }
        assertEquals(1, retriedLocalMessages.size)
        assertFalse(failedId in retriedState.failedMessageIds)
        assertTrue(retriedState.failedMessageIds.isEmpty())
        assertEquals("video", retriedLocalMessages.single().media?.single()?.kind)
        assertEquals("clip.mp4", retriedLocalMessages.single().media?.single()?.name)
        assertEquals(2, messageCount.get())

        assertTrue(socketRef.get().close(1000, "test_done"))
        assertTrue(socketClosed.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun `stop is idempotent until goal idle confirms cancellation`() = runBlocking {
        val socketRef = AtomicReference<WebSocket>()
        val socketOpened = CountDownLatch(1)
        val socketClosed = CountDownLatch(1)
        val stopFrameReceived = CountDownLatch(1)
        val stopFrameCount = AtomicInteger(0)
        val active = AtomicBoolean(true)
        val webSocketListener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                socketRef.set(webSocket)
                socketOpened.countDown()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = json.parseToJsonElement(text).jsonObject
                if (frame["type"]?.jsonPrimitive?.content != "message") return
                if (frame["content"]?.jsonPrimitive?.content != "/stop") return
                stopFrameCount.incrementAndGet()
                stopFrameReceived.countDown()
                val systemTurnId = frame.getValue("turn_id").jsonPrimitive.content
                // `/stop` 的命令响应只确认 Gateway 已受理，不代表原 agent turn 已经结束。
                webSocket.send(
                    """{"event":"message","chat_id":"current-chat","text":"cancelling","turn_id":"$systemTurnId"}""",
                )
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                socketClosed.countDown()
            }
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.substringBefore('?') == "/ws" -> MockResponse().withWebSocketUpgrade(webSocketListener)
                request.path?.substringBefore('?')?.endsWith("/webui-thread") == true -> {
                    val activeTurn = if (active.get()) "\"active-turn\"" else "null"
                    jsonResponse(
                        """{"schemaVersion":1,"sessionKey":"webui:current","messages":[],"active_turn_id":$activeTurn}""",
                    )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = newRepository()
        transport.connect()
        withTimeout(2_000) { transport.state.first { it.status == TransportStatus.OPEN } }
        repository.openSession("webui:current", "current-chat")
        awaitState { !it.loading && it.activeTurnId == "active-turn" }
        assertTrue(socketOpened.await(2, TimeUnit.SECONDS))

        val socket = socketRef.get()
        assertNotNull(socket)
        // 先建立真实的 reasoning 与工具启动事件，避免测试只覆盖 stoppingTurnId 而没有覆盖
        // Repository 对 StreamFold 的本地收尾；工具卡在 Stop 后仍需保留内容，只移除 loading。
        socket.send(
            """{"event":"reasoning_delta","chat_id":"current-chat","text":"thinking","turn_id":"active-turn"}""",
        )
        socket.send(
            """{"event":"message","chat_id":"current-chat","text":"","kind":"progress","tool_events":[{"phase":"start","call_id":"tool-1","name":"read_file"}],"turn_id":"active-turn"}""",
        )
        val streamingState = awaitState { state ->
            state.messages.any { message ->
                message.turnId == "active-turn" &&
                    message.reasoningStreaming == true &&
                    message.toolEvents?.singleOrNull()?.callId == "tool-1"
            }
        }
        assertTrue(
            buildChatTimelineItems(
                messages = streamingState.messages,
                activeTurnId = streamingState.activeTurnId,
                stoppingTurnId = streamingState.stoppingTurnId,
            ).filterIsInstance<ChatTimelineItem.AgentActivity>().single().isStreaming,
        )

        assertTrue(repository.stop())
        assertFalse(repository.stop())
        assertFalse(repository.stop())
        val stoppingState = repository.state.value
        assertEquals("active-turn", stoppingState.activeTurnId)
        assertEquals("active-turn", stoppingState.stoppingTurnId)
        // Stop 的网络确认不能冒充服务端终态，所以 activeTurnId 仍保留；但所有本地临时流式
        // 标记与 Activity loading 必须在 stop() 返回时同步清除，不能继续等待 goal_status。
        assertTrue(stoppingState.messages.none { it.isStreaming == true || it.reasoningStreaming == true })
        assertEquals(
            "start",
            stoppingState.messages.single { message -> message.turnId == "active-turn" }
                .toolEvents?.singleOrNull()?.phase,
        )
        assertTrue(
            buildChatTimelineItems(
                messages = stoppingState.messages,
                activeTurnId = stoppingState.activeTurnId,
                stoppingTurnId = stoppingState.stoppingTurnId,
            ).filterIsInstance<ChatTimelineItem.AgentActivity>().all { activity -> !activity.isStreaming },
        )
        assertTrue(stopFrameReceived.await(2, TimeUnit.SECONDS))
        delay(100)
        assertEquals(1, stopFrameCount.get())
        // 命令 ack 后仍保持 pending，确保 ack 与真实 turn_end 之间无法再次发送取消命令。
        assertEquals("active-turn", repository.state.value.stoppingTurnId)

        active.set(false)
        // 取消路径允许只有 goal_status:idle 而没有 turn_end；idle 必须结束 active turn 并恢复按钮。
        socket.send(
            """{"event":"goal_status","chat_id":"current-chat","status":"idle","turn_id":"active-turn"}""",
        )
        awaitState { it.activeTurnId == null && it.stoppingTurnId == null }

        assertTrue(socket.close(1000, "test_done"))
        assertTrue(socketClosed.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun `websocket events are isolated by chat and current turn converges after turn end`() = runBlocking {
        val socketRef = AtomicReference<WebSocket>()
        val socketOpened = CountDownLatch(1)
        val socketClosed = CountDownLatch(1)
        // 用独立快照模拟服务端先持久化回复，再只广播 thread 更新。
        val threadUpdate = AtomicReference<String?>(null)
        val webSocketListener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                socketRef.set(webSocket)
                socketOpened.countDown()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = json.parseToJsonElement(text).jsonObject
                if (frame.getValue("type").jsonPrimitive.content == "message") {
                    val chatId = frame.getValue("chat_id").jsonPrimitive.content
                    val turnId = frame.getValue("turn_id").jsonPrimitive.content
                    webSocket.send(
                        """{"event":"message_accepted","chat_id":"$chatId","turn_id":"$turnId"}""",
                    )
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                socketClosed.countDown()
            }
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.substringBefore('?') == "/ws" -> MockResponse().withWebSocketUpgrade(webSocketListener)
                request.path?.substringBefore('?')?.endsWith("/webui-thread") == true ->
                    jsonResponse(threadUpdate.get() ?: threadPayload("webui:current", messageId = "initial", before = null, hasMoreBefore = false))
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = newRepository()
        transport.connect()
        // 先确认传输层真正完成握手，再打开会话，避免把 WebSocket 连接竞态误判为 Repository 事件过滤失败。
        withTimeout(2_000) {
            transport.state.first { it.status == TransportStatus.OPEN }
        }
        repository.openSession("webui:current", "current-chat")
        awaitState { it.sessionKey == "webui:current" && !it.loading }
        assertTrue(socketOpened.await(2, TimeUnit.SECONDS))
        val socket = socketRef.get()
        assertNotNull(socket)

        // 同一 WebSocket 上的其他 chat 事件必须完全不能改变当前会话。
        socket.send("""{"event":"delta","chat_id":"other-chat","text":"wrong","turn_id":"other-turn"}""")
        socket.send("""{"event":"turn_end","chat_id":"other-chat","turn_id":"other-turn"}""")
        socket.send(
            """{"event":"session_updated","chat_id":"other-chat","workspace_scope":{"project_path":"/other","access_mode":"restricted"}}""",
        )
        delay(100)
        val afterOtherChatEvents = repository.state.value
        assertEquals("current-chat", afterOtherChatEvents.chatId)
        assertTrue(afterOtherChatEvents.messages.none { it.content == "wrong" })
        assertNull(afterOtherChatEvents.activeTurnId)
        assertNull(afterOtherChatEvents.error)
        assertNull(afterOtherChatEvents.workspaceScope)

        // 不发 delta 或 turn_end：仅凭当前会话的 thread 通知就应该显示已落盘的回复。
        threadUpdate.set("""{"schemaVersion":1,"messages":[{"id":"saved","role":"assistant","content":"persisted reply","createdAt":1}]}""")
        socket.send("""{"event":"session_updated","chat_id":"current-chat","scope":"thread"}""")
        awaitState { it.messages.any { message -> message.content == "persisted reply" } }
        threadUpdate.set(null)

        // 真实发送先建立 optimistic turn，再由当前 chat 的 delta 和 turn_end 收敛。
        repository.send("hello")
        val sending = repository.state.value
        val turnId = sending.activeTurnId
        assertNotNull(turnId)
        // `send()` 会等待服务端的 message_accepted；测试服务端在收到消息后立即确认，
        // 因此返回时后台清理协程可能已经移除了 sendingTurnIds。activeTurnId 仍应保持到 turn_end，
        // 并且乐观用户消息必须已经写入当前会话。
        assertEquals(turnId, sending.activeTurnId)
        assertTrue(sending.messages.any { it.turnId == turnId && it.content == "hello" })

        socket.send("""{"event":"delta","chat_id":"current-chat","text":"answer","turn_id":"$turnId"}""")
        val streamed = awaitState { it.messages.any { message -> message.content.contains("answer") } }
        assertEquals("current-chat", streamed.chatId)

        socket.send("""{"event":"turn_end","chat_id":"current-chat","turn_id":"$turnId"}""")
        val ended = awaitState {
            it.activeTurnId == null &&
                it.sendingTurnIds.isEmpty() &&
                it.error == null &&
                // turn_end 先发布本地状态，随后才会异步刷新服务端 canonical history；等待刷新完成后再断言乐观消息已收敛。
                it.messages.none { message -> message.content == "hello" }
        }
        assertTrue(ended.messages.none { it.content == "hello" })

        // 迟到的旧 chat 事件不能重新打开 active turn、写入错误或污染消息。
        socket.send("""{"event":"turn_end","chat_id":"other-chat","turn_id":"other-turn"}""")
        socket.send("""{"event":"error","chat_id":"other-chat","detail":"old_error","turn_id":"other-turn"}""")
        delay(100)
        val afterLateOldEvents = repository.state.value
        assertEquals("current-chat", afterLateOldEvents.chatId)
        assertNull(afterLateOldEvents.activeTurnId)
        assertTrue(afterLateOldEvents.sendingTurnIds.isEmpty())
        assertNull(afterLateOldEvents.error)
        assertEquals(ended.messages, afterLateOldEvents.messages)

        // 主动关闭测试 WebSocket，避免 MockWebServer 在 tearDown 时仍等待连接队列退出。
        assertTrue(socket.close(1000, "test_done"))
        assertTrue(socketClosed.await(2, TimeUnit.SECONDS))
    }

    private fun newRepository(
        runtimeSnapshotProvider: GatewayRuntimeSnapshotProvider = object : GatewayRuntimeSnapshotProvider {
            override fun currentRuntimeSnapshot(): GatewayRuntimeSnapshot? = null
        },
        cache: StartupCacheStore? = null,
        profileId: String? = null,
        profileProvider: GatewayProfileProvider? = null,
    ): DefaultChatRepository {
        val api = GatewayApiClient(
            client = httpClient,
            json = json,
            endpointProvider = object : GatewayEndpointProvider {
                override val baseUrl: String = server.url("/").toString()
            },
            credentialProvider = object : ApiCredentialProvider {
                override suspend fun tokenForRequest(): String = "test-api-token"
                override suspend fun tokenAfterUnauthorized(rejectedToken: String): String = "test-api-token"
            },
            mutationTransport = transport::requestWebUiMutation,
        )
        val limitsProvider = object : IngressLimitsProvider {
            override fun currentIngressLimits() = null
        }
        val workspaceAccessProvider = object : WorkspaceAccessProvider {
            override val workspaces = MutableStateFlow<WorkspacesPayload?>(null)
            override suspend fun refresh() = Unit
        }

        currentRepository = if (cache == null && profileId == null && profileProvider == null) {
            // 历史测试验证的是已经完成认证后的 HTTP/Transport 行为，继续使用测试专用构造器，
            // 避免把本轮新增的 Bootstrap 门禁错误地引入与启动缓存无关的测试前置条件。
            DefaultChatRepository(
                api = api,
                transport = transport,
                limitsProvider = limitsProvider,
                runtimeSnapshotProvider = runtimeSnapshotProvider,
                workspaceAccessProvider = workspaceAccessProvider,
            )
        } else {
            // 启动缓存专项测试必须走生产构造路径，从 networkReady=false 开始，才能验证认证前
            // 只读 Room、认证完成后才允许 HTTP 与 Transport 副作用的两阶段恢复契约。
            DefaultChatRepository(
                api = api,
                transport = transport,
                limitsProvider = limitsProvider,
                runtimeSnapshotProvider = runtimeSnapshotProvider,
                workspaceAccessProvider = workspaceAccessProvider,
                startupCacheStore = requireNotNull(cache),
                profileProvider = profileProvider ?: object : GatewayProfileProvider {
                    override fun currentProfileId(): String? = profileId
                },
            )
        }
        return currentRepository
    }

    private fun cachedThread(sessionKey: String, messageId: String) = WebUiThreadPayload(
        schemaVersion = 1,
        sessionKey = sessionKey,
        messages = listOf(UiMessage(messageId, "user", messageId, createdAt = 1L)),
    )

    private class FakeStartupCacheStore : StartupCacheStore {
        val threads = mutableMapOf<Pair<String, String>, StoredChatThreadSnapshot>()
        val chatSaveCount = AtomicInteger(0)
        // IO 线程可能因重连再次记录同一删除，断言线程需要可以安全获取列表快照。
        val deletedThreads = CopyOnWriteArrayList<Pair<String, String>>()
        var beforeChatLoadReturn: (() -> Unit)? = null
        var afterChatDelete: (() -> Unit)? = null

        override suspend fun loadSidebar(profileId: String): StoredSidebarStartupSnapshot? = null
        override suspend fun saveSidebar(profileId: String, snapshot: SidebarStartupSnapshot, contentHash: String) = Unit
        override suspend fun loadSelection(profileId: String): String? = null
        override suspend fun saveSelection(profileId: String, selectedSessionKey: String?) = Unit
        override suspend fun loadChatThread(profileId: String, sessionKey: String): StoredChatThreadSnapshot? {
            val stored = threads[profileId to sessionKey]
            beforeChatLoadReturn?.invoke()
            return stored
        }

        override suspend fun saveChatThread(
            profileId: String,
            sessionKey: String,
            chatId: String,
            payload: WebUiThreadPayload,
            contentHash: String,
        ) {
            chatSaveCount.incrementAndGet()
            threads[profileId to sessionKey] = StoredChatThreadSnapshot(
                sessionKey,
                chatId,
                payload,
                contentHash,
                savedAtEpochMillis = 1L,
            )
        }

        override suspend fun deleteChatThread(profileId: String, sessionKey: String) {
            threads.remove(profileId to sessionKey)
            deletedThreads += profileId to sessionKey
            afterChatDelete?.invoke()
        }

        override suspend fun deleteProfile(profileId: String) {
            threads.keys.removeAll { it.first == profileId }
        }
    }

    private suspend fun awaitState(predicate: (ChatUiState) -> Boolean): ChatUiState =
        // Repository 固定在 Dispatchers.IO 上运行，并会并发启动目录刷新、Transport 监听和 thread 请求。
        // 全模块测试同时编译/执行时，宿主机线程调度偶尔会超过原来的 3 秒；这里放宽的是测试夹具上限，
        // 断言仍然等待同一个精确状态，不通过 delay 或重试掩盖生产状态机错误。
        withTimeout(ASYNC_STATE_TIMEOUT_MS) { currentRepository.state.first(predicate) }

    @Test
    fun `gateway acknowledgement switches from local input to the actual running owner`() = runBlocking {
        val socket = connectModelCommandSocket()
        val repository = newRepository()
        repository.openSession("websocket:shared", "shared")
        awaitState { !it.loading }
        val send = async { repository.send("synthetic queued follow-up") }
        val frame = receiveModelCommand()
        val inputId = frame.getValue("turn_id")
        // 预占期间不能误停服务端上另一个客户端创建的回合。
        assertNull(repository.captureStopRequest())
        socket.send("""{"event":"message_accepted","chat_id":"shared","turn_id":$inputId,
            "starts_turn":false,"waiting_for_model":true,"active_turn_id":"remote-run"}""")
        assertEquals(ChatSendOutcome.Accepted, withTimeout(ASYNC_STATE_TIMEOUT_MS) { send.await() })
        awaitState { it.activeTurnId == "remote-run" }
        assertEquals("remote-run", repository.captureStopRequest()?.turnId)

        // 旧输入的终态不能结束真实 owner。另一个设备启动下一轮时，running 事件接管归属。
        val next = async(start = CoroutineStart.UNDISPATCHED) { awaitState { it.activeTurnId == "next-run" } }
        assertTrue(socket.send("""{"event":"turn_end","chat_id":"shared","turn_id":$inputId}"""))
        assertTrue(socket.send("""{"event":"goal_status","chat_id":"shared","status":"running","turn_id":"next-run","started_at":1700000000.5}"""))
        next.await()
        assertEquals("next-run", repository.captureStopRequest()?.turnId)
    }

    /** 测试按真实 Socket 帧分开接收和回复，由各用例控制回执与会话切换的顺序。 */
    private suspend fun connectModelCommandSocket(createdChatId: String? = null): WebSocket {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.requestUrl?.encodedPath == "/ws" -> MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                            modelCommandSocket.complete(webSocket)
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            // MockWebServer 回应关闭握手，避免测试结束时仍等待这个 Socket。
                            webSocket.close(code, reason)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val frame = json.parseToJsonElement(text).jsonObject
                            when (frame["type"]?.jsonPrimitive?.content) {
                                "message", "webui_request" -> modelCommands.trySend(frame)
                                "new_chat" -> if (createdChatId != null) {
                                    val requestId = frame["request_id"]?.let { ""","request_id":$it""" }.orEmpty()
                                    webSocket.send("""{"event":"attached","chat_id":"$createdChatId"$requestId}""")
                                }
                            }
                        }
                    },
                )
                request.requestUrl?.encodedPath?.endsWith("/webui-thread") == true ->
                    jsonResponse("""{"schemaVersion":1,"messages":[]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        transport.connect()
        return withTimeout(ASYNC_STATE_TIMEOUT_MS) {
            transport.state.first { it.status == TransportStatus.OPEN }
            modelCommandSocket.await()
        }
    }

    private suspend fun receiveModelCommand(): JsonObject =
        withTimeout(ASYNC_STATE_TIMEOUT_MS) { modelCommands.receive() }

    private fun replyToModelCommand(socket: WebSocket, frame: JsonObject, failed: Boolean) {
        // 回执沿用发送帧的会话与回合标识，避免测试把别的请求意外认成这一笔。
        val chatId = frame.getValue("chat_id")
        val turnId = frame.getValue("turn_id")
        val reply = if (failed) {
            """{"event":"error","chat_id":$chatId,"turn_id":$turnId,"detail":"test_rejection"}"""
        } else {
            // 自然语言回包不代表切换成功，测试沿用 WebUI 检查的结构化确认字段。
            val preset = frame.getValue("content").jsonPrimitive.content.removePrefix("/model ")
            """{"event":"message","chat_id":$chatId,"turn_id":$turnId,"text":"ok","command_result":{"command":"/model","switched_preset":"$preset"}}"""
        }
        assertTrue(socket.send(reply))
    }

    private fun threadDispatcher(response: (RecordedRequest) -> MockResponse): Dispatcher =
        object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path?.substringBefore('?')?.endsWith("/webui-thread") == true) {
                    response(request)
                } else {
                    // ChatRepository 初始化时会并发刷新 composer catalog；这些测试只关心 thread 路由。
                    MockResponse().setResponseCode(404)
                }
        }

    private fun jsonResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setBody(body)

    private fun filePreviewJson(displayPath: String, content: String): String =
        """
        {
          "path":"/workspace/$displayPath",
          "display_path":"$displayPath",
          "project_path":"/workspace",
          "language":"kotlin",
          "content":"$content",
          "size":${content.length},
          "truncated":false
        }
        """.trimIndent()

    private fun threadPayload(
        sessionKey: String,
        messageId: String,
        before: String?,
        hasMoreBefore: Boolean = before != null,
    ): String = """
        {
          "schemaVersion": 1,
          "sessionKey": "$sessionKey",
          "messages": [
            {"id":"$messageId","role":"user","content":"$messageId","createdAt":1}
          ],
          "page": {
            "before_cursor": ${before?.let { "\"$it\"" } ?: "null"},
            "has_more_before": $hasMoreBefore,
            "user_message_offset": 0
          }
        }
    """.trimIndent()

    /**
     * 用可控的运行时快照读取顺序制造模型投影与 openSession 的确定性交错。
     * 第一次读取代表后台 collector 持有的旧状态，第二次属于 openSession，第三次代表原子 CAS 失败后的重算。
     */
    private class BlockingRuntimeSnapshotProvider : GatewayRuntimeSnapshotProvider {
        val firstReadStarted = CountDownLatch(1)
        val releaseFirstRead = CountDownLatch(1)
        private val readCount = AtomicInteger(0)

        override fun currentRuntimeSnapshot(): GatewayRuntimeSnapshot {
            val currentRead = readCount.incrementAndGet()
            if (currentRead == 1) {
                firstReadStarted.countDown()
                check(releaseFirstRead.await(ASYNC_STATE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    "first runtime snapshot read was not released"
                }
            }
            val modelName = when (currentRead) {
                1 -> STALE_MODEL
                2 -> SESSION_MODEL
                else -> CURRENT_MODEL
            }
            return GatewayRuntimeSnapshot(modelName = modelName)
        }

        companion object {
            const val STALE_MODEL = "stale-model"
            const val SESSION_MODEL = "session-model"
            const val CURRENT_MODEL = "current-model"
        }
    }

    private data class TestCredentials(private val url: String) : WebSocketCredentialProvider {
        override suspend fun freshWebSocketUrl(): String = url
        override fun maxFrameBytes(): Int? = null
    }

    private companion object {
        const val ASYNC_STATE_TIMEOUT_MS = 10_000L
    }
}
