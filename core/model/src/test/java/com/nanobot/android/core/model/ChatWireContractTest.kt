package com.nanobot.android.core.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWireContractTest {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
        classDiscriminator = "event"
    }

    @Test
    fun `message acceptance keeps positions of signed and unavailable media`() {
        val accepted = json.decodeFromString<InboundEvent>(
            """{"event":"message_accepted","chat_id":"chat-1","turn_id":"turn-1","media_urls":[
                {"kind":"image","name":"one.png","url":""},
                {"kind":"image","name":"two.png","url":"/api/media/example/two.png"}
            ]}""",
        ) as InboundEvent.MessageAccepted
        // 服务端签名失败时仍会返回空地址占位，客户端依靠完整顺序关联本地附件。
        assertEquals(
            listOf(
                AttachmentDescriptor(kind = "image", url = "", name = "one.png"),
                AttachmentDescriptor(kind = "image", url = "/api/media/example/two.png", name = "two.png"),
            ),
            accepted.mediaUrls,
        )
        val legacy = json.decodeFromString<InboundEvent>(
            """{"event":"message_accepted","chat_id":"chat-1","turn_id":"turn-1"}""",
        ) as InboundEvent.MessageAccepted
        assertNull(legacy.mediaUrls)
    }

    @Test
    fun `message acceptance preserves generic attachment metadata`() {
        val accepted = json.decodeFromString<InboundEvent>(
            """{"event":"message_accepted","chat_id":"chat-1","turn_id":"turn-1","media_urls":[
                {"kind":"file","name":"payload.bin","mime":"application/octet-stream","size":4,"url":"/api/media/file"}
            ]}""",
        ) as InboundEvent.MessageAccepted
        val attachment = requireNotNull(accepted.mediaUrls).single()
        assertEquals("file", attachment.kind)
        assertEquals("payload.bin", attachment.name)
        assertEquals("application/octet-stream", attachment.mime)
        assertEquals(4L, attachment.size)
        assertEquals("/api/media/file", attachment.url)
    }

    @Test
    fun `delta event decodes discriminator and snake case ids`() {
        val event = json.decodeFromString<InboundEvent>(
            """{
              "event": "delta",
              "chat_id": "chat-1",
              "text": "hello",
              "stream_id": "stream-1",
              "turn_id": "turn-1",
              "turn_phase": "answer",
              "turn_seq": 7,
              "future": true
            }""",
        )
        assertTrue(event is InboundEvent.Delta)
        val delta = event as InboundEvent.Delta
        assertEquals("chat-1", delta.chatId)
        assertEquals("stream-1", delta.streamId)
        assertEquals("turn-1", delta.turnId)
        assertEquals(7, delta.turnSeq)
    }

    @Test
    fun `thread payload keeps pagination fork and workspace fields`() {
        val payload = json.decodeFromString<WebUiThreadPayload>(
            """{
              "schemaVersion": 3,
              "sessionKey": "webui:chat-1",
              "messages": [{
                "id": "m-1",
                "role": "assistant",
                "content": "done",
                "createdAt": 100,
                "turnId": "turn-1",
                "images": [{"url": "https://example.invalid/image.png"}]
              }],
              "fork_boundary_message_count": 4,
              "completed_turn_ids": ["turn-1"],
              "active_turn_id": null,
              "page": {
                "before_cursor": "cursor-1",
                "has_more_before": true,
                "loaded_message_count": 1
              },
              "workspace_scope": {
                "project_path": "/workspace",
                "project_name": "Workspace",
                "access_mode": "restricted"
              }
            }""",
        )
        assertEquals(3, payload.schemaVersion)
        assertEquals(4, payload.forkBoundaryMessageCount)
        assertEquals(listOf("turn-1"), payload.completedTurnIds)
        assertNull(payload.activeTurnId)
        assertTrue(payload.page?.hasMoreBefore == true)
        assertEquals("/workspace", payload.workspaceScope?.projectPath)
    }

    @Test
    fun `file preview payload preserves display metadata and truncation`() {
        val payload = json.decodeFromString<FilePreviewPayload>(
            """{
              "path": "/workspace/src/main.kt",
              "display_path": "src/main.kt",
              "project_path": "/workspace",
              "language": "kotlin",
              "content": "fun main() {}",
              "size": 13,
              "truncated": true
            }""",
        )

        assertEquals("/workspace/src/main.kt", payload.path)
        assertEquals("src/main.kt", payload.displayPath)
        assertEquals("/workspace", payload.projectPath)
        assertEquals("kotlin", payload.language)
        assertEquals(13L, payload.size)
        assertTrue(payload.truncated)
    }

    @Test
    fun `file edit event preserves diff metadata`() {
        val event = json.decodeFromString<InboundEvent>(
            """{
              "event": "file_edit",
              "chat_id": "chat-1",
              "turn_id": "turn-1",
              "edits": [{
                "call_id": "call-1",
                "tool": "edit_file",
                "path": "src/main.kt",
                "absolute_path": "/workspace/src/main.kt",
                "phase": "end",
                "added": 3,
                "deleted": 1,
                "status": "done",
                "diff": {"format": "unified", "context": 3, "truncated": false, "text": "@@"}
              }]
            }""",
        )
        assertTrue(event is InboundEvent.FileEdit)
        val edit = (event as InboundEvent.FileEdit).edits.single()
        assertEquals("/workspace/src/main.kt", edit.absolutePath)
        assertEquals(3, edit.added)
        assertEquals("unified", edit.diff?.format)
    }
}
