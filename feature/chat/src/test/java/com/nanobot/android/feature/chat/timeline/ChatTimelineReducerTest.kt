package com.nanobot.android.feature.chat.timeline

import com.nanobot.android.feature.chat.ChatUiState
import com.nanobot.android.feature.chat.ChatSendOptions
import com.nanobot.android.feature.chat.data.OutgoingChatMessage
import com.nanobot.android.core.model.OutboundMedia
import com.nanobot.android.core.model.AttachmentDescriptor
import com.nanobot.android.core.model.UiImage
import com.nanobot.android.core.model.UiMessage
import com.nanobot.android.core.model.WebUiThreadPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTimelineReducerTest {
    @Test
    fun `non image attachment survives turn end until canonical history arrives`() {
        val timeline = ChatTimelineState()
        val turn = "turn-file"
        val outgoing = OutgoingChatMessage(
            "send file",
            listOf(OutboundMedia("data:application/octet-stream;base64,YQ==", "payload.bin")),
            null,
            ChatSendOptions(),
        ).local("websocket:chat", "chat", turn)
        timeline.optimistic[turn] = outgoing

        assertTrue(
            timeline.applyAcceptedMediaDescriptors(
                turn,
                listOf(
                    AttachmentDescriptor(
                        kind = "file",
                        url = "/api/media/example/payload.bin",
                        name = "payload.bin",
                        mime = "application/octet-stream",
                        size = 1L,
                    ),
                ),
            ),
        )
        timeline.finishLocalTurn(turn)

        val message = timeline.project().messages.single()
        assertEquals("/api/media/example/payload.bin", message.media?.single()?.url)
        assertEquals("application/octet-stream", message.media?.single()?.mime)
    }

    @Test
    fun `image source reconciles without changing send payload or recreating canonical row`() {
        val timeline = ChatTimelineState()
        val turn = "turn-user"
        val media = listOf(
            OutboundMedia("data:image/png;base64,YQ==", "one.png"),
            OutboundMedia("data:image/png;base64,Yg==", "two.png"),
        )
        val outgoing = OutgoingChatMessage("two images", media, null, ChatSendOptions())
            .local("websocket:chat", "chat", turn)
        timeline.optimistic[turn] = outgoing
        val signed = AttachmentDescriptor("image", "/api/media/example/two.png", "two.png")

        // 回执先于本地首帧也能回退原图。不同回合或缺少占位的回执无法确定附件配对。
        assertFalse(timeline.applyAcceptedMediaDescriptors("other-turn", listOf(AttachmentDescriptor("image", "", "one.png"), signed)))
        assertFalse(timeline.applyAcceptedMediaDescriptors(turn, listOf(signed)))
        assertEquals(outgoing.message, timeline.project().messages.single())
        val ack = listOf(AttachmentDescriptor("image", "", "one.png"), signed)
        assertTrue(timeline.applyAcceptedMediaDescriptors(turn, ack))
        assertFalse(timeline.applyAcceptedMediaDescriptors(turn, ack))
        assertEquals(media, timeline.optimistic.getValue(turn).media)

        // 回合结束可以先于历史提交，图像气泡仍留在对应回合，直到规范行替换它。
        timeline.finishLocalTurn(turn)
        val reconciled = timeline.project().messages.single()
        assertEquals(outgoing.message.id, reconciled.id)
        val images = requireNotNull(reconciled.media)
        assertEquals(media[0].dataUrl, images[0].url)
        assertEquals(signed.url, images[1].url)
        assertEquals(media[1].dataUrl, images[1].localPreviewUrl)
        val persisted = reconciled.copy(
            id = "canonical-user",
            media = null,
            images = listOf(UiImage(signed.url, signed.name)),
        )
        timeline.mergeLatestHistory(WebUiThreadPayload(schemaVersion = 1, messages = listOf(persisted)))
        assertFalse(timeline.applyAcceptedMediaDescriptors(turn, ack))
        assertEquals(listOf(persisted), timeline.project().messages)
    }

    @Test
    fun `projection removes optimistic and transient duplicates owned by canonical timeline`() {
        val canonicalUser = message("canonical-user", "user", 10, turnId = "turn-user")
        val canonicalAssistant = message("canonical-assistant", "assistant", 30, turnId = "turn-answer")
        val localDuplicate = message("local-user", "user", 5, turnId = "turn-user")
        val localPending = message("local-pending", "user", 20, turnId = "turn-pending")
        val transientDuplicate = message("stream-answer", "assistant", 25, turnId = "turn-answer")
        val transientPending = message("stream-pending", "assistant", 40, turnId = "turn-stream")

        val result = projectChatTimeline(
            ChatTimelineInput(
                canonical = listOf(canonicalUser, canonicalAssistant),
                optimistic = listOf(localDuplicate, localPending),
                failedMessageIds = setOf("local-pending"),
                transient = listOf(transientDuplicate, transientPending),
                canonicalCompletedTurnIds = setOf("turn-answer"),
            ),
        )

        assertEquals(
            listOf("canonical-user", "local-pending", "canonical-assistant", "stream-pending"),
            result.messages.map(UiMessage::id),
        )
        assertEquals(setOf("local-pending"), result.failedMessageIds)
    }

    @Test
    fun `active transient replaces a stale canonical assistant until completion`() {
        val canonicalUser = message("canonical-user", "user", 10, turnId = "turn-user")
        val staleCanonical = message("canonical-partial", "assistant", 20, turnId = "turn-answer")
            .copy(content = "Partial")
        val newerTransient = message("stream-answer", "assistant", 30, turnId = "turn-answer")
            .copy(content = "Partial plus newer delta", isStreaming = true)

        val active = projectChatTimeline(
            ChatTimelineInput(
                canonical = listOf(canonicalUser, staleCanonical),
                optimistic = emptyList(),
                failedMessageIds = emptySet(),
                transient = listOf(newerTransient),
            ),
        )

        // active turn 以本机已接收的 WebSocket 投影为准，避免锁屏恢复时被较旧 HTTP partial 回退。
        assertEquals(listOf("canonical-user", "stream-answer"), active.messages.map(UiMessage::id))
        assertEquals("Partial plus newer delta", active.messages.last().content)

        val completed = projectChatTimeline(
            ChatTimelineInput(
                canonical = listOf(canonicalUser, staleCanonical.copy(content = "Final canonical")),
                optimistic = emptyList(),
                failedMessageIds = emptySet(),
                transient = listOf(newerTransient),
                canonicalCompletedTurnIds = setOf("turn-answer"),
            ),
        )

        // 服务端明确 completed 后再由 canonical 永久接管，迟到 transient 不得重新出现。
        assertEquals(listOf("canonical-user", "canonical-partial"), completed.messages.map(UiMessage::id))
        assertEquals("Final canonical", completed.messages.last().content)
    }

    @Test
    fun `reducer updates timeline metadata without overwriting unrelated state`() {
        val current = ChatUiState(
            sessionKey = "session-1",
            chatId = "chat-1",
            error = "keep-error",
            slashCommands = emptyList(),
        )
        val projected = ChatTimelineProjection(
            messages = listOf(message("m1", "user", 1, turnId = null)),
            failedMessageIds = emptySet(),
        )

        val result = reduceChatTimeline(
            current = current,
            projection = projected,
            metadata = ChatTimelineMetadata(
                loading = false,
                loadingOlder = true,
                hasMoreBefore = false,
                beforeCursor = null,
                activeTurnId = null,
                userMessageOffset = 4,
            ),
            limits = null,
        )

        assertEquals("session-1", result.sessionKey)
        assertEquals("chat-1", result.chatId)
        assertEquals("keep-error", result.error)
        assertEquals(listOf("m1"), result.messages.map(UiMessage::id))
        assertEquals(4, result.userMessageOffset)
        assertNull(result.beforeCursor)
    }

    private fun message(
        id: String,
        role: String,
        createdAt: Long,
        turnId: String?,
    ): UiMessage = UiMessage(
        id = id,
        role = role,
        content = id,
        createdAt = createdAt,
        turnId = turnId,
    )
}
