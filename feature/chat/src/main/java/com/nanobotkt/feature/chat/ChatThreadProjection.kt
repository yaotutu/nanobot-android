package com.nanobotkt.feature.chat

import com.nanobotkt.core.model.UiMessage
import com.nanobotkt.core.model.WebUiThreadPayload
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** 将新版 Gateway 的历史事件转成 Repository 已有的消息快照，不触发实时发送或连接状态转换。 */
internal fun WebUiThreadPayload.projectMessages(): WebUiThreadPayload {
    if (projection != "events") return this
    val rows = mutableListOf<UiMessage>()
    val pending = mutableMapOf<Pair<String?, String?>, Int>()
    val reasoning = mutableMapOf<Pair<String?, String?>, Int>()
    events.forEachIndexed { index, event ->
        val turn = event.string("turn_id")
        val key = turn to event.string("stream_id")
        val text = event.string("text").orEmpty()
        fun append(role: String, kind: String? = null, streaming: Boolean = false) {
            rows += UiMessage(
                id = event.string("projection_id") ?: "replay:$index",
                role = role,
                content = text,
                kind = kind,
                createdAt = (event["created_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
                turnId = turn,
                isStreaming = streaming,
                // 保留已有 UI 模型支持的附件和工具数据；单项格式变化不应丢掉整条消息。
                images = event.list("media_urls"),
                cliApps = event.list("cli_apps"),
                mcpPresets = event.list("mcp_presets"),
                toolEvents = event.list("tool_events"),
                fileEdits = event.list("edits"),
                latencyMs = (event["latency_ms"] as? JsonPrimitive)?.longOrNull,
                source = event.decode("source"),
            )
        }
        when (event.string("event")) {
            "user_message" -> append("user")
            "message" -> append("assistant", event.string("kind"))
            "delta" -> {
                val slot = pending[key]
                if (slot == null) {
                    pending[key] = rows.size
                    append("assistant", streaming = true)
                } else rows[slot] = rows[slot].let { it.copy(content = it.content + text) }
            }
            "stream_end" -> {
                // 完成事件可能携带完整正文，也可能只标记结束；不能把完整正文再拼一次。
                val slot = pending.remove(key)
                if (slot != null) rows[slot] = rows[slot].let {
                    it.copy(content = text.ifEmpty { it.content }, isStreaming = false,
                        source = event.decode("source") ?: it.source)
                } else if (text.isNotEmpty()) append("assistant")
            }
            "file_edit" -> append("assistant", kind = "progress")
            "reasoning_delta", "reasoning_end" -> {
                val finished = event.string("event") == "reasoning_end"
                val slot = reasoning[key] ?: rows.size.also {
                    append("assistant")
                    reasoning[key] = it
                }
                val prior = rows[slot].reasoning.orEmpty()
                rows[slot] = rows[slot].copy(
                    content = "",
                    reasoning = if (finished) text.ifEmpty { prior } else prior + text,
                    reasoningStreaming = !finished,
                )
                if (finished) reasoning.remove(key)
            }
            "turn_end" -> {
                // 旧历史可能没有单独的 stream_end；按回合关掉流式状态，避免误结束其他回合。
                val finished = pending.keys.filter { it.first == turn }
                finished.forEach { stream -> pending.remove(stream)?.let { rows[it] = rows[it].copy(isStreaming = false) } }
                reasoning.keys.filter { it.first == turn }.forEach { stream ->
                    reasoning.remove(stream)?.let { rows[it] = rows[it].copy(reasoningStreaming = false) }
                }
            }
        }
    }
    // 规范缓存只保存投影后的消息，避免把同一历史连同原始事件一起写入。
    return copy(messages = rows, projection = null, events = emptyList())
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull


// Gateway 新增附件字段时仍用既有序列化模型；可选的损坏字段退化为缺失。
private val projectionJson = Json { ignoreUnknownKeys = true }

private inline fun <reified T> JsonObject.decode(key: String): T? =
    this[key]?.let {
        try {
            projectionJson.decodeFromJsonElement<T>(it)
        } catch (_: SerializationException) {
            null
        }
    }

private inline fun <reified T> JsonObject.list(key: String): List<T>? =
    (this[key] as? JsonArray)?.mapNotNull {
        try {
            projectionJson.decodeFromJsonElement<T>(it)
        } catch (_: SerializationException) {
            null
        }
    }?.takeIf { it.isNotEmpty() }
