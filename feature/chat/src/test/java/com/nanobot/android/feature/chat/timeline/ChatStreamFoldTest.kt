package com.nanobot.android.feature.chat.timeline

import com.nanobot.android.core.model.InboundEvent
import com.nanobot.android.core.model.ToolProgressEvent
import com.nanobot.android.core.model.UiFileEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStreamFoldTest {
    private var time = 1_000L
    private var id = 0
    private fun fold() = ChatStreamFold(now = { time++ }, newId = { "id-${++id}" })

    @Test
    fun `appends deltas and isolates turns`() {
        val fold = fold()
        fold.fold(InboundEvent.Delta("c1", "Hello", turnId = "t1", turnPhase = "answer"))
        fold.fold(InboundEvent.Delta("c1", " world", turnId = "t1"))
        fold.fold(InboundEvent.Delta("c1", "Second", turnId = "t2"))

        assertEquals(listOf("Hello world", "Second"), fold.snapshot().map { it.content })
        assertEquals(listOf("t1", "t2"), fold.snapshot().map { it.turnId })
    }

    @Test
    fun `duplicate or lower delta sequence is ignored while a newer sequence appends`() {
        val fold = fold()
        fold.fold(InboundEvent.Delta("c1", "Hello", turnId = "t1", turnSeq = 1))
        fold.fold(InboundEvent.Delta("c1", "Hello", turnId = "t1", turnSeq = 1))
        fold.fold(InboundEvent.Delta("c1", "stale", turnId = "t1", turnSeq = 0))
        fold.fold(InboundEvent.Delta("c1", " world", turnId = "t1", turnSeq = 2))

        // WebSocket 重连或底层重放同一个序号时只能消费一次；严格递增的新 delta 才能推进文本。
        assertEquals("Hello world", fold.snapshot().single().content)
    }

    @Test
    fun `local stop closes only target turn without marking it completed`() {
        val fold = fold()
        fold.fold(InboundEvent.ReasoningDelta("c1", "thinking", turnId = "t1", turnSeq = 1))
        fold.fold(InboundEvent.Delta("c1", "other", turnId = "t2", turnSeq = 1))

        fold.finishTurnLocally("t1")

        val stopped = fold.snapshot().single { it.turnId == "t1" }
        val untouched = fold.snapshot().single { it.turnId == "t2" }
        assertFalse(stopped.isStreaming == true)
        assertFalse(stopped.reasoningStreaming == true)
        assertTrue(untouched.isStreaming == true)

        // 本地 Stop 不是服务端完成事件；发送失败或竞态下的新序号仍必须能够重新建立流。
        fold.fold(InboundEvent.Delta("c1", "resumed", turnId = "t1", turnSeq = 2))
        assertTrue(fold.snapshot().any { it.turnId == "t1" && it.content == "resumed" && it.isStreaming == true })
    }

    @Test
    fun `canonical message replaces partial content`() {
        val fold = fold()
        fold.fold(InboundEvent.Delta("c1", "Part", turnId = "t1"))
        val originalId = fold.snapshot().single().id
        fold.fold(InboundEvent.Message("c1", "Canonical answer", latencyMs = 125, turnId = "t1"))

        val message = fold.snapshot().single()
        assertEquals(originalId, message.id)
        assertEquals("Canonical answer", message.content)
        assertEquals(125L, message.latencyMs)
        assertFalse(message.isStreaming == true)
    }

    @Test
    fun `resumable stream remains open while closed stream starts a new buffer`() {
        val resumable = fold()
        resumable.fold(InboundEvent.Delta("c1", "draft", turnId = "t1"))
        val firstId = resumable.snapshot().single().id
        resumable.fold(InboundEvent.StreamEnd("c1", text = "canonical", resuming = true, mergeNext = true, turnId = "t1"))
        resumable.fold(InboundEvent.Delta("c1", " continuation", turnId = "t1"))
        assertEquals(firstId, resumable.snapshot().single().id)
        assertEquals("canonical continuation", resumable.snapshot().single().content)

        val closed = fold()
        closed.fold(InboundEvent.Delta("c1", "first", turnId = "t1"))
        closed.fold(InboundEvent.StreamEnd("c1", turnId = "t1"))
        closed.fold(InboundEvent.Delta("c1", "late", turnId = "t1"))
        assertEquals(listOf("first", "late"), closed.snapshot().map { it.content })
    }

    @Test
    fun `tool lifecycle folds by call id`() {
        val fold = fold()
        fold.fold(
            InboundEvent.Message(
                chatId = "c1",
                text = "",
                kind = "progress",
                toolEvents = listOf(ToolProgressEvent(phase = "start", callId = "tool-1", name = "read_file")),
                turnId = "t1",
            ),
        )
        fold.fold(
            InboundEvent.Message(
                chatId = "c1",
                text = "",
                kind = "progress",
                toolEvents = listOf(ToolProgressEvent(phase = "end", callId = "tool-1", name = "read_file")),
                turnId = "t1",
            ),
        )

        val trace = fold.snapshot().single()
        assertEquals("trace", trace.kind)
        assertEquals("activity", trace.turnPhase)
        assertEquals(1, trace.toolEvents?.size)
        assertEquals("end", trace.toolEvents?.single()?.phase)
    }

    @Test
    fun `file edit completion replaces pending edit`() {
        val fold = fold()
        fold.fold(InboundEvent.FileEdit("c1", listOf(edit(path = "", pending = true, phase = "start")), turnId = "t1"))
        fold.fold(InboundEvent.FileEdit("c1", listOf(edit(path = "src/Main.kt", pending = null, phase = "end", status = "done", added = 3, deleted = 2)), turnId = "t1"))

        val result = fold.snapshot().single().fileEdits?.single()
        assertEquals("src/Main.kt", result?.path)
        assertEquals("done", result?.status)
        assertEquals(3, result?.added)
        assertNull(result?.pending)
    }

    @Test
    fun `media completion suppresses duplicate deltas until turn end`() {
        val fold = fold()
        val afterMedia = fold.fold(
            InboundEvent.Message(
                chatId = "c1",
                text = "image",
                media = listOf("https://example.invalid/image.png"),
                turnId = "t1",
            ),
        )
        fold.fold(InboundEvent.Delta("c1", "duplicate", turnId = "t1"))
        assertEquals(afterMedia, fold.snapshot())

        fold.fold(InboundEvent.TurnEnd("c1", turnId = "t1"))
        fold.fold(InboundEvent.Delta("c1", "next", turnId = "t2"))
        assertEquals("next", fold.snapshot().last().content)
    }

    @Test
    fun `turn end prunes reasoning only placeholder and rejects late events`() {
        val fold = fold()
        fold.fold(InboundEvent.ReasoningDelta("c1", "thinking", turnId = "t1"))
        fold.fold(InboundEvent.ReasoningEnd("c1", turnId = "t1"))
        fold.fold(InboundEvent.TurnEnd("c1", turnId = "t1"))
        fold.fold(InboundEvent.Delta("c1", "late", turnId = "t1"))

        assertTrue(fold.snapshot().isEmpty())
    }

    @Test
    fun `canonical reconciliation discards projection and suppresses completed late events`() {
        val fold = fold()
        fold.fold(InboundEvent.Delta("c1", "partial one", turnId = "t1"))
        fold.fold(InboundEvent.Delta("c1", "partial two", turnId = "t2"))

        fold.discardTurns(setOf("t1"))
        assertEquals(listOf("t2"), fold.snapshot().map { it.turnId })

        fold.markCompletedTurns(setOf("t2"))
        fold.fold(InboundEvent.Delta("c1", "late", turnId = "t2"))
        assertTrue(fold.snapshot().isEmpty())
    }

    @Test
    fun `tool_hint message folds into trace activity`() {
        // 即使 tool_events 暂为空，kind="tool_hint" 在实时流中仍属于工具活动提示而非正文回复。
        val fold = fold()
        fold.fold(
            InboundEvent.Message(
                chatId = "c1",
                text = "",
                kind = "tool_hint",
                turnId = "t1",
            ),
        )

        val trace = fold.snapshot().single()
        assertEquals("trace", trace.kind)
        assertEquals("activity", trace.turnPhase)
    }
    private fun edit(
        path: String,
        pending: Boolean?,
        phase: String,
        status: String = "editing",
        added: Int = 1,
        deleted: Int = 0,
    ) = UiFileEdit(
        callId = "call-1",
        tool = "edit_file",
        path = path,
        phase = phase,
        added = added,
        deleted = deleted,
        status = status,
        pending = pending,
    )
}
