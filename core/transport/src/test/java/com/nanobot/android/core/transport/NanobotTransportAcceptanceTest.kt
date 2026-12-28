package com.nanobot.android.core.transport

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class NanobotTransportAcceptanceTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var transport: NanobotTransport
    private lateinit var credentials: TestCredentials
    private val receivedFrames = Channel<String>(Channel.UNLIMITED)
    private val serverSocket = AtomicReference<WebSocket?>()
    private val serverSockets = CopyOnWriteArrayList<WebSocket>()
    private val tearingDown = AtomicBoolean(false)
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
    }

    @Before
    fun setUp() {
        tearingDown.set(false)
        server = MockWebServer()
        server.start()
        client = OkHttpClient()
        credentials = TestCredentials(server.url("/ws").toString())
        transport = NanobotTransport(
            client = client,
            json = json,
            credentials = credentials,
        )
    }

    @After
    fun tearDown() {
        // 先置位 tearingDown 再遍历 close(1000, ...)，配合 onOpen 与 onClosing 中的握手应答，
        // 既避免 MockWebServer 服务端 RealWebSocket 调用 cancel() 触发空指针，也防止读线程滞留导致 shutdown() 超时。
        tearingDown.set(true)
        transport.close()
        serverSockets.forEach { it.close(1000, "test_done") }
        serverSockets.clear()
        serverSocket.set(null)
        client.dispatcher.executorService.shutdownNow()
        client.connectionPool.evictAll()
        server.shutdown()
    }

    @Test
    fun `opening socket flushes all pending messages in order`() = runBlocking {
        // 在建立 Socket 前放入两条消息，确保 flush 同时覆盖相邻帧和队尾的移除。
        val first = transport.sendMessage("chat-1", "first")
        val second = transport.sendMessage("chat-1", "second")
        connectWebSocket()

        assertEquals("attach", receiveFrame().getValue("type").jsonPrimitive.content)
        for (result in listOf(first, second)) {
            val frame = receiveFrame()
            assertEquals("message", frame.getValue("type").jsonPrimitive.content)
            assertEquals(result.turnId, frame.getValue("turn_id").jsonPrimitive.content)
            serverSocket.get()!!.send(
                """{"event":"message_accepted","chat_id":"chat-1","turn_id":"${result.turnId}"}""",
            )
            withTimeout(2_000) { result.accepted.await() }
        }
    }

    @Test
    fun `acceptance timeout distinguishes sent and unsent messages`() = runBlocking {
        // 超时前没拿到 Socket 的消息可以明确判失败，已发出的消息缺少回执时需要对账。
        transport.attach("chat-1")
        val unsent = transport.sendMessage("chat-1", "unsent", acceptanceTimeoutMs = 150)
        awaitIllegalStateMessage("message_accept_timeout") { unsent.accepted.await() }

        connectWebSocket()
        assertEquals("attach", receiveFrame().getValue("type").jsonPrimitive.content)
        val sent = transport.sendMessage("chat-1", "sent", acceptanceTimeoutMs = 500)
        assertEquals(sent.turnId, receiveFrame().getValue("turn_id").jsonPrimitive.content)
        val failure = runCatching { withTimeout(2_000) { sent.accepted.await() } }.exceptionOrNull()
        assertTrue(failure is MessageDeliveryUnknownException)
        assertNull(withTimeoutOrNull(150) { receivedFrames.receive() })
    }

    @Test
    fun `event overflow invalidates stream and schedules canonical recovery`() = runBlocking {
        connectWebSocket()
        val blocked = CompletableDeferred<Unit>()
        val subscriber = launch(start = CoroutineStart.UNDISPATCHED) {
            transport.events.collect {
                // 慢消费者卡住第一帧，后续流式帧填满缓冲，Transport 必须显式报告缺口。
                blocked.complete(Unit)
                delay(Long.MAX_VALUE)
            }
        }
        try {
            val socket = serverSocket.get()!!
            val delta = """{"event":"delta","chat_id":"chat-1","text":"chunk","turn_id":"turn-1"}"""
            socket.send(delta)
            withTimeout(2_000) { blocked.await() }
            repeat(140) { socket.send(delta) }
            val recovery = withTimeout(2_000) {
                transport.state.first { it.error == "websocket_event_buffer_full" }
            }
            assertTrue(recovery.needsCanonicalRefresh)
            assertEquals(TransportStatus.RECONNECTING, recovery.status)
        } finally {
            subscriber.cancel()
        }
    }

    @Test
    fun `stop captured on previous connection cannot reach new connection`() = runBlocking {
        connectWebSocket()
        val previous = transport.openConnectionGeneration()!!
        server.enqueue(webSocketUpgrade())
        transport.reconnect()
        withTimeout(2_000) {
            transport.state.first { it.status == TransportStatus.OPEN && it.canonicalRefreshGeneration != previous }
        }

        // 旧停止命令没有目标 turn 字段，因此必须在连接边界被拒绝而不是推迟发送。
        awaitIllegalStateMessage("stop_turn_not_connected") { transport.stopTurn("chat-1", previous) }
        assertNull(withTimeoutOrNull(150) { receivedFrames.receive() })
    }

    @Test
    fun `goal running fallback does not accept side channel message`() = runBlocking {
        connectWebSocket()

        val result = transport.sendMessage(
            chatId = "chat-1",
            content = "/status",
            startsNewRun = false,
        )
        val frame = json.parseToJsonElement(withTimeout(2_000) { receivedFrames.receive() }).jsonObject
        val turnId = frame.getValue("turn_id").jsonPrimitive.content
        assertFalse(frame.containsKey("starts_new_run"))

        serverSocket.get()!!.send(
            """{"event":"goal_status","chat_id":"chat-1","status":"running"}""",
        )
        assertNull(withTimeoutOrNull(150) { result.accepted.await() })

        serverSocket.get()!!.send(
            """{"event":"delta","chat_id":"chat-1","text":"ok","turn_id":"$turnId"}""",
        )
        withTimeout(2_000) { result.accepted.await() }
    }

    @Test
    fun `logout attachment reset prevents old chat from being reattached`() = runBlocking {
        connectWebSocket()
        transport.attach("old-account-chat")
        assertEquals("attach", receiveFrame().getValue("type").jsonPrimitive.content)

        // 模拟注销：清除会话级 attachment 后关闭并重新建立连接。
        transport.clearAttachments()
        transport.close()
        connectWebSocket()

        assertNull(withTimeoutOrNull(500) { receivedFrames.receive() })
    }

    @Test
    fun `ordinary reconnect preserves attachment for the same session`() = runBlocking {
        connectWebSocket()
        transport.attach("current-account-chat")
        assertEquals("attach", receiveFrame().getValue("type").jsonPrimitive.content)

        // 普通断线/重连没有更换认证主体，attachment 应继续恢复。
        transport.close()
        connectWebSocket()

        val reattached = receiveFrame()
        assertEquals("attach", reattached.getValue("type").jsonPrimitive.content)
        assertEquals("current-account-chat", reattached.getValue("chat_id").jsonPrimitive.content)
    }

    @Test
    fun `reconnect does not reattach previously selected idle chats`() = runBlocking {
        connectWebSocket()
        transport.attach("older-chat")
        receiveFrame()
        transport.attach("current-chat")
        receiveFrame()
        val previous = transport.openConnectionGeneration()!!
        server.enqueue(webSocketUpgrade())

        transport.reconnect()
        withTimeout(2_000) {
            transport.state.first { it.status == TransportStatus.OPEN && it.canonicalRefreshGeneration != previous }
        }

        // 已离开的闲置会话无需重新读取服务端元数据。
        assertEquals("current-chat", receiveFrame().getValue("chat_id").jsonPrimitive.content)
        assertNull(withTimeoutOrNull(150) { receivedFrames.receive() })
    }

    @Test
    fun `disconnect removes queued message after acceptance failure`() = runBlocking {
        // 先在后台激活一个已认证会话，使 Transport 保持“会话有效但暂不领取 WS Token”的状态。
        // 这样可以稳定构造尚未连通时的 outbound 队列，又不会依赖网络恢复去隐式激活已关闭会话。
        transport.onBackground()
        transport.connect()

        // 未连接时发送会把 message 放进 outbound；网络状态切换到不可用时，
        // pending 会失败，重连后不应再把这条已经失败的非幂等消息发出去。
        transport.attach("queued-chat")
        val result = transport.sendMessage(
            chatId = "queued-chat",
            content = "must-not-replay",
            acceptanceTimeoutMs = 5_000,
        )
        transport.setNetworkAvailable(false)

        try {
            result.accepted.await()
            throw AssertionError("expected connection_closed")
        } catch (error: IllegalStateException) {
            assertEquals("connection_closed", error.message)
        }

        // 回到前台时网络仍不可用，因此只恢复会话状态；直到网络真正恢复后才允许领取
        // 新的一次性 WS Token 并建立连接。
        transport.resume()
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverSocket.set(webSocket)
                        serverSockets += webSocket
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        receivedFrames.trySend(text)
                    }
                },
            ),
        )
        transport.setNetworkAvailable(true)
        withTimeout(2_000) { transport.state.first { it.status == TransportStatus.OPEN } }
        val first = withTimeoutOrNull(500) { receiveFrame() }
        // 当前会话仍需恢复 attach，但失败的 message 不能出现。
        assertEquals("attach", first?.getValue("type")?.jsonPrimitive?.content)
        assertNull(withTimeoutOrNull(500) { receiveFrame() })
    }

    @Test
    fun `healthy socket remains open beyond ten seconds in ordinary background`() = runBlocking {
        connectWebSocket()
        val credentialCallsBeforeBackground = credentials.reauthCalls.get()

        transport.onBackground()
        delay(10_500)

        // 客户端不能再用历史 10 秒计时器主动关闭健康 Socket，也不能偷偷领取新凭据。
        assertEquals(TransportStatus.OPEN, transport.state.value.status)
        assertFalse(transport.state.value.appForeground)
        assertEquals(credentialCallsBeforeBackground, credentials.reauthCalls.get())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `ordinary background disconnect waits for foreground before reconnecting`() = runBlocking {
        connectWebSocket()
        val credentialCallsBeforeDisconnect = credentials.reauthCalls.get()
        transport.onBackground()

        serverSocket.get()!!.close(1000, "background_disconnect")
        withTimeout(2_000) { transport.state.first { it.status == TransportStatus.CLOSED } }
        delay(1_300)

        // 没有 active-turn FGS 时，后台断线只记录 CLOSED，不领取 Bootstrap/WS 凭据。
        assertEquals(credentialCallsBeforeDisconnect, credentials.reauthCalls.get())
        assertEquals(1, server.requestCount)

        server.enqueue(webSocketUpgrade())
        transport.resume()
        withTimeout(2_000) { transport.state.first { it.status == TransportStatus.OPEN } }
        assertEquals(credentialCallsBeforeDisconnect + 1, credentials.reauthCalls.get())
    }

    @Test
    fun `credential failure does not block a later reconnect`() = runBlocking {
        connectWebSocket()
        credentials.failNextReauthentication()

        // 已打开连接断开后，下一次一次性凭据领取故意失败。Transport 必须先释放当前
        // reconnectJob，再安排后续退避；否则非空 Job 引用会永久阻塞下一轮重连。
        serverSocket.get()!!.close(1000, "trigger_reconnect")
        withTimeout(3_000) {
            while (credentials.reauthCalls.get() < 2) delay(10)
        }

        server.enqueue(webSocketUpgrade())
        withTimeout(5_000) {
            transport.state.first {
                it.status == TransportStatus.OPEN && credentials.reauthCalls.get() >= 3
            }
        }
        Unit
    }

    @Test
    fun `late failure from replaced reconnect cannot overwrite new open connection`() = runBlocking {
        connectWebSocket()
        val oldRequestStarted = CompletableDeferred<Unit>()
        val releaseOldFailure = CompletableDeferred<Unit>()
        credentials.nextRefresh.set {
            // 模拟无法立即取消的凭据请求，在新 Socket 打开之后才返回旧错误。
            withContext(NonCancellable) {
                oldRequestStarted.complete(Unit)
                releaseOldFailure.await()
                error("stale_reconnect_failure")
            }
        }
        try {
            serverSocket.get()!!.close(1000, "trigger_reconnect")
            withTimeout(3_000) { oldRequestStarted.await() }

            server.enqueue(webSocketUpgrade())
            transport.reconnect()
            withTimeout(2_000) {
                transport.state.first { it.status == TransportStatus.OPEN && credentials.reauthCalls.get() == 3 }
            }
            releaseOldFailure.complete(Unit)

            assertNull(withTimeoutOrNull(300) {
                transport.state.first { it.status != TransportStatus.OPEN }
            })
            assertNull(transport.state.value.error)
        } finally {
            releaseOldFailure.complete(Unit)
        }
    }

    @Test
    fun `manual reconnect replaces an open socket with fresh credentials`() = runBlocking {
        connectWebSocket()
        val credentialCallsBeforeReconnect = credentials.reauthCalls.get()
        server.enqueue(webSocketUpgrade())

        // Settings 中的 Reconnect 是显式用户操作：即使当前状态仍为 OPEN，也必须关闭旧 Socket，
        // 重新领取一次性 Token 并完成新握手，而不是退化成 connect() 的幂等“确保已连接”。
        transport.reconnect()
        withTimeout(3_000) {
            while (
                transport.state.value.status != TransportStatus.OPEN ||
                credentials.reauthCalls.get() <= credentialCallsBeforeReconnect
            ) {
                delay(10)
            }
        }

        assertEquals(credentialCallsBeforeReconnect + 1, credentials.reauthCalls.get())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `sent message disconnect reports delivery unknown`() = runBlocking {
        connectWebSocket()

        val result = transport.sendMessage(
            chatId = "chat-1",
            content = "message whose delivery becomes uncertain",
        )
        val frame = receiveFrame()
        val turnId = frame.getValue("turn_id").jsonPrimitive.content
        val error = async(start = CoroutineStart.UNDISPATCHED) {
            transport.errors.first { it is TransportError.DeliveryUnknown }
        }

        // 服务端已经收到客户端发送的 frame，但连接在 acceptance 到达前断开；
        // 此时客户端不能把结果伪装成“未发送”，而应明确报告投递状态未知。
        serverSocket.get()!!.close(1000, "connection_lost_after_send")

        awaitIllegalStateMessage("socket_delivery_unknown") { result.accepted.await() }
        assertEquals(
            TransportError.DeliveryUnknown("chat-1", turnId),
            withTimeout(2_000) { error.await() },
        )
    }

    @Test
    fun `websocket close code 1009 reports frame error without assuming sent message failed`() = runBlocking {
        connectWebSocket()

        val result = transport.sendMessage(
            chatId = "chat-1",
            content = "message rejected by websocket frame limit",
        )
        receiveFrame()
        val error = async(start = CoroutineStart.UNDISPATCHED) {
            transport.errors.first { it is TransportError.MessageTooBig }
        }

        // 1009 是连接级错误，提示帧超限，但已写出的消息仍需查历史确认。
        serverSocket.get()!!.close(1009, "frame_too_large")

        awaitIllegalStateMessage("socket_delivery_unknown") { result.accepted.await() }
        assertEquals(TransportError.MessageTooBig(), withTimeout(2_000) { error.await() })
        withTimeout(2_000) {
            transport.state.first { it.error == "message_too_big" && it.needsCanonicalRefresh }
        }
        Unit
    }

    @Test
    fun `network loss cancels reconnect before credential refresh`() = runBlocking {
        connectWebSocket()
        serverSocket.get()!!.close(1000, "trigger_reconnect")
        withTimeout(2_000) {
            transport.state.first { it.status == TransportStatus.RECONNECTING }
        }

        // scheduleReconnect 的退避窗口内网络恢复事件取消重连任务；取消后不应再
        // 调用凭据刷新，也不应在网络仍不可用时发起第二条 WebSocket 连接。
        transport.setNetworkAvailable(false)
        val reauthCallsAtCancellation = credentials.reauthCalls.get()
        delay(1_300)

        assertEquals(reauthCallsAtCancellation, credentials.reauthCalls.get())
        assertEquals(TransportStatus.CLOSED, transport.state.value.status)
        assertFalse(transport.state.value.networkAvailable)
        assertEquals(1, server.requestCount)
    }


    @Test
    fun `canonical refresh acknowledgement cannot clear a newer dirty generation`() {
        transport.setNetworkAvailable(false)
        val firstDirty = transport.state.value
        assertTrue(firstDirty.needsCanonicalRefresh)

        // 再经过一次独立网络边界，generation 必须推进。旧 HTTP 请求只持有 firstDirty 的代次，
        // 即使随后成功返回也不能清除第二次断线产生的新 dirty 状态。
        transport.setNetworkAvailable(true)
        transport.setNetworkAvailable(false)
        val latestDirty = transport.state.value
        assertTrue(latestDirty.canonicalRefreshGeneration > firstDirty.canonicalRefreshGeneration)

        assertFalse(transport.acknowledgeCanonicalRefresh(firstDirty.canonicalRefreshGeneration))
        assertTrue(transport.state.value.needsCanonicalRefresh)
        assertTrue(transport.acknowledgeCanonicalRefresh(latestDirty.canonicalRefreshGeneration))
        assertFalse(transport.state.value.needsCanonicalRefresh)
    }

    @Test
    fun `closed authentication session is not reactivated by lifecycle or network events`() = runBlocking {
        connectWebSocket()
        transport.close()
        val credentialCallsAfterClose = credentials.reauthCalls.get()

        // close() 表示认证会话已经结束。前台事件和网络恢复只能恢复已有会话，不能自行
        // 重新激活 Transport；否则登录页会产生无凭据退避任务，并阻塞随后真正的登录连接。
        transport.resume()
        transport.reconnect()
        transport.setNetworkAvailable(false)
        transport.setNetworkAvailable(true)
        delay(300)

        assertEquals(credentialCallsAfterClose, credentials.reauthCalls.get())
        assertEquals(TransportStatus.CLOSED, transport.state.value.status)

        // 新认证会话必须通过显式 connect() 激活，此时才允许领取下一枚一次性 Token。
        server.enqueue(webSocketUpgrade())
        transport.connect()
        withTimeout(2_000) { transport.state.first { it.status == TransportStatus.OPEN } }
        assertEquals(credentialCallsAfterClose + 1, credentials.reauthCalls.get())
    }

    @Test
    fun `ordinary turn rejected error fails matching message and emits typed error`() = runBlocking {
        connectWebSocket()

        val result = transport.sendMessage(chatId = "chat-1", content = "rejected turn")
        val turnId = receiveFrame().getValue("turn_id").jsonPrimitive.content
        val error = async(start = CoroutineStart.UNDISPATCHED) {
            transport.errors.first { it is TransportError.TurnRejected }
        }
        serverSocket.get()!!.send(
            """{"event":"error","chat_id":"chat-1","turn_id":"$turnId","detail":"turn_rejected","reason":"agent_busy"}""",
        )

        awaitIllegalStateMessage("turn_rejected") { result.accepted.await() }
        assertEquals(
            TransportError.TurnRejected("chat-1", turnId, "turn_rejected", "agent_busy"),
            withTimeout(2_000) { error.await() },
        )
    }

    @Test
    fun `workspace scope rejection fails pending new chat immediately`() = runBlocking {
        connectWebSocket()

        val newChat = async(SupervisorJob()) { transport.newChat(timeoutMs = 5_000) }
        val creation = receiveFrame()
        assertEquals("new_chat", creation.getValue("type").jsonPrimitive.content)
        val error = async(start = CoroutineStart.UNDISPATCHED) {
            transport.errors.first { it is TransportError.WorkspaceScopeRejected }
        }

        // new_chat 被拒绝时服务端还没有 chat_id/turn_id。Transport 必须直接结束 pending
        // 创建请求，不能让首次发送一直等到 20 秒超时后才恢复 Composer。
        serverSocket.get()!!.send(
            """{"event":"error","detail":"workspace_scope_rejected","reason":"workspace controls are localhost-only","request_id":${creation.getValue("request_id")}}""",
        )

        awaitIllegalStateMessage("workspace_scope_rejected: workspace controls are localhost-only") {
            newChat.await()
        }
        assertEquals(
            TransportError.WorkspaceScopeRejected(
                chatId = null,
                turnId = null,
                reason = "workspace controls are localhost-only",
            ),
            withTimeout(2_000) { error.await() },
        )
    }

    @Test
    fun `workspace scope rejected error fails matching message and emits typed error`() = runBlocking {
        connectWebSocket()

        val result = transport.sendMessage(chatId = "chat-1", content = "outside workspace")
        val turnId = receiveFrame().getValue("turn_id").jsonPrimitive.content
        val error = async(start = CoroutineStart.UNDISPATCHED) {
            transport.errors.first { it is TransportError.WorkspaceScopeRejected }
        }
        serverSocket.get()!!.send(
            """{"event":"error","chat_id":"chat-1","turn_id":"$turnId","detail":"workspace_scope_rejected","reason":"path_not_allowed"}""",
        )

        awaitIllegalStateMessage("workspace_scope_rejected") { result.accepted.await() }
        assertEquals(
            TransportError.WorkspaceScopeRejected("chat-1", turnId, "path_not_allowed"),
            withTimeout(2_000) { error.await() },
        )
    }

    @Test
    fun `transcription success preserves request wire format and resolves text`() = runBlocking {
        connectWebSocket()

        val result = async {
            transport.transcribeAudio(
                dataUrl = "data:audio/wav;base64,AA==",
                durationMs = 1_234,
                timeoutMs = 2_000,
            )
        }
        val frame = receiveFrame()
        val requestId = frame.getValue("request_id").jsonPrimitive.content
        assertEquals("transcribe_audio", frame.getValue("type").jsonPrimitive.content)
        assertEquals("data:audio/wav;base64,AA==", frame.getValue("data_url").jsonPrimitive.content)
        assertEquals("1234", frame.getValue("duration_ms").jsonPrimitive.content)

        serverSocket.get()!!.send(
            """{"event":"transcription_result","request_id":"$requestId","text":"hello from speech"}""",
        )
        assertEquals("hello from speech", withTimeout(2_000) { result.await() })
    }

    @Test
    fun `transcription failure completes with provider detail`() = runBlocking {
        connectWebSocket()

        // 使用独立 SupervisorJob 隔离“预期失败”的 async；否则 async 子协程的
        // 异常会沿 runBlocking 的结构化并发树提前取消测试本身。
        val result = async(SupervisorJob()) {
            transport.transcribeAudio(
                dataUrl = "data:audio/wav;base64,QQ==",
                timeoutMs = 2_000,
            )
        }
        val requestId = receiveFrame().getValue("request_id").jsonPrimitive.content
        serverSocket.get()!!.send(
            """{"event":"transcription_error","request_id":"$requestId","detail":"provider_unavailable","provider":"test-provider"}""",
        )

        awaitIllegalStateMessage("provider_unavailable") { result.await() }
    }

    @Test
    fun `transcription cancellation removes local pending request`() = runBlocking {
        connectWebSocket()

        val cancelled = async {
            transport.transcribeAudio(
                dataUrl = "data:audio/wav;base64,YmFk",
                timeoutMs = 5_000,
            )
        }
        val cancelledFrame = receiveFrame()
        val cancelledRequestId = cancelledFrame.getValue("request_id").jsonPrimitive.content
        cancelled.cancel()
        cancelled.join()
        assertTrue(cancelled.isCancelled)

        // 取消只结束本地等待；迟到的服务端响应不能填充已取消的请求，且后续
        // transcription 请求仍应能建立新的 pending 条目并正常完成。
        serverSocket.get()!!.send(
            """{"event":"transcription_result","request_id":"$cancelledRequestId","text":"late result"}""",
        )
        val next = async {
            transport.transcribeAudio(
                dataUrl = "data:audio/wav;base64,Z29vZA==",
                timeoutMs = 2_000,
            )
        }
        val nextRequestId = receiveFrame().getValue("request_id").jsonPrimitive.content
        serverSocket.get()!!.send(
            """{"event":"transcription_result","request_id":"$nextRequestId","text":"next result"}""",
        )
        assertEquals("next result", withTimeout(2_000) { next.await() })
    }

    @Test
    fun `transcription timeout removes pending request`() = runBlocking {
        connectWebSocket()

        // 同样隔离预期的超时异常，确保断言能够拿到 deferred 的失败结果。
        val result = async(SupervisorJob()) {
            transport.transcribeAudio(
                dataUrl = "data:audio/wav;base64,dGltZW91dA==",
                timeoutMs = 100,
            )
        }
        receiveFrame()

        awaitIllegalStateMessage("transcription_timeout") { result.await() }
    }

    @Test
    fun `goal running with turn id accepts only the matching pending message`() = runBlocking {
        connectWebSocket()

        val first = transport.sendMessage(chatId = "chat-1", content = "first", startsNewRun = true)
        val firstFrame = receiveFrame()
        val firstTurnId = firstFrame.getValue("turn_id").jsonPrimitive.content
        val second = transport.sendMessage(chatId = "chat-1", content = "second", startsNewRun = true)
        val secondFrame = receiveFrame()
        val secondTurnId = secondFrame.getValue("turn_id").jsonPrimitive.content

        serverSocket.get()!!.send(
            """{"event":"goal_status","chat_id":"chat-1","status":"running","turn_id":"$secondTurnId"}""",
        )

        assertNull(withTimeoutOrNull(100) { first.accepted.await() })
        withTimeout(2_000) { second.accepted.await() }

        serverSocket.get()!!.send(
            """{"event":"message_accepted","chat_id":"chat-1","turn_id":"$firstTurnId"}""",
        )
        withTimeout(2_000) { first.accepted.await() }
    }

    @Test
    fun `goal running without turn id does not choose an arbitrary pending message`() = runBlocking {
        connectWebSocket()

        val first = transport.sendMessage(chatId = "chat-1", content = "first", startsNewRun = true)
        val firstFrame = receiveFrame()
        val firstTurnId = firstFrame.getValue("turn_id").jsonPrimitive.content
        val second = transport.sendMessage(chatId = "chat-1", content = "second", startsNewRun = true)
        val secondFrame = receiveFrame()
        val secondTurnId = secondFrame.getValue("turn_id").jsonPrimitive.content

        serverSocket.get()!!.send(
            """{"event":"goal_status","chat_id":"chat-1","status":"running"}""",
        )

        assertNull(withTimeoutOrNull(100) { first.accepted.await() })
        assertNull(withTimeoutOrNull(100) { second.accepted.await() })

        serverSocket.get()!!.send(
            """{"event":"message_accepted","chat_id":"chat-1","turn_id":"$firstTurnId"}""",
        )
        serverSocket.get()!!.send(
            """{"event":"message_accepted","chat_id":"chat-1","turn_id":"$secondTurnId"}""",
        )
        withTimeout(2_000) { first.accepted.await() }
        withTimeout(2_000) { second.accepted.await() }
    }

    @Test
    fun `goal running fallback accepts normal new run message`() = runBlocking {
        connectWebSocket()

        val result = transport.sendMessage(
            chatId = "chat-1",
            content = "hello",
            startsNewRun = true,
        )
        withTimeout(2_000) { receivedFrames.receive() }

        serverSocket.get()!!.send(
            """{"event":"goal_status","chat_id":"chat-1","status":"running"}""",
        )

        withTimeout(2_000) { result.accepted.await() }
    }

    private suspend fun receiveFrame() =
        json.parseToJsonElement(withTimeout(2_000) { receivedFrames.receive() }).jsonObject

    private suspend fun awaitIllegalStateMessage(
        expected: String,
        block: suspend () -> Unit,
    ) {
        val failure = runCatching { block() }.exceptionOrNull()
        assertEquals(expected, (failure as? IllegalStateException)?.message)
    }

    private suspend fun connectWebSocket() {
        // 客户端与 MockWebServer 各自在独立线程收到 onOpen：Transport 进入 OPEN 时，服务端
        // listener 可能尚未来得及写入 serverSocket。测试后续若立即 close/send 就会偶发空指针。
        // 这里按已建立的服务端 Socket 数量等待“本轮”连接完成，而不是只判断引用非空；后者在
        // 重连场景可能仍指向上一条已关闭连接，无法形成可靠的测试同步边界。
        val expectedServerSocketCount = serverSockets.size + 1
        server.enqueue(webSocketUpgrade())
        transport.connect()
        withTimeout(2_000) {
            transport.state.first { it.status == TransportStatus.OPEN }
            while (serverSockets.size < expectedServerSocketCount || serverSocket.get() == null) {
                delay(10)
            }
        }
    }

    private fun webSocketUpgrade() = MockResponse().withWebSocketUpgrade(
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                serverSocket.set(webSocket)
                serverSockets += webSocket
                if (tearingDown.get()) {
                    // 清理阶段若遇到晚到的服务端握手回调，立即发起 close 释放 MockWebServer 读线程。
                    webSocket.close(1000, "test_done")
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                // 收到客户端关闭帧时主动完成关闭握手，避免服务端读线程滞留导致 MockWebServer.shutdown() 超时。
                webSocket.close(1000, "client_closing")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                receivedFrames.trySend(text)
            }
        },
    )

    private data class TestCredentials(
        val url: String,
    ) : WebSocketCredentialProvider {
        val reauthCalls = AtomicInteger()
        val nextRefresh = AtomicReference<(suspend () -> String)?>(null)
        private val failuresRemaining = AtomicInteger()

        fun failNextReauthentication() {
            failuresRemaining.incrementAndGet()
        }

        override suspend fun freshWebSocketUrl(): String {
            reauthCalls.incrementAndGet()
            nextRefresh.getAndSet(null)?.let { return it() }
            // 失败次数必须在零处饱和。若直接 getAndDecrement()，每次成功调用都会把计数减成
            // 负数，随后 failNextReauthentication() 只会加回零，导致“下一次失败”测试失真。
            val shouldFail = failuresRemaining.getAndUpdate { remaining ->
                if (remaining > 0) remaining - 1 else 0
            } > 0
            if (shouldFail) {
                throw IllegalStateException("reauthentication_failed")
            }
            return url
        }

        override fun maxFrameBytes(): Int? = null
    }
}
