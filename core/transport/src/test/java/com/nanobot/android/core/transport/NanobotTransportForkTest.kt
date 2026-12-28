package com.nanobot.android.core.transport

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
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
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class NanobotTransportForkTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var transport: NanobotTransport
    private lateinit var credentials: TestCredentials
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
        credentials = TestCredentials(server.url("/ws").toString())
        transport = NanobotTransport(client, json, credentials)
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
    fun `fork frame preserves wire fields and trims optional title`() = runBlocking {
        connectWebSocket()

        val request = async {
            transport.forkChat(
                sourceChatId = "source-chat",
                beforeUserIndex = 7,
                title = "  Fork title  ",
            )
        }
        val payload = json.parseToJsonElement(withTimeout(2_000) { receivedFrames.receive() }).jsonObject

        assertEquals("fork_chat", payload.getValue("type").jsonPrimitive.content)
        assertEquals("source-chat", payload.getValue("source_chat_id").jsonPrimitive.content)
        assertEquals(7, payload.getValue("before_user_index").jsonPrimitive.int)
        assertEquals("Fork title", payload.getValue("title").jsonPrimitive.content)

        // ready 只是握手事件，fork 请求必须等待对应的 attached 响应。
        serverSocket.get()!!.send(
            """{"event":"ready","chat_id":"default-chat","client_id":"server"}""",
        )
        assertNull(withTimeoutOrNull(100) { request.await() })
        serverSocket.get()!!.send("""{"event":"attached","chat_id":"forked-chat","request_id":${payload.getValue("request_id")}}""")
        assertEquals("forked-chat", withTimeout(2_000) { request.await() })
    }

    @Test
    fun `known attach event does not complete pending fork request`() = runBlocking {
        connectWebSocket()
        transport.attach("existing-chat")
        assertEquals("attach", receiveFrame().getValue("type").jsonPrimitive.content)

        val request = async { transport.forkChat("source-chat", beforeUserIndex = 0) }
        val payload = receiveFrame()
        assertEquals("fork_chat", payload.getValue("type").jsonPrimitive.content)

        // 普通 attach 没有请求编号，不能完成正在等待的分支请求。
        serverSocket.get()!!.send("""{"event":"attached","chat_id":"existing-chat"}""")
        assertNull(withTimeoutOrNull(200) { request.await() })

        serverSocket.get()!!.send("""{"event":"attached","chat_id":"forked-chat","request_id":${payload.getValue("request_id")}}""")
        assertEquals("forked-chat", withTimeout(2_000) { request.await() })
    }

    @Test
    fun `attached event also completes fork request`() = runBlocking {
        connectWebSocket()

        val request = async { transport.forkChat("source-chat", beforeUserIndex = 0) }
        val payload = json.parseToJsonElement(withTimeout(2_000) { receivedFrames.receive() }).jsonObject
        assertFalse(payload.containsKey("title"))

        serverSocket.get()!!.send("""{"event":"attached","chat_id":"forked-chat","request_id":${payload.getValue("request_id")}}""")
        assertEquals("forked-chat", withTimeout(2_000) { request.await() })
    }

    @Test
    fun `late success and error cannot claim a later chat request`() = runBlocking {
        connectWebSocket()
        val first = async { runCatching { transport.newChat(timeoutMs = 500) } }
        val staleId = receiveFrame().getValue("request_id")
        assertEquals("new chat timeout", first.await().exceptionOrNull()?.message)

        val second = async { transport.forkChat("source-chat", beforeUserIndex = 1) }
        val currentId = receiveFrame().getValue("request_id")
        // 将过期成功、过期失败与普通挂接交叉送达，只有第二个请求自己的回执能完成它。
        serverSocket.get()!!.send("""{"event":"attached","chat_id":"old","request_id":$staleId}""")
        serverSocket.get()!!.send("""{"event":"error","detail":"workspace_scope_rejected","request_id":$staleId}""")
        serverSocket.get()!!.send("""{"event":"attached","chat_id":"unrelated"}""")
        assertNull(withTimeoutOrNull(200) { second.await() })
        serverSocket.get()!!.send("""{"event":"attached","chat_id":"actual-fork","request_id":$currentId}""")
        assertEquals("actual-fork", withTimeout(2_000) { second.await() })
    }

    @Test
    fun `invalid fork position is rejected before a request is queued`() {
        val negative = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { transport.forkChat("source-chat", beforeUserIndex = -1) }
        }
        assertEquals("invalid_fork_position", negative.message)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { transport.forkChat("   ", beforeUserIndex = 0) }
        }
    }

    @Test
    fun `fork timeout removes an unsent queued frame`() = runBlocking {
        val error = runCatching {
            transport.forkChat("source-chat", beforeUserIndex = 1, timeoutMs = 75)
        }.exceptionOrNull()
        assertEquals("fork timeout", error?.message)

        connectWebSocket()
        assertNull(withTimeoutOrNull(250) { receivedFrames.receive() })
    }

    @Test
    fun `new chat and fork share one pending request slot`() = runBlocking {
        val fork = async(start = CoroutineStart.UNDISPATCHED) {
            transport.forkChat("source-chat", beforeUserIndex = 1, timeoutMs = 5_000)
        }

        val error = runCatching { transport.newChat(timeoutMs = 50) }.exceptionOrNull()
        assertEquals("new_chat_pending", error?.message)
        fork.cancelAndJoin()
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

    private suspend fun receiveFrame() =
        json.parseToJsonElement(withTimeout(2_000) { receivedFrames.receive() }).jsonObject

    private data class TestCredentials(
        val url: String,
    ) : WebSocketCredentialProvider {
        override suspend fun freshWebSocketUrl(): String = url
        override fun maxFrameBytes(): Int? = null
    }
}
