package com.nanobot.android.core.transport

import com.nanobot.android.core.model.SystemCommandResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonElement
import java.util.concurrent.ConcurrentHashMap

/**
 * WebSocket 请求关联表。
 *
 * Transport 负责协议帧和连接生命周期，本类只负责 pending 请求的登记、精确领取和断线清理。
 * 所有完成操作都先从表中移除再完成 Deferred，因此超时、取消、服务端响应和断线同时到达时，
 * 最多只有一个路径能够取得请求并产生结果；迟到响应只会得到 null，不会复活已经结束的请求。
 */
internal class TransportRequestRegistry {
    private val newChatLock = Any()
    private var pendingNewChat: Pair<String, CompletableDeferred<String>>? = null
    private val messages = ConcurrentHashMap<String, PendingTransportMessage>()
    private val transcriptions = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val webUiMutations = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
    // 停止命令允许空结果；模型切换由调用方核对结构化回执。
    private val systemCommands = ConcurrentHashMap<String, CompletableDeferred<SystemCommandResult?>>()

    fun registerNewChat(requestId: String, request: CompletableDeferred<String>) {
        synchronized(newChatLock) {
            check(pendingNewChat == null) { "new_chat_pending" }
            pendingNewChat = requestId to request
        }
    }

    /** 只领取同编号的创建请求。旧回执、普通 attach 和超时清理不能完成后发请求。 */
    fun takeNewChat(requestId: String): CompletableDeferred<String>? = synchronized(newChatLock) {
        val pending = pendingNewChat ?: return@synchronized null
        if (pending.first != requestId) return@synchronized null
        pendingNewChat = null
        pending.second
    }

    fun registerMessage(key: String, pending: PendingTransportMessage) {
        check(messages.putIfAbsent(key, pending) == null) { "message_pending" }
    }

    fun markMessageSent(key: String) {
        messages[key]?.sent = true
    }

    fun takeMessage(key: String): PendingTransportMessage? = messages.remove(key)

    fun removeMessage(key: String, expected: PendingTransportMessage): Boolean =
        messages.remove(key, expected)

    fun takeUnambiguousMessage(
        chatId: String,
        startsNewRun: Boolean?,
    ): Pair<String, PendingTransportMessage>? {
        val candidates = messages.entries.filter { entry ->
            entry.value.chatId == chatId &&
                (startsNewRun == null || entry.value.startsNewRun == startsNewRun)
        }
        if (candidates.size != 1) return null
        val candidate = candidates.single()
        return if (messages.remove(candidate.key, candidate.value)) {
            candidate.key to candidate.value
        } else {
            null
        }
    }

    fun registerTranscription(requestId: String, pending: CompletableDeferred<String>) {
        check(transcriptions.putIfAbsent(requestId, pending) == null) { "transcription_pending" }
    }

    fun takeTranscription(requestId: String): CompletableDeferred<String>? = transcriptions.remove(requestId)

    fun removeTranscription(requestId: String, expected: CompletableDeferred<String>): Boolean =
        transcriptions.remove(requestId, expected)

    fun rejectTranscriptions(error: Throwable, requestId: String?) {
        if (requestId != null) {
            takeTranscription(requestId)?.completeExceptionally(error)
            return
        }
        // 旧协议不携带 request_id。逐项 compare-remove，避免清理时误伤刚刚登记的新请求。
        transcriptions.entries.forEach { entry ->
            if (transcriptions.remove(entry.key, entry.value)) {
                entry.value.completeExceptionally(error)
            }
        }
    }

    fun registerSystemCommand(turnId: String, pending: CompletableDeferred<SystemCommandResult?>) {
        check(systemCommands.putIfAbsent(turnId, pending) == null) { "system_command_pending" }
    }

    fun takeSystemCommand(turnId: String): CompletableDeferred<SystemCommandResult?>? = systemCommands.remove(turnId)

    fun removeSystemCommand(turnId: String, expected: CompletableDeferred<SystemCommandResult?>): Boolean =
        systemCommands.remove(turnId, expected)

    /** 已发送的变更只在本连接内等待，请求永远不进入重连队列。 */
    fun registerWebUiMutation(id: String, pending: CompletableDeferred<JsonElement>) {
        check(webUiMutations.putIfAbsent(id, pending) == null) { "webui_mutation_pending" }
    }

    fun takeWebUiMutation(id: String): CompletableDeferred<JsonElement>? = webUiMutations.remove(id)

    fun removeWebUiMutation(id: String, expected: CompletableDeferred<JsonElement>): Boolean =
        webUiMutations.remove(id, expected)

    /**
     * 断线快照先原子式领取当前请求，再由 Deferred 的幂等完成语义处理同时发生的响应。
     * 返回已经实际发出的消息，调用方据此上报 delivery unknown；未发出的消息只报告连接关闭。
     */
    fun rejectAll(messageTooBig: Boolean): PendingDisconnectResult {
        val queueIds = linkedSetOf<String>()
        val deliveryUnknown = mutableListOf<PendingTransportMessage>()

        val newChat = synchronized(newChatLock) {
            pendingNewChat.also { pendingNewChat = null }
        }
        if (newChat != null) {
            queueIds += chatRequestQueueId(newChat.first)
            newChat.second.completeExceptionally(
                IllegalStateException(if (messageTooBig) "message_too_big" else "connection_closed"),
            )
        }

        messages.entries.forEach { entry ->
            if (!messages.remove(entry.key, entry.value)) return@forEach
            queueIds += "message:${entry.key}"
            // 已交给 Socket 的帧在断线后需要对账；明确未发送的帧才可当作普通失败。
            val failure = when {
                // 1009 是整条连接的错误，不能确认是哪一个已写出的回合触发的。
                entry.value.sent -> MessageDeliveryUnknownException()
                messageTooBig -> IllegalStateException("message_too_big")
                else -> IllegalStateException("connection_closed")
            }
            entry.value.accepted.completeExceptionally(failure)
            if (failure is MessageDeliveryUnknownException) deliveryUnknown += entry.value
        }
        systemCommands.entries.forEach { entry ->
            if (!systemCommands.remove(entry.key, entry.value)) return@forEach
            queueIds += "system:${entry.key}"
            entry.value.completeExceptionally(IllegalStateException("connection_closed"))
        }
        transcriptions.entries.forEach { entry ->
            if (!transcriptions.remove(entry.key, entry.value)) return@forEach
            queueIds += "transcription:${entry.key}"
            entry.value.completeExceptionally(IllegalStateException("connection_closed"))
        }
        webUiMutations.entries.forEach { entry ->
            if (webUiMutations.remove(entry.key, entry.value)) {
                entry.value.completeExceptionally(com.nanobot.android.core.network.GatewayException.MutationDeliveryUnknown())
            }
        }
        return PendingDisconnectResult(queueIds, deliveryUnknown)
    }

}

/** 排队和回执使用同一请求编号，取消时只移除本次尚未发送的帧。 */
internal fun chatRequestQueueId(requestId: String): String = "new-chat:$requestId"

internal data class PendingTransportMessage(
    val chatId: String,
    val turnId: String,
    val accepted: CompletableDeferred<Unit>,
    val startsNewRun: Boolean,
    @Volatile var sent: Boolean = false,
)

internal data class PendingDisconnectResult(
    val queueIds: Set<String>,
    val deliveryUnknown: List<PendingTransportMessage>,
)

/** Socket 已接管帧，客户端尚未看到 Gateway 确认，需用原回合 ID 核对。 */
class MessageDeliveryUnknownException : IllegalStateException("socket_delivery_unknown")
