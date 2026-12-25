package com.nanobot.android.feature.chat.timeline

import com.nanobot.android.core.model.OutboundMedia
import com.nanobot.android.core.model.AttachmentDescriptor
import com.nanobot.android.core.model.UiImage
import com.nanobot.android.core.model.UiMessage
import com.nanobot.android.core.model.WebUiThreadPayload
import com.nanobot.android.feature.chat.ChatSendOptions

/** 持有当前会话的时间线数据。Repository 用同一写锁串行提交 HTTP、Socket 和本地发送结果。 */
internal class ChatTimelineState {
    private val canonical = mutableListOf<UiMessage>()
    private val canonicalCompletedTurnIds = mutableSetOf<String>()
    val optimistic = linkedMapOf<String, LocalOutgoingMessage>()
    val streamFold = ChatStreamFold()

    /** 最新历史或会话切换后递增，阻止迟到的旧分页插入新的历史窗口。 */
    var canonicalLineageGeneration = 0L
        private set

    val hasHistory: Boolean get() = canonical.isNotEmpty()

    fun confirmsDelivery(turnId: String): Boolean =
        turnId in canonicalCompletedTurnIds || canonical.any { it.role == "user" && it.turnId == turnId }

    /** 回合结束通知早于历史刷新，保留所有附件气泡直到规范历史接管，避免文件在刷新间隙消失。 */
    fun finishLocalTurn(turnId: String) {
        val outgoing = optimistic[turnId] ?: return
        if (outgoing.message.media.isNullOrEmpty()) optimistic.remove(turnId)
    }

    /** 按服务端返回的位置替换所有附件的访问地址，图片额外保留本地预览回退。 */
    fun applyAcceptedMediaDescriptors(turnId: String, mediaUrls: List<AttachmentDescriptor>?): Boolean {
        val outgoing = optimistic[turnId] ?: return false
        val local = outgoing.message.media ?: return false
        // Gateway 为每个发送项保留位置，签名失败的项也占位。数量不符时无法确定对应关系，继续用本地图。
        if (mediaUrls == null || mediaUrls.size != local.size) return false
        val updated = local.mapIndexed { index, attachment ->
            val returned = mediaUrls[index]
            val url = returned.url?.takeIf { it.startsWith("/api/media/") }
            if (url != null) {
                attachment.copy(
                    kind = returned.kind.ifBlank { attachment.kind },
                    url = url,
                    name = returned.name?.takeIf(String::isNotBlank) ?: attachment.name,
                    mime = returned.mime ?: attachment.mime,
                    size = returned.size ?: attachment.size,
                    document = returned.document ?: attachment.document,
                    // 文件没有图片预览，避免把大段 Base64 留在普通文件状态里。
                    localPreviewUrl = attachment.localPreviewUrl
                        ?: attachment.url?.takeIf { attachment.kind == "image" },
                )
            } else {
                attachment
            }
        }
        if (updated == local) return false
        optimistic[turnId] = outgoing.copy(message = outgoing.message.copy(media = updated))
        return true
    }

    /** 兼容旧调用方和旧单测的图片专用名称。 */
    fun applyAcceptedImageUrls(turnId: String, mediaUrls: List<UiImage>?): Boolean =
        applyAcceptedMediaDescriptors(
            turnId,
            mediaUrls?.map { AttachmentDescriptor(kind = "image", url = it.url, name = it.name) },
        )

    fun replaceHistory(messages: List<UiMessage>, completedTurns: Collection<String>) {
        canonicalLineageGeneration += 1L
        canonical.clear()
        canonical.addAll(messages)
        canonicalCompletedTurnIds.clear()
        canonicalCompletedTurnIds.addAll(completedTurns)
    }

    fun prependHistory(page: WebUiThreadPayload) {
        val merged = prependOlderMessages(canonical, page.messages)
        canonical.clear()
        canonical.addAll(merged)
        val completed = page.completedTurnIds.orEmpty().toSet()
        canonicalCompletedTurnIds.addAll(completed)
        streamFold.markCompletedTurns(completed)
    }

    fun mergeLatestHistory(payload: WebUiThreadPayload) {
        // 最新快照推进分页代次。HTTP 活动快照可能落后于 Socket，只移除已经完成的流式消息。
        canonicalLineageGeneration += 1L
        val merged = mergeLatestMessages(canonical, payload.messages)
        canonical.clear()
        canonical.addAll(merged)
        val completed = payload.completedTurnIds.orEmpty().toSet()
        canonicalCompletedTurnIds.addAll(completed)
        (payload.messages.mapNotNull(UiMessage::turnId).toSet() + completed).forEach(optimistic::remove)
        streamFold.markCompletedTurns(completed)
    }

    fun reset() {
        replaceHistory(emptyList(), emptyList())
        optimistic.clear()
        streamFold.reset()
    }

    fun project(): ChatTimelineProjection = projectChatTimeline(
        ChatTimelineInput(
            canonical = canonical.toList(),
            optimistic = optimistic.values.map(LocalOutgoingMessage::message),
            failedMessageIds = optimistic.values
                .filter { outgoing -> outgoing.deliveryState == LocalDeliveryState.FAILED }
                .mapTo(mutableSetOf()) { outgoing -> outgoing.message.id },
            transient = streamFold.snapshot(),
            canonicalCompletedTurnIds = canonicalCompletedTurnIds.toSet(),
        ),
    )
}

/**
 * 失败消息必须保留重新发送所需的原始载荷，不能只依赖 [UiMessage.content]：后者已经拼入引用文本，
 * 并且不包含 capability、workspace 和原始附件信息。
 */
internal data class LocalOutgoingMessage(
    val sessionKey: String?,
    val chatId: String,
    val message: UiMessage,
    val rawText: String,
    val media: List<OutboundMedia>,
    val quotedContext: String?,
    val options: ChatSendOptions,
    val deliveryState: LocalDeliveryState = LocalDeliveryState.SENDING,
)

internal enum class LocalDeliveryState {
    SENDING,
    FAILED,
}
