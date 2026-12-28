package com.nanobot.android.core.transport

import com.nanobot.android.core.model.UploadedMedia
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import com.nanobot.android.core.model.InboundEvent
import com.nanobot.android.core.model.SystemCommandResult
import com.nanobot.android.core.model.OutboundFrame
import com.nanobot.android.core.model.OutboundMedia
import com.nanobot.android.core.model.UiCliAppAttachment
import com.nanobot.android.core.model.UiMcpPresetAttachment
import com.nanobot.android.core.model.WorkspaceScope
import com.nanobot.android.core.network.GatewayException
import com.nanobot.android.core.network.GatewayMutationTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * 新建 WebSocket 所需的一次性凭据能力。
 *
 * 服务端会在握手成功时消费 Bootstrap 下发的 WebSocket Token，因此通信层每次真正创建
 * Socket 都必须调用 [freshWebSocketUrl] 领取一个尚未使用的 URL，不能保存并复用旧值。
 */
interface WebSocketCredentialProvider {
    suspend fun freshWebSocketUrl(): String?
    fun maxFrameBytes(): Int?
}

enum class TransportStatus { IDLE, CONNECTING, OPEN, RECONNECTING, CLOSED, ERROR }
data class TransportState(
    val status: TransportStatus = TransportStatus.IDLE,
    val networkAvailable: Boolean = true,
    val lastOpenedAt: Long? = null,
    val lastActivityAt: Long? = null,
    val needsCanonicalRefresh: Boolean = false,
    /**
     * 每次可能丢失 WebSocket 事件的连接边界都会递增此代次。
     *
     * Repository 只能确认自己发起请求时看到的代次；如果请求期间又发生断线，旧请求即使成功
     * 也不能清除新一轮 dirty 状态，否则后台完成的 turn 可能永远得不到 HTTP 规范快照补偿。
     */
    val canonicalRefreshGeneration: Long = 0L,
    val error: String? = null,
    /** HTTP 恢复协调器只在用户可见的前台执行规范快照收敛。 */
    val appForeground: Boolean = true,
)
sealed interface TransportError { data class MessageTooBig(val chatId: String? = null, val turnId: String? = null) : TransportError; data class DeliveryUnknown(val chatId: String, val turnId: String) : TransportError; data class TurnRejected(val chatId: String, val turnId: String, val detail: String?, val reason: String?) : TransportError; data class WorkspaceScopeRejected(val chatId: String?, val turnId: String?, val reason: String?) : TransportError }
data class MessageSendResult(val turnId: String, val accepted: CompletableDeferred<Unit>)

@Singleton
class NanobotTransport @Inject constructor(
    @param:com.nanobot.android.core.network.WebSocketClient private val client: OkHttpClient,
    private val json: Json,
    private val credentials: WebSocketCredentialProvider,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableState = MutableStateFlow(TransportState())
    private val mutableEvents = MutableSharedFlow<InboundEvent>(extraBufferCapacity = 128)
    private val mutableErrors = MutableSharedFlow<TransportError>(extraBufferCapacity = 32)
    // 重连只恢复当前会话及仍在执行的订阅，避免逐个 hydrate 本次登录打开过的所有历史会话。
    private var selectedChatId: String? = null
    private val activeChats = linkedMapOf<String, String?>()
    // 完成事件可能先于 ACK 到达。保留最近结束的回合，后到的接收回执仍可确认送达，
    // 但不能重新打开已结束的运行状态或成为重连时要自动挂接的目标。
    private val finishedRuns = linkedSetOf<Pair<String, String>>()
    private val outbound = ArrayDeque<QueuedFrame>()
    /** pending 请求统一由关联表管理，避免协议路由、超时和断线各自维护一份清理规则。 */
    private val requests = TransportRequestRegistry()
    // 授权使用 Socket 对象作身份，重连时不复用旧连接上传的临时文件引用。
    private val uploadGrant = MutableStateFlow<Pair<WebSocket, InboundEvent.AttachmentUploadGrant>?>(null)
    private val attachmentUploader = AttachmentUploader(client, json)

    class PreparedMedia internal constructor(
        internal val socket: WebSocket,
        internal val references: List<UploadedMedia>,
    )

    suspend fun uploadMedia(media: List<OutboundMedia>): PreparedMedia? {
        if (media.isEmpty()) return null
        val owner = synchronized(this) {
            checkNotNull(socket?.takeIf { state.value.status == TransportStatus.OPEN }) { "attachment_upload_not_ready" }
        }
        // WebSocket 升级成功后 ready 才下发上传令牌。仅等待这条连接的授权，不跨重连等待。
        val (_, grant) = withTimeoutOrNull(3_000) { uploadGrant.first { it?.first === owner } }
            ?: error("attachment_upload_not_ready")
        check(grant.path == "/api/attachments" && grant.token.isNotBlank()) { "attachment_upload_not_ready" }
        val url = owner.request().url.newBuilder().encodedPath(grant.path).query(null).build()
        return withContext(Dispatchers.IO) {
            val uploaded = media.map { entry ->
                // 每个文件上传前检查 Socket 身份，发送前还会校验整批引用的归属。
                check(synchronized(this@NanobotTransport) { socket === owner }) { "attachment_connection_changed" }
                attachmentUploader.upload(url, grant.token, entry)
            }
            PreparedMedia(owner, uploaded)
        }
    }

    private var socket: WebSocket? = null
    private var reconnectAttempt = 0
    private var reconnectJob: Job? = null
    private var credentialJob: Job? = null
    private var connectionGeneration = 0L

    /**
     * Transport 是否属于一个已经建立的登录会话。
     *
     * 该状态只由 [connect]（认证成功）和 [close]（退出/认证失效）改变；前后台切换与
     * 网络恢复只能暂停或恢复已有会话，绝不能隐式把已关闭的认证会话重新激活。
     */
    private var sessionActive = false
    private var networkAvailable = true
    private var backgroundAt: Long? = null
    private var handshakeWatchdog: Job? = null

    val state: StateFlow<TransportState> = mutableState.asStateFlow()
    val events: SharedFlow<InboundEvent> = mutableEvents.asSharedFlow()
    val errors: SharedFlow<TransportError> = mutableErrors.asSharedFlow()

    /** 认证成功后激活实时通信；重复调用只会确保当前会话已连接，不会创建并行 Socket。 */
    @Synchronized fun connect() {
        sessionActive = true
        connectIfEligible()
    }

    /**
     * 用户显式要求重连当前认证会话。
     *
     * 与 [connect] 不同，该入口不会激活一个已关闭的认证会话；它只会替换当前会话已有的
     * Socket/连接任务，并重新领取一次性 WS Token。这样 Settings 的 Reconnect 不会在登录页
     * 制造后台重连，同时在连接仍显示 OPEN 时也确实执行一次新的握手。
     */
    @Synchronized fun reconnect() {
        if (!sessionActive || !networkAvailable || !canStartConnectionLocked()) return
        restartConnection("manual_reconnect", immediate = true)
    }

    /**
     * 根据认证会话、前后台和网络三个正交条件决定是否真正领取一次性凭据。
     *
     * 这里是所有初次连接入口的唯一闸门。尤其不能在登录页、后台或离线状态下启动
     * Bootstrap，否则生命周期事件会反向制造无凭据重连和一次性 Token 浪费。
     */
    @Synchronized private fun connectIfEligible() {
        if (!sessionActive || !canStartConnectionLocked() || !networkAvailable || socket != null || credentialJob != null || reconnectJob != null) return
        val expectedGeneration = connectionGeneration
        val reconnecting = reconnectAttempt > 0
        mutableState.value = mutableState.value.copy(
            status = if (reconnecting) TransportStatus.RECONNECTING else TransportStatus.CONNECTING,
            error = null,
        )
        credentialJob = scope.launch {
            var failure: Throwable? = null
            val url = try {
                // 初次连接和前台恢复同样必须领取一次性 Token；凭据获取是 suspend 操作，
                // 放在 Transport scope 中执行，避免在 Activity/ViewModel 或 OkHttp 线程中阻塞。
                credentials.freshWebSocketUrl()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failure = error
                null
            }
            synchronized(this@NanobotTransport) {
                if (connectionGeneration != expectedGeneration) return@synchronized
                credentialJob = null
                if (url != null && socket == null && sessionActive && canStartConnectionLocked() && networkAvailable) {
                    open(url, reconnecting = reconnecting)
                } else if (sessionActive && canStartConnectionLocked() && networkAvailable && socket == null) {
                    mutableState.value = mutableState.value.copy(
                        status = TransportStatus.RECONNECTING,
                        error = failure?.message ?: "websocket_credentials_unavailable",
                    )
                    scheduleReconnect()
                }
            }
        }
    }

    @Synchronized fun close() {
        sessionActive = false
        connectionGeneration += 1L
        credentialJob?.cancel()
        credentialJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        handshakeWatchdog?.cancel()
        handshakeWatchdog = null
        val active = socket
        socket = null
        uploadGrant.value = null
        rejectPendingOnDisconnect(messageTooBig = false)
        outbound.clear()
        active?.close(1000, "client_closed")
        mutableState.value = mutableState.value.copy(status = TransportStatus.CLOSED)
    }

    /** 认证主体变化时清除挂接目标及回合状态，避免新连接订阅旧 Gateway 的会话。 */
    @Synchronized fun clearAttachments() {
        selectedChatId = null
        activeChats.clear()
        finishedRuns.clear()
    }

    @Synchronized fun onBackground() {
        backgroundAt = System.currentTimeMillis()
        mutableState.value = mutableState.value.copy(appForeground = false)

        // 健康 OPEN Socket 不再受任何“后台 10 秒”客户端计时器限制；OkHttp 的 WebSocket ping
        // 会继续探测真实断线。后台只取消尚未完成的握手、凭据领取和后续重连，避免在系统限制下
        // 继续制造 Bootstrap 请求；未发送成功的正文和附件由 Composer Draft 独立保存。
        cancelBackgroundConnectionWorkLocked()
    }

    @Synchronized fun resume() {
        backgroundAt = null
        mutableState.value = mutableState.value.copy(appForeground = true)

        // 回前台是用户可见的恢复边界：如果后台期间 Socket 已真实断开，立即取消旧退避并重新
        // 领取凭据；如果健康 OPEN Socket 仍在，则原样复用，不能因为离开超过 10 秒主动销毁它。
        if (!sessionActive) return
        reconnectAttempt = 0
        reconnectJob?.cancel()
        reconnectJob = null
        connectIfEligible()
    }

    /**
     * 普通后台只能保留已经 OPEN 的健康 Socket；任何尚未完成的新连接副作用都必须停止。
     *
     * 不能只取消 credential/reconnect Job：OkHttp Socket 可能已创建但仍在握手，若保留该引用，
     * onOpen 回调仍会在锁屏后把连接打开，绕过后台连接资格。OPEN Socket 则明确保留常驻。
     */
    @Synchronized private fun cancelBackgroundConnectionWorkLocked() {
        connectionGeneration += 1L
        credentialJob?.cancel()
        credentialJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        if (mutableState.value.status != TransportStatus.OPEN) {
            handshakeWatchdog?.cancel()
            handshakeWatchdog = null
            val connectingSocket = socket
            socket = null
            uploadGrant.value = null
            connectingSocket?.cancel()
            mutableState.value = mutableState.value.copy(status = TransportStatus.CLOSED)
        }
    }

    @Synchronized private fun canStartConnectionLocked(): Boolean = backgroundAt == null

    @Synchronized fun setNetworkAvailable(available: Boolean) {
        if (networkAvailable == available) return
        networkAvailable = available
        mutableState.value = mutableState.value.copy(networkAvailable = available)
        if (!available) {
            connectionGeneration += 1L
            credentialJob?.cancel()
            credentialJob = null
            reconnectJob?.cancel()
            reconnectJob = null
            handshakeWatchdog?.cancel()
            handshakeWatchdog = null
            val active = socket
            socket = null
            uploadGrant.value = null
            rejectPendingOnDisconnect(messageTooBig = false)
            active?.cancel()
            markCanonicalRefreshNeededLocked { current ->
                current.copy(status = TransportStatus.CLOSED)
            }
        } else {
            reconnectAttempt = 0
            connectIfEligible()
        }
    }

    fun attach(chatId: String) {
        if (chatId.isBlank()) return
        synchronized(this) {
            selectedChatId = chatId
            sendIfOpen(OutboundFrame.Attach(chatId))
        }
    }

    /** 断线期间不上报旧阅读动作，重连后以 Gateway 的完整会话状态重新核对。 */
    @Synchronized
    fun updateDialogueUnread(sessionKey: String, unread: Boolean): Boolean =
        state.value.status == TransportStatus.OPEN && sendIfOpen(OutboundFrame.UpdateDialogueUnread(sessionKey, unread))

    suspend fun newChat(scope: WorkspaceScope? = null, timeoutMs: Long = 20_000): String =
        requestChat(timeoutMs, "new chat timeout") { requestId -> OutboundFrame.NewChat(scope, requestId) }

    suspend fun forkChat(
        sourceChatId: String,
        beforeUserIndex: Int,
        title: String? = null,
        timeoutMs: Long = 5_000,
    ): String {
        require(sourceChatId.isNotBlank() && beforeUserIndex >= 0) { "invalid_fork_position" }
        return requestChat(timeoutMs, "fork timeout") { requestId ->
            OutboundFrame.ForkChat(
                sourceChatId = sourceChatId,
                beforeUserIndex = beforeUserIndex,
                title = title?.trim()?.takeIf(String::isNotEmpty),
                requestId = requestId,
            )
        }
    }

    /** 连接锁同时保护登记与写入，断线清理无法插入两步之间，阻止已取消的创建帧进入新连接。 */
    private suspend fun requestChat(
        timeoutMs: Long,
        timeoutMessage: String,
        frame: (String) -> OutboundFrame,
    ): String {
        val requestId = UUID.randomUUID().toString()
        val request = CompletableDeferred<String>()
        val queueId = chatRequestQueueId(requestId)
        synchronized(this) {
            check(networkAvailable) { "network_unavailable" }
            requests.registerNewChat(requestId, request)
            enqueue(queueId, frame(requestId))
        }
        return awaitWithTimeout(request, timeoutMs, timeoutMessage) {
            synchronized(this) {
                if (requests.takeNewChat(requestId) != null) removeQueued(queueId)
            }
        }
    }

    fun sendMessage(
        chatId: String,
        content: String,
        media: PreparedMedia? = null,
        cliApps: List<UiCliAppAttachment> = emptyList(),
        mcpPresets: List<UiMcpPresetAttachment> = emptyList(),
        quotedContext: String? = null,
        workspaceScope: WorkspaceScope? = null,
        startsNewRun: Boolean = true,
        acceptanceTimeoutMs: Long = 20_000,
        persistedTurnId: String? = null,
        directTurnId: String? = null,
        expectedQueueConnection: Long? = null,
    ): MessageSendResult {
        // 两种已落盘的 ID 都用于核对历史；只有队列适用队首认领和前台即时发送限制。
        val resolvedTurnId = persistedTurnId ?: directTurnId ?: UUID.randomUUID().toString()
        val frame = OutboundFrame.Message(chatId, content, media?.references, cliApps.takeIf(List<*>::isNotEmpty), mcpPresets.takeIf(List<*>::isNotEmpty), quotedContext, workspaceScope, resolvedTurnId, webui = true)
        val encoded = json.encodeToString(OutboundFrame.serializer(), frame)
        val encodedBytes = encoded.toByteArray(Charsets.UTF_8).size
        val maxBytes = credentials.maxFrameBytes()
        val accepted = CompletableDeferred<Unit>()
        if (maxBytes != null && encodedBytes > maxBytes) {
            accepted.completeExceptionally(IllegalArgumentException("message_too_big"))
            mutableErrors.tryEmit(TransportError.MessageTooBig(chatId, resolvedTurnId))
            return MessageSendResult(resolvedTurnId, accepted)
        }
        val key = messageKey(chatId, resolvedTurnId)
        val pending = PendingTransportMessage(chatId, resolvedTurnId, accepted, startsNewRun)
        synchronized(this) {
            // 上传结束后的检查与 Socket 写入之间也可能重连。自动队首只能写入已经确认恢复状态的世代。
            check(expectedQueueConnection == null || (openConnectionGeneration() == expectedQueueConnection &&
                state.value.appForeground)) { "queue_recovery_pending" }
            // 上传引用不能进入重连队列。连接在上传后被替换时，报告尚未发送并保留草稿。
            check(media == null || (media.socket === socket && state.value.status == TransportStatus.OPEN)) {
                "attachment_connection_changed"
            }
            // DTO 校验后连接仍可能变化；队首和附件帧只允许即刻写出，不能落到重连队列。
            val queuedSend = persistedTurnId != null
            check(!queuedSend || (mutableState.value.status == TransportStatus.OPEN && mutableState.value.appForeground)) {
                "queue_not_connected"
            }
            requests.registerMessage(key, pending)
            if (media == null && !queuedSend) enqueue("message:$key", frame, encoded)
            else if (!sendIfOpen(frame, encoded)) {
                requests.removeMessage(key, pending)
                accepted.completeExceptionally(
                    IllegalStateException(if (queuedSend) "queue_not_connected" else "attachment_connection_changed"),
                )
            }
        }
        scope.launch {
            try {
                // 等待 acceptance 本身，成功后计时协程立即结束；不再让每条消息都保留一个完整时长的 delay Job。
                withTimeout(acceptanceTimeoutMs) { accepted.await() }
            } catch (_: TimeoutCancellationException) {
                synchronized(this@NanobotTransport) {
                    // 和 sendIfOpen 共用锁，保证移除待发帧与判断是否已交给 Socket 之间没有发送竞态。
                    if (requests.removeMessage(key, pending)) {
                        removeQueued("message:$key")
                        val failure = if (pending.sent) MessageDeliveryUnknownException()
                            else IllegalStateException("message_accept_timeout")
                        accepted.completeExceptionally(failure)
                    }
                }
            } catch (_: CancellationException) {
                // Transport scope 停止时由连接关闭路径统一拒绝 pending，避免重复改写错误原因。
            } catch (_: Throwable) {
                // 该协程只负责 acceptance 超时计时。服务端拒绝等业务异常由调用方持有的
                // accepted Deferred 负责传播；计时协程必须就地结束，不能把同一异常再次作为
                // 未捕获异常泄漏到 Transport scope 或后续测试/生命周期。
            }
        }
        return MessageSendResult(resolvedTurnId, accepted)
    }

    /**
     * 在已认证的 WebUI Socket 上发起一次变更。断线、超时或取消后不重发，避免重复执行删除等操作。
     * 关联登记和发送同属连接锁，认证重置或重连不能插入两者之间。
     */
    suspend fun requestWebUiMutation(
        action: String,
        payload: JsonObject,
        timeoutMs: Long = 20_000,
        stillCurrent: () -> Boolean = { true },
    ): JsonElement {
        val id = UUID.randomUUID().toString()
        val encoded = json.encodeToString(OutboundFrame.serializer(), OutboundFrame.WebUiRequest(id, action, payload))
        val pending = CompletableDeferred<JsonElement>()
        synchronized(this) {
            // 发帧前在当前 Socket 的锁内检查请求所属身份，重配后不能发送旧业务操作。
            if (!stillCurrent()) throw GatewayException.AuthenticationRequired("gateway_session_changed")
            val active = socket?.takeIf { sessionActive && state.value.status == TransportStatus.OPEN }
                ?: throw GatewayException.MutationNotConnected()
            val maxBytes = credentials.maxFrameBytes()
            require(maxBytes == null || encoded.toByteArray(Charsets.UTF_8).size <= maxBytes) { "message_too_big" }
            requests.registerWebUiMutation(id, pending)
            if (!active.send(encoded)) {
                requests.removeWebUiMutation(id, pending)
                throw GatewayException.MutationNotConnected()
            }
        }
        return try {
            withTimeout(timeoutMs) { pending.await() }
        } catch (error: TimeoutCancellationException) {
            // 已交给 Socket 的帧可能已在服务端生效；超时不能当作拒绝并重发。
            currentCoroutineContext().ensureActive()
            throw GatewayException.MutationDeliveryUnknown(error)
        } finally {
            requests.removeWebUiMutation(id, pending)
        }
    }

    suspend fun sendSystemCommand(chatId: String, command: String, timeoutMs: Long = 5_000): SystemCommandResult? {
        check(networkAvailable) { "network_unavailable" }
        val resolvedTurnId = SYSTEM_TURN_PREFIX + UUID.randomUUID()
        val pending = CompletableDeferred<SystemCommandResult?>()
        synchronized(this) {
            // 恢复前的模型切换必须在当前连接确认，断开后不能悄悄排队执行。
            check(state.value.status == TransportStatus.OPEN) { "connection_closed" }
            requests.registerSystemCommand(resolvedTurnId, pending)
            if (!sendIfOpen(OutboundFrame.Message(chatId, command.trim(), turnId = resolvedTurnId, webui = true))) {
                requests.removeSystemCommand(resolvedTurnId, pending)
                error("connection_closed")
            }
        }
        return awaitWithTimeout(pending, timeoutMs, "system command timeout") {
            requests.removeSystemCommand(resolvedTurnId, pending)
        }
    }

    /**
     * 请求服务端停止指定会话的当前回合。
     *
     * 这里必须保留为可等待的挂起边界：调用方需要在请求失败时恢复按钮状态并展示错误，不能再由
     * Transport 私自启动协程后吞掉异常。重复点击的幂等保护属于 Chat 状态机，Transport 只负责
     * 一次明确的协议请求。
     */
    suspend fun stopTurn(chatId: String, expectedConnection: Long, expectedTurnId: String? = null) {
        val turnId = SYSTEM_TURN_PREFIX + UUID.randomUUID()
        val pending = CompletableDeferred<SystemCommandResult?>()
        synchronized(this) {
            // /stop 指向服务端当下活动回合。只允许在点击时那条连接发送，禁止跨重连补发。
            check(state.value.canonicalRefreshGeneration == expectedConnection && state.value.status == TransportStatus.OPEN) {
                "stop_turn_not_connected"
            }
            // 命令在 Gateway 侧针对当下回合，写帧前再次核对 Transport 已观察到的 owner。
            val owner = activeChats[chatId]
            check(expectedTurnId == null ||
                ((chatId to expectedTurnId) !in finishedRuns && (owner == null || owner == expectedTurnId))
            ) { "stop_turn_changed" }
            requests.registerSystemCommand(turnId, pending)
            if (!sendIfOpen(OutboundFrame.Message(chatId, "/stop", turnId = turnId, webui = true))) {
                requests.removeSystemCommand(turnId, pending)
                error("stop_turn_not_connected")
            }
        }
        awaitWithTimeout(pending, 5_000, "stop_turn_delivery_unknown") {
            requests.removeSystemCommand(turnId, pending)
        }
    }

    /** 在点击 Stop 时采样当前连接身份，避免后台协程在新连接上执行旧命令。 */
    @Synchronized fun openConnectionGeneration(): Long? =
        state.value.canonicalRefreshGeneration.takeIf { state.value.status == TransportStatus.OPEN }

    suspend fun transcribeAudio(dataUrl: String, durationMs: Long? = null, timeoutMs: Long = 30_000): String {
        check(networkAvailable) { "network_unavailable" }
        val requestId = UUID.randomUUID().toString()
        val pending = CompletableDeferred<String>()
        val frame = OutboundFrame.TranscribeAudio(requestId, dataUrl, durationMs)
        val encoded = json.encodeToString(OutboundFrame.serializer(), frame)
        require(credentials.maxFrameBytes()?.let { encoded.toByteArray(Charsets.UTF_8).size <= it } ?: true) {
            "message_too_big"
        }
        synchronized(this) {
            requests.registerTranscription(requestId, pending)
            enqueue("transcription:$requestId", frame, encoded)
        }
        return awaitWithTimeout(pending, timeoutMs, "transcription_timeout") {
            if (requests.removeTranscription(requestId, pending)) removeQueued("transcription:$requestId")
        }
    }

    @Synchronized
    fun setWorkspaceScope(chatId: String, scope: WorkspaceScope) {
        // 权限变更只在当次连接中发送；发送失败时由用户重新选择，避免重连重放旧权限。
        if (mutableState.value.status != TransportStatus.OPEN) return
        sendIfOpen(OutboundFrame.SetWorkspaceScope(chatId, scope))
    }
    /**
     * 仅确认指定代次的 canonical refresh。
     *
     * 该比较与清除都在 Transport 锁内完成，避免 read-copy-write 覆盖并发到达的新 dirty 代次、
     * 连接状态或活动时间。返回 false 表示请求期间已经发生新的连接边界，调用方必须保留 dirty。
     */
    @Synchronized
    fun acknowledgeCanonicalRefresh(expectedGeneration: Long): Boolean {
        val current = mutableState.value
        if (!current.needsCanonicalRefresh || current.canonicalRefreshGeneration != expectedGeneration) return false
        mutableState.value = current.copy(needsCanonicalRefresh = false)
        return true
    }

    /**
     * 调用方必须位于 Transport 的同步边界内。每一次可能造成事件缺口的连接变化都创建新代次，
     * 不能只把布尔值重复写成 true；否则旧 HTTP 请求无法识别“dirty 期间再次 dirty”的竞态。
     */
    private fun markCanonicalRefreshNeededLocked(
        transform: (TransportState) -> TransportState,
    ) {
        val current = mutableState.value
        mutableState.value = transform(current).copy(
            needsCanonicalRefresh = true,
            canonicalRefreshGeneration = current.canonicalRefreshGeneration + 1L,
        )
    }

    @Synchronized private fun open(url: String, reconnecting: Boolean) {
        mutableState.value = mutableState.value.copy(
            status = if (reconnecting) TransportStatus.RECONNECTING else TransportStatus.CONNECTING,
            error = null,
        )
        val expectedGeneration = connectionGeneration
        val openingSocket = client.newWebSocket(Request.Builder().url(url).build(), Listener())
        socket = openingSocket
        handshakeWatchdog?.cancel()
        handshakeWatchdog = scope.launch {
            delay(HANDSHAKE_TIMEOUT_MS)
            synchronized(this@NanobotTransport) {
                if (socket !== openingSocket || connectionGeneration != expectedGeneration) return@synchronized
                socket = null
                uploadGrant.value = null
                openingSocket.cancel()
                rejectPendingOnDisconnect(messageTooBig = false)
                markCanonicalRefreshNeededLocked { current ->
                    current.copy(status = TransportStatus.RECONNECTING, error = "websocket_handshake_timeout")
                }
                if (sessionActive && networkAvailable && canStartConnectionLocked()) scheduleReconnect()
            }
        }
    }

    @Synchronized private fun enqueue(id: String, frame: OutboundFrame, encoded: String = json.encodeToString(OutboundFrame.serializer(), frame)) {
        removeQueued(id)
        if (!sendIfOpen(frame, encoded)) outbound.addLast(QueuedFrame(id, frame, encoded))
    }

    @Synchronized private fun removeQueued(id: String) { outbound.removeAll { it.id == id } }

    @Synchronized private fun flushQueue() {
        while (outbound.isNotEmpty()) {
            val next = outbound.first()
            // 发送成功后由 flush 唯一出队，避免连带删除下一帧。
            if (!sendIfOpen(next.frame, next.encoded)) return
            outbound.removeFirst()
        }
    }

    @Synchronized private fun sendIfOpen(
        frame: OutboundFrame,
        encoded: String = json.encodeToString(OutboundFrame.serializer(), frame),
    ): Boolean {
        val active = socket ?: return false
        val sent = active.send(encoded)
        if (sent && frame is OutboundFrame.Message && !frame.turnId.startsWith(SYSTEM_TURN_PREFIX)) requests.markMessageSent(messageKey(frame.chatId, frame.turnId))
        return sent
    }

    /**
     * 连接锁内顺序分发事件。缓冲耗尽代表流已出现缺口，必须换代重连与补历史，
     * 否则丢掉的 TurnEnd 可能让界面一直显示正在运行。
     */
    private fun publishEvent(event: InboundEvent) {
        if (!mutableEvents.tryEmit(event)) restartConnection("websocket_event_buffer_full")
    }

    private fun route(event: InboundEvent) {
        val now = System.currentTimeMillis()
        mutableState.value = mutableState.value.copy(lastActivityAt = now)

        val systemTurnId = event.turnIdOrNull()
            ?.takeIf { it.startsWith(SYSTEM_TURN_PREFIX) }
        if (systemTurnId != null) {
            when (event) {
                is InboundEvent.Error -> requests.takeSystemCommand(systemTurnId)
                    ?.completeExceptionally(
                        IllegalStateException(
                            listOfNotNull(event.detail, event.reason)
                                .joinToString(": ")
                                .ifBlank { "system_command_failed" },
                        ),
                    )
                // 正文与结束帧仍只交给命令调用方。结束帧单独到达时没有结构化成功结果。
                is InboundEvent.Message -> requests.takeSystemCommand(systemTurnId)?.complete(event.commandResult)
                is InboundEvent.TurnEnd -> requests.takeSystemCommand(systemTurnId)?.complete(null)
                else -> Unit
            }
            return
        }

        when (event) {
            is InboundEvent.TranscriptionResult -> requests.takeTranscription(event.requestId)?.complete(event.text)
            is InboundEvent.TranscriptionError -> {
                val error = IllegalStateException(event.detail ?: "transcription_failed")
                requests.rejectTranscriptions(error, event.requestId)
            }
            is InboundEvent.MessageAccepted -> {
                val owner = event.activeTurnId ?: event.turnId.takeIf { event.startsTurn == true && !event.waitingForModel }
                val active = observeRun(event.chatId, owner)
                acceptMessage(event.chatId, event.turnId)
                // 已结束回合的迟到 ACK 仍用于对账，只去掉会让 UI 重启回合的归属字段。
                publishEvent(if (owner != null && !active) event.copy(activeTurnId = null, startsTurn = false) else event)
            }
            is InboundEvent.UserMessage -> {
                val owner = event.activeTurnId ?: event.turnId.takeIf { event.startsTurn == true && !event.waitingForModel }
                if (owner == null || observeRun(event.chatId, owner)) publishEvent(event)
            }
            // `ready` 表示 WebSocket 握手完成，并携带服务端分配的默认会话；
            // 它不是 `new_chat`/`fork_chat` 的响应。只有 `attached` 才能完成
            // 当前等待中的新会话请求，避免握手期间误返回默认 chat id。
            is InboundEvent.Ready -> {
                uploadGrant.value = event.upload?.let { grant -> socket?.let { it to grant } }
                // 能力令牌只用于二进制 HTTP 上传，不进入应用层事件或日志。
                publishEvent(event.copy(upload = null))
                // 已认证连接订阅会话目录，哪怕当前还没有 attach 任何聊天。
                sendIfOpen(OutboundFrame.GetActiveDialogues)
            }
            is InboundEvent.Attached -> {
                event.requestId?.let { id ->
                    val pending = requests.takeNewChat(id) ?: return
                    removeQueued(chatRequestQueueId(id))
                    pending.complete(event.chatId)
                }
                event.liveTurnIds?.let { turns ->
                    turns.lastOrNull()?.let { activeChats[event.chatId] = it } ?: activeChats.remove(event.chatId)
                }
                publishEvent(event.copy(connectionGeneration = state.value.canonicalRefreshGeneration))
            }
            is InboundEvent.Error -> {
                event.requestId?.let { id ->
                    val pending = requests.takeNewChat(id) ?: return
                    removeQueued(chatRequestQueueId(id))
                    val failure = listOfNotNull(event.detail, event.reason).joinToString(": ")
                    pending.completeExceptionally(IllegalStateException(failure.ifBlank { "chat_request_rejected" }))
                    if (event.detail == "workspace_scope_rejected") {
                        mutableErrors.tryEmit(TransportError.WorkspaceScopeRejected(event.chatId, null, event.reason))
                    }
                    return
                }
                val chatId = event.chatId
                val turnId = event.turnId
                if (chatId != null && turnId != null) {
                    requests.takeMessage(messageKey(chatId, turnId))?.accepted?.completeExceptionally(IllegalStateException(event.detail ?: event.reason ?: "turn_rejected"))
                    if (event.detail == "workspace_scope_rejected") mutableErrors.tryEmit(TransportError.WorkspaceScopeRejected(chatId, turnId, event.reason))
                    else mutableErrors.tryEmit(TransportError.TurnRejected(chatId, turnId, event.detail, event.reason))
                } else if (
                    event.detail == "workspace_scope_rejected" &&
                    chatId == null &&
                    turnId == null
                ) {
                    // 无关联编号的工作区错误只用于全局反馈，不能终止正在等待的创建请求。
                    mutableErrors.tryEmit(
                        TransportError.WorkspaceScopeRejected(
                            chatId = null,
                            turnId = null,
                            reason = event.reason,
                        ),
                    )
                }
                publishEvent(event)
            }
            is InboundEvent.Message -> {
                event.turnId?.let { acceptMessage(event.chatId, it) }
                publishEvent(event)
            }
            is InboundEvent.TurnEnd -> {
                finishRun(event.chatId, event.turnId)
                event.turnId?.let { acceptMessage(event.chatId, it) }
                publishEvent(event)
            }
            is InboundEvent.Delta -> { event.turnId?.let { acceptMessage(event.chatId, it) }; publishEvent(event) }
            is InboundEvent.ReasoningDelta -> { event.turnId?.let { acceptMessage(event.chatId, it) }; publishEvent(event) }
            is InboundEvent.StreamEnd -> { event.turnId?.let { acceptMessage(event.chatId, it) }; publishEvent(event) }
            is InboundEvent.GoalStatus -> {
                if (event.status == "running") {
                    if (!observeRun(event.chatId, event.turnId)) return
                    // 新协议带有 turn_id 时必须精确匹配；旧服务端未提供 turn_id 时，
                    // 只有该会话恰好存在一个待确认的新回合，才允许安全回退。
                    val turnId = event.turnId
                    if (turnId != null) {
                        acceptMessage(event.chatId, turnId)
                    } else {
                        acceptUnambiguousForChat(event.chatId, startsNewRun = true)
                    }
                }
                if (event.status == "idle") finishRun(event.chatId, event.turnId)
                publishEvent(event)
            }
            else -> publishEvent(event)
        }
    }

    /** Gateway 提供明确归属时覆盖旧观测，已结束回合的迟到状态不改变挂接目标。 */
    private fun observeRun(chatId: String, turnId: String?): Boolean {
        if (turnId != null && (chatId to turnId) in finishedRuns) return false
        if (turnId != null || chatId !in activeChats) activeChats[chatId] = turnId
        return true
    }

    private fun finishRun(chatId: String, turnId: String?) {
        val owner = activeChats[chatId]
        (turnId ?: owner)?.let {
            finishedRuns += chatId to it
            if (finishedRuns.size > 256) finishedRuns.remove(finishedRuns.first())
        }
        if (turnId == null || turnId == owner) activeChats.remove(chatId)
    }

    private fun acceptMessage(chatId: String, turnId: String) {
        val key = messageKey(chatId, turnId)
        requests.takeMessage(key)?.accepted?.complete(Unit) ?: return
        removeQueued("message:$key")
    }
    private fun acceptUnambiguousForChat(chatId: String, startsNewRun: Boolean? = null) {
        // 没有 turn_id 且同时存在多个候选时，宁可等待带 turn_id 的事件，
        // 也不能把服务端状态错误归属给另一条消息。
        requests.takeUnambiguousMessage(chatId, startsNewRun)?.let { (key, pending) ->
            pending.accepted.complete(Unit)
            removeQueued("message:$key")
        }
    }

    @Synchronized private fun restartConnection(reason: String, immediate: Boolean = false) {
        connectionGeneration += 1L
        credentialJob?.cancel()
        credentialJob = null
        // 显式重连可能发生在退避或凭据领取阶段。必须同时取消并清空旧任务，否则
        // scheduleReconnect() 会被旧引用挡住，用户点击 Reconnect 后看似无任何动作。
        reconnectJob?.cancel()
        reconnectJob = null
        val active = socket
        socket = null
        uploadGrant.value = null
        rejectPendingOnDisconnect(messageTooBig = false)
        handshakeWatchdog?.cancel()
        handshakeWatchdog = null
        active?.cancel()
        markCanonicalRefreshNeededLocked { current ->
            current.copy(status = TransportStatus.RECONNECTING, error = reason)
        }
        if (immediate) {
            reconnectAttempt = 0
            connectIfEligible()
        } else {
            scheduleReconnect()
        }
    }

    @Synchronized private fun scheduleReconnect() {
        if (reconnectJob != null || !sessionActive || !canStartConnectionLocked() || !networkAvailable) return
        val delayMs = min(30_000L, 1_000L shl min(reconnectAttempt, 5))
        reconnectAttempt += 1
        val expectedGeneration = connectionGeneration
        reconnectJob = scope.launch {
            val runningJob = coroutineContext.job
            var retryAfterFailure = false
            try {
                delay(delayMs)
                val url = try {
                    // 重连必须重新获取认证后的 WebSocket 地址，不能在刷新失败时
                    // 静默回退到可能已经过期的旧地址。
                    credentials.freshWebSocketUrl()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    synchronized(this@NanobotTransport) {
                        // 凭据请求可能在取消后才报错。旧任务不得覆盖新 Socket 的 OPEN 状态。
                        if (reconnectJob === runningJob && connectionGeneration == expectedGeneration) {
                            retryAfterFailure = true
                            mutableState.value = mutableState.value.copy(
                                status = TransportStatus.RECONNECTING,
                                error = error.message ?: "reauthentication_failed",
                            )
                        }
                    }
                    null
                }
                synchronized(this@NanobotTransport) {
                    // close、切后台、网络断开或显式 reconnect 都会推进代数。凭据请求即使
                    // 无法及时响应协程取消，迟到的一次性 URL 也只能被丢弃，不能打开旧连接。
                    if (reconnectJob !== runningJob || connectionGeneration != expectedGeneration) return@synchronized
                    if (url != null && socket == null && sessionActive && canStartConnectionLocked() && networkAvailable) {
                        open(url, reconnecting = true)
                    } else if (url == null && sessionActive && canStartConnectionLocked() && networkAvailable) {
                        retryAfterFailure = true
                    }
                }
            } finally {
                // 先释放当前 Job 引用，再安排下一次退避重试；否则在 finally 内调用
                // scheduleReconnect() 会被自身的非空引用拦截，认证失败后就不再恢复。
                synchronized(this@NanobotTransport) {
                    // resume 可以取消并替换同一代的任务，所以这里同时比较 Job 身份。
                    if (reconnectJob !== runningJob) return@synchronized
                    reconnectJob = null
                    if (
                        (retryAfterFailure || mutableState.value.status == TransportStatus.RECONNECTING) &&
                        connectionGeneration == expectedGeneration &&
                        sessionActive &&
                        canStartConnectionLocked() &&
                        networkAvailable &&
                        socket == null
                    ) {
                        scheduleReconnect()
                    }
                }
            }
        }
    }

    private fun rejectPendingOnDisconnect(messageTooBig: Boolean) {
        // 关联表先领取并拒绝所有 pending，再用其快照清理对应的非幂等队列帧。
        // 这样断线与服务端响应竞态时，只有真正仍在 pending 的请求会被标记失败。
        val rejected = requests.rejectAll(messageTooBig)
        outbound.removeAll { queued -> queued.id in rejected.queueIds }
        rejected.deliveryUnknown.forEach { pending ->
            mutableErrors.tryEmit(TransportError.DeliveryUnknown(pending.chatId, pending.turnId))
        }
        if (messageTooBig) mutableErrors.tryEmit(TransportError.MessageTooBig())
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(this@NanobotTransport) {
                if (socket !== webSocket) return
                handshakeWatchdog?.cancel()
                handshakeWatchdog = null
                reconnectAttempt = 0
                val now = System.currentTimeMillis()
                mutableState.value = mutableState.value.copy(status = TransportStatus.OPEN, lastOpenedAt = now, lastActivityAt = now, error = null)
                // 尚在队列里的文本也需要先挂接目标会话，确保随后收到该回合的实时事件。
                val pendingChats = outbound.mapNotNull { (it.frame as? OutboundFrame.Message)?.chatId }
                (listOfNotNull(selectedChatId) + activeChats.keys + pendingChats)
                    .distinct().forEach { sendIfOpen(OutboundFrame.Attach(it)) }
                flushQueue()
            }
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            val event = runCatching { json.decodeFromString(InboundEvent.serializer(), text) }.getOrNull() ?: return
            synchronized(this@NanobotTransport) {
                // 解析期间可能已经换连接；所有事件及点对点响应必须经过同一个连接身份门槛。
                if (socket !== webSocket) return
                if (event is InboundEvent.WebUiResponse) {
                    val pending = requests.takeWebUiMutation(event.requestId) ?: return
                    if (event.ok) {
                        pending.complete(event.result ?: JsonNull)
                    } else {
                        val failure = event.error
                        pending.completeExceptionally(GatewayException.Http(
                            failure?.status ?: 500,
                            failure?.message ?: "webui_mutation_rejected",
                        ))
                    }
                } else {
                    route(event)
                }
            }
        }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, reason) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = handleClosed(webSocket, code, null)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = handleClosed(webSocket, response?.code ?: 0, t)
    }

    @Synchronized private fun handleClosed(closedSocket: WebSocket, code: Int, cause: Throwable?) {
        if (socket !== closedSocket) return
        socket = null
        uploadGrant.value = null
        handshakeWatchdog?.cancel()
        handshakeWatchdog = null
        val tooBig = code == 1009
        rejectPendingOnDisconnect(tooBig)
        val canReconnect = sessionActive && canStartConnectionLocked() && networkAvailable
        markCanonicalRefreshNeededLocked { current ->
            current.copy(
                status = if (canReconnect) TransportStatus.RECONNECTING else TransportStatus.CLOSED,
                error = if (tooBig) "message_too_big" else cause?.message,
            )
        }
        if (canReconnect) scheduleReconnect()
    }

    private data class QueuedFrame(val id: String, val frame: OutboundFrame, val encoded: String)
    private fun messageKey(chatId: String, turnId: String) = "$chatId::$turnId"
}

private const val SYSTEM_TURN_PREFIX = "webui-system:"
private const val HANDSHAKE_TIMEOUT_MS = 20_000L

private fun InboundEvent.turnIdOrNull(): String? = when (this) {
    is InboundEvent.MessageAccepted -> turnId
    is InboundEvent.UserMessage -> turnId
    is InboundEvent.Message -> turnId
    is InboundEvent.FileEdit -> turnId
    is InboundEvent.Delta -> turnId
    is InboundEvent.ReasoningDelta -> turnId
    is InboundEvent.ReasoningEnd -> turnId
    is InboundEvent.StreamEnd -> turnId
    is InboundEvent.TurnEnd -> turnId
    is InboundEvent.GoalStatus -> turnId
    is InboundEvent.Error -> turnId
    else -> null
}

/**
 * 在调用方协程内等待请求，不再为每次调用创建脱离父 Job 的 CoroutineScope。
 * finally 对成功、协议失败、超时和调用方取消执行同一清理；cleanup 必须使用 compare-remove，
 * 因而迟到响应和并发断线不会删除后来登记的请求。
 */
private suspend fun <T> awaitWithTimeout(
    deferred: CompletableDeferred<T>,
    timeoutMs: Long,
    message: String,
    cleanup: () -> Unit,
): T = try {
    withTimeout(timeoutMs) { deferred.await() }
} catch (_: TimeoutCancellationException) {
    throw IllegalStateException(message)
} finally {
    cleanup()
}


