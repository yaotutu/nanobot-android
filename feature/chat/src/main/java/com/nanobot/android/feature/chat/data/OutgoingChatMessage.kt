package com.nanobot.android.feature.chat.data

import com.nanobot.android.core.model.OutboundMedia
import com.nanobot.android.core.model.UiMediaAttachment
import com.nanobot.android.core.model.UiMessage
import com.nanobot.android.core.model.WebUiIngressLimits
import com.nanobot.android.feature.chat.ChatSendOptions
import com.nanobot.android.feature.chat.ChatUiState
import com.nanobot.android.feature.chat.composer.CapabilityMentionPayloads
import com.nanobot.android.feature.chat.composer.activeCapabilityMentionPayloads
import com.nanobot.android.feature.chat.composer.formatQuotedUserMessage
import com.nanobot.android.feature.chat.composer.normalizeQuotedContext
import com.nanobot.android.feature.chat.media.inferTimelineMediaKind
import com.nanobot.android.feature.chat.timeline.LocalOutgoingMessage

/** 同一次发送共享正文与附件快照，本地回显保留原始草稿载荷供失败重试。 */
internal class OutgoingChatMessage(
    private val rawText: String,
    private val media: List<OutboundMedia>,
    quote: String?,
    private val options: ChatSendOptions,
) {
    val quotedContext = normalizeQuotedContext(quote).takeIf(String::isNotEmpty)
    val content = formatQuotedUserMessage(rawText, quotedContext.orEmpty())
    val isEmpty: Boolean get() = content.isEmpty() && media.isEmpty()

    fun validate(limits: WebUiIngressLimits?) {
        limits?.message?.maxTextBytes?.let {
            require(content.toByteArray(Charsets.UTF_8).size <= it) { "message_text_too_large" }
        }
        limits?.attachments?.let {
            require(media.size <= it.maxCount) { "attachment_count_exceeded" }
        }
    }

    fun capabilities(current: ChatUiState): CapabilityMentionPayloads =
        if (options.capabilityPayloadsResolved) CapabilityMentionPayloads(options.cliApps, options.mcpPresets)
        else activeCapabilityMentionPayloads(rawText, current.cliApps, current.mcpPresets)

    fun local(sessionKey: String?, chatId: String, turnId: String): LocalOutgoingMessage =
        LocalOutgoingMessage(
            sessionKey = sessionKey,
            chatId = chatId,
            message = UiMessage(
                id = "local:$turnId",
                role = "user",
                content = content,
                createdAt = System.currentTimeMillis(),
                turnId = turnId,
                turnPhase = "user",
                media = media.map { attachment ->
                    UiMediaAttachment(
                        kind = inferTimelineMediaKind(attachment.dataUrl, attachment.name),
                        url = attachment.dataUrl,
                        name = attachment.name,
                        mime = attachment.mime,
                        size = attachment.size,
                    )
                }.ifEmpty { null },
            ),
            rawText = rawText,
            media = media,
            quotedContext = quotedContext,
            options = options,
        )
}
