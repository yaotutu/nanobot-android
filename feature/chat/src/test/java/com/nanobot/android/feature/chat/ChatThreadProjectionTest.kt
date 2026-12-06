package com.nanobot.android.feature.chat

import com.nanobot.android.core.model.InboundEvent
import com.nanobot.android.core.model.WebUiThreadPayload
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatThreadProjectionTest {
    @Test
    fun `事件快照保留只有附件的用户消息`() {
        // 网关允许没有文本的附件消息；规范快照仍必须提供可预览的附件与选用的 CLI。
        val payload = Json.decodeFromString<WebUiThreadPayload>(
            """{"schemaVersion":1,"projection":"events","events":[
            {"event":"user_message","media_urls":[{"url":"/media/example","name":"example.png"}],
             "cli_apps":[{"name":"example"}]}]}""",
        ).projectMessages()
        val message = payload.messages.single()
        assertEquals("example.png", message.images?.single()?.name)
        assertEquals("example", message.cliApps?.single()?.name)
    }

    @Test
    fun `新版事件快照恢复用户消息和最终回复`() {
        // 模拟新版 Gateway 不再返回 messages；同时验证最终正文不会与流式片段重复拼接。
        val payload = Json.decodeFromString<WebUiThreadPayload>(
            """{"schemaVersion":1,"projection":"events","events":[
            {"event":"user_message","projection_id":"u","turn_id":"t","text":"ping"},
            {"event":"delta","projection_id":"a","turn_id":"t","text":"po"},
            {"event":"stream_end","turn_id":"t","text":"pong"},
            {"event":"turn_end","turn_id":"t"}] }""",
        ).projectMessages()
        assertEquals(listOf("user" to "ping", "assistant" to "pong"), payload.messages.map { it.role to it.content })
        assertEquals(false, payload.messages.last().isStreaming)
    }
    @Test
    fun `续写事件与实时流共享消息分段和回合元数据`() {
        // 同一份答案分别走历史和实时入口，忽略两种来源不同的行标识与时间戳。
        val payload = Json.decodeFromString<WebUiThreadPayload>(
            """{"schemaVersion":1,"projection":"events","events":[
            {"event":"user_message","turn_id":"t","text":"ping"},
            {"event":"delta","turn_id":"t","turn_seq":1,"text":"part"},
            {"event":"stream_end","turn_id":"t","text":"first","resuming":true,"merge_next":true},
            {"event":"delta","turn_id":"t","turn_seq":2,"text":" second"},
            {"event":"stream_end","turn_id":"t"},
            {"event":"turn_end","turn_id":"t","latency_ms":37}]}""",
        ).projectMessages()
        assertEquals(listOf("ping", "first second"), payload.messages.map { it.content })
        assertEquals(null, payload.messages.first().latencyMs)
        val reply = payload.messages.last()
        val live = ChatStreamFold(now = { 12L }, newId = { "test" })
        listOf(
            InboundEvent.Delta("chat", "part", turnId = "t", turnSeq = 1),
            InboundEvent.StreamEnd("chat", text = "first", resuming = true, mergeNext = true, turnId = "t"),
            InboundEvent.Delta("chat", " second", turnId = "t", turnSeq = 2),
            InboundEvent.StreamEnd("chat", turnId = "t"),
            InboundEvent.TurnEnd("chat", latencyMs = 37L, turnId = "t"),
        ).forEach { live.fold(it) }
        val realtime = live.snapshot().single()
        assertEquals(realtime, reply.copy(id = realtime.id, createdAt = realtime.createdAt, completedAt = realtime.completedAt))
    }

    @Test
    fun `重复文件编辑更新同一路径并保留同一调用修改的其他文件`() {
        // 一次工具调用可改多个文件；同一路径的后续状态覆盖旧状态，其他路径应保留。
        val payload = Json.decodeFromString<WebUiThreadPayload>(
            """{"schemaVersion":1,"projection":"events","events":[
            {"event":"file_edit","turn_id":"t","edits":[
              {"call_id":"edit1","tool":"edit","path":"a.txt","status":"pending"},
              {"call_id":"edit1","tool":"edit","path":"b.txt","status":"pending"}]},
            {"event":"file_edit","turn_id":"t","edits":[
              {"call_id":"edit1","tool":"edit","path":"a.txt","status":"success"}]},
            {"event":"turn_end","turn_id":"t"}]}""",
        ).projectMessages()
        assertEquals(listOf("a.txt" to "success", "b.txt" to "pending"),
            payload.messages.single().fileEdits?.map { it.path to it.status })
    }
}
