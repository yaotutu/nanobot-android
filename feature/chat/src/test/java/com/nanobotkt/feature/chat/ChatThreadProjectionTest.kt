package com.nanobotkt.feature.chat

import com.nanobotkt.core.model.WebUiThreadPayload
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
}
