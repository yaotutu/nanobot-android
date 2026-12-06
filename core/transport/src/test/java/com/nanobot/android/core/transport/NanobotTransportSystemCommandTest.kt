package com.nanobot.android.core.transport

import com.nanobot.android.core.model.InboundEvent
import com.nanobot.android.core.network.GatewayException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class NanobotTransportSystemCommandTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var transport: NanobotTransport
    private val receivedFrames = Channel<String>(Channel.UNLIMITED)
    private val serverSocket = AtomicReference<WebSocket?>()
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpClient()
        transport = NanobotTransport(
            client = client,
            json = json,
            credentials = TestCredentials(server.url("/ws").toString()),
        )
    }

    @After
    fun tearDown() {
        transport.close()
        serverSocket.getAndSet(null)?.close(1000, "test_done")
        client.dispatcher.executorService.shutdownNow()
        client.connectionPool.evictAll()
        server.shutdown()
    }

    @Test
    fun `webui mutation requires open socket and matches the server request id`() = runBlocking {
        val payload = json.parseToJsonElement("""{"session_key":"test:fixture"}""").jsonObject
        // 尚未连接时应立即失败，不能在稍后认证恢复时悄悄重放删除。
        val offline = runCatching { transport.requestWebUiMutation("session.delete", payload) }
        assertEquals("webui_mutation_not_connected", offline.exceptionOrNull()?.message)
        connectWebSocket()
        assertNull(withTimeoutOrNull(150) { receivedFrames.receive() })

        val request = async { transport.requestWebUiMutation("session.delete", payload) }
        val frame = json.parseToJsonElement(withTimeout(2_000) { receivedFrames.receive() }).jsonObject
        val id = frame.getValue("request_id").jsonPrimitive.content
        assertEquals("webui_request", frame.getValue("type").jsonPrimitive.content)
        assertEquals("session.delete", frame.getValue("action").jsonPrimitive.content)
        assertEquals(payload, frame.getValue("payload"))
        serverSocket.get()!!.send("""{"event":"webui_response","request_id":"other","ok":true,"result":false}""")
        serverSocket.get()!!.send("""{"event":"webui_response","request_id":"$id","ok":true,"result":{"deleted":true}}""")
        assertTrue(withTimeout(2_000) { request.await() }.jsonObject.getValue("deleted").jsonPrimitive.boolean)
    }

    @Test
    fun `webui rejection preserves status and disconnected writes report unknown delivery`() = runBlocking {
        connectWebSocket()
        val payload = json.parseToJsonElement("{}").jsonObject
        val rejection = async { runCatching { transport.requestWebUiMutation("session.delete", payload) } }
        val rejectedFrame = json.parseToJsonElement(withTimeout(2_000) { receivedFrames.receive() }).jsonObject
        val id = rejectedFrame.getValue("request_id").jsonPrimitive.content
        serverSocket.get()!!.send("""{"event":"webui_response","request_id":"$id","ok":false,"error":{"status":403,"message":"access_denied"}}""")
        val error = withTimeout(2_000) { rejection.await() }.exceptionOrNull() as GatewayException.Http
        assertEquals(403, error.status)

        // 远端可能在断线之前已执行请求，连接关闭只能标记未知，交由上层刷新真实状态。
        val interrupted = async { runCatching { transport.requestWebUiMutation("session.delete", payload) } }
        withTimeout(2_000) { receivedFrames.receive() }
        transport.close()
        assertEquals("webui_mutation_delivery_unknown",
            withTimeout(2_000) { interrupted.await() }.exceptionOrNull()?.message)
    }

    @Test
    fun `system command uses exact message wire frame and message response stays private`() = runBlocking {
        connectWebSocket()
        val emitted = Channel<InboundEvent>(Channel.UNLIMITED)
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            transport.events.collect { emitted.send(it) }
        }

        val request = async { transport.sendSystemCommand("chat-id", "/model fast") }
        val payload = json.parseToJsonElement(withTimeout(2_000) { receivedFrames.receive() }).jsonObject
        val turnId = payload.getValue("turn_id").jsonPrimitive.content

        assertEquals("message", payload.getValue("type").jsonPrimitive.content)
        assertEquals("chat-id", payload.getValue("chat_id").jsonPrimitive.content)
        assertEquals("/model fast", payload.getValue("content").jsonPrimitive.content)
        assertTrue(turnId.startsWith("webui-system:"))
        assertTrue(payload.getValue("webui").jsonPrimitive.boolean)

        serverSocket.get()!!.send(
            """{"event":"message","chat_id":"chat-id","text":"ok","turn_id":"$turnId"}""",
        )
        withTimeout(2_000) { request.await() }
        assertNull(withTimeoutOrNull(150) { emitted.receive() })
        collector.cancel()
    }

    @Test
    fun `turn end resolves system command without emitting a chat event`() = runBlocking {
        connectWebSocket()
        val emitted = Channel<InboundEvent>(Channel.UNLIMITED)
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            transport.events.collect { emitted.send(it) }
        }

        val request = async { transport.sendSystemCommand("chat-id", "/model fast") }
        val payload = json.parseToJsonElement(withTimeout(2_000) { receivedFrames.receive() }).jsonObject
        val turnId = payload.getValue("turn_id").jsonPrimitive.content
        serverSocket.get()!!.send(
            """{"event":"turn_end","chat_id":"chat-id","turn_id":"$turnId"}""",
        )

        withTimeout(2_000) { request.await() }
        assertNull(withTimeoutOrNull(150) { emitted.receive() })
        collector.cancel()
    }

    @Test
    fun `system error rejects command and is not emitted`() = runBlocking {
        connectWebSocket()
        val emitted = Channel<InboundEvent>(Channel.UNLIMITED)
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            transport.events.collect { emitted.send(it) }
        }

        val request = async {
            runCatching { transport.sendSystemCommand("chat-id", "/model fast") }
        }
        val payload = json.parseToJsonElement(withTimeout(2_000) { receivedFrames.receive() }).jsonObject
        val turnId = payload.getValue("turn_id").jsonPrimitive.content
        serverSocket.get()!!.send(
            """{"event":"error","chat_id":"chat-id","detail":"invalid_model","reason":"missing","turn_id":"$turnId"}""",
        )

        val error = withTimeout(2_000) { request.await() }.exceptionOrNull()
        assertEquals("invalid_model: missing", error?.message)
        assertNull(withTimeoutOrNull(150) { emitted.receive() })
        collector.cancel()
    }

    @Test
    fun `network unavailable rejects before queuing a system command`() = runBlocking {
        transport.setNetworkAvailable(false)

        val error = runCatching {
            transport.sendSystemCommand("chat-id", "/model fast")
        }.exceptionOrNull()

        assertEquals("network_unavailable", error?.message)
        assertNull(withTimeoutOrNull(150) { receivedFrames.receive() })
    }

    private suspend fun connectWebSocket() {
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverSocket.set(webSocket)
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        // 收到客户端关闭帧时主动完成关闭握手，避免服务端读线程滞留导致 MockWebServer.shutdown() 超时。
                        webSocket.close(1000, "client_closing")
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        receivedFrames.trySend(text)
                    }
                },
            ),
        )
        transport.connect()
        withTimeout(2_000) {
            transport.state.first { it.status == TransportStatus.OPEN }
        }
    }

    private data class TestCredentials(
        val url: String,
    ) : WebSocketCredentialProvider {
        override suspend fun freshWebSocketUrl(): String = url
        override fun maxFrameBytes(): Int? = null
    }
}