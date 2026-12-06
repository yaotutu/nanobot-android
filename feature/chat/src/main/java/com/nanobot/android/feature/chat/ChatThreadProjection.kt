package com.nanobot.android.feature.chat

import com.nanobot.android.core.model.UiFileEdit
import com.nanobot.android.core.model.UiMessage
import com.nanobot.android.core.model.WebUiThreadPayload
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** 将新版 Gateway 的历史事件转成 Repository 已有的消息快照，不触发实时发送或连接状态转换。 */
internal fun WebUiThreadPayload.projectMessages(): WebUiThreadPayload {
    if (projection != "events") return this
    val rows = mutableListOf<UiMessage>()
    val pending = mutableMapOf<Pair<String?, String?>, Int>()
    val reasoning = mutableMapOf<Pair<String?, String?>, Int>()
    val fileEditRows = mutableMapOf<String, Int>()
    events.forEachIndexed { index, event ->
        val turn = event.string("turn_id")
        val key = turn to event.string("stream_id")
        val text = event.string("text")
        val timestamp = (event["created_at_ms"] as? JsonPrimitive)?.longOrNull
        fun append(role: String, kind: String? = null, streaming: Boolean = false): Int {
            rows += UiMessage(
                id = event.string("projection_id") ?: "replay:$index",
                role = role,
                content = text.orEmpty(),
                kind = kind,
                createdAt = timestamp ?: 0L,
                turnId = turn,
                turnPhase = event.string("turn_phase"),
                turnSeq = (event["turn_seq"] as? JsonPrimitive)?.intOrNull,
                isStreaming = streaming,
                // 保留已有 UI 模型支持的附件和工具数据；单项格式变化不应丢掉整条消息。
                images = event.list("media_urls"),
                cliApps = event.list("cli_apps"),
                mcpPresets = event.list("mcp_presets"),
                toolEvents = event.list("tool_events"),
                latencyMs = (event["latency_ms"] as? JsonPrimitive)?.longOrNull,
                source = event.decode("source"),
            )
            return rows.lastIndex
        }
        when (event.string("event")) {
            "user_message" -> append("user")
            "message" -> append("assistant", event.string("kind"))
            "delta" -> {
                val slot = pending[key]
                if (slot == null) {
                    pending[key] = append("assistant", streaming = true)
                } else {
                    val previous = rows[slot]
                    rows[slot] = previous.copy(content = previous.content + text.orEmpty())
                }
            }
            "stream_end" -> {
                val keepOpen = shouldKeepAnswerStream(event.boolean("resuming"), event.boolean("merge_next"))
                // 历史页可能从结束帧开始；完整正文足以恢复独立消息，缺省正文不能凭空生成行。
                val slot = pending[key] ?: text?.let { append("assistant") }
                if (slot != null) {
                    val previous = rows[slot]
                    rows[slot] = previous.finishAnswerStream(text, keepOpen, timestamp)
                        .copy(source = event.decode("source") ?: previous.source)
                    if (keepOpen) pending[key] = slot else pending.remove(key)
                }
            }
            "file_edit" -> {
                val edits = event.list<UiFileEdit>("edits").orEmpty()
                if (edits.isNotEmpty()) {
                    // 无回合标识的旧数据无法安全合并；有标识时同一回合更新已有活动行。
                    val slot = turn?.let { fileEditRows[it] } ?: append("assistant", kind = "trace")
                    if (turn != null) fileEditRows[turn] = slot
                    val previous = rows[slot]
                    rows[slot] = previous.copy(
                        turnPhase = event.string("turn_phase") ?: "activity",
                        fileEdits = mergeFileEdits(previous.fileEdits.orEmpty(), edits),
                    )
                }
            }
            "reasoning_delta", "reasoning_end" -> {
                val finished = event.string("event") == "reasoning_end"
                val slot = reasoning[key] ?: rows.size.also {
                    append("assistant")
                    reasoning[key] = it
                }
                val prior = rows[slot].reasoning.orEmpty()
                rows[slot] = rows[slot].copy(
                    content = "",
                    reasoning = if (finished) text?.takeIf(String::isNotEmpty) ?: prior else prior + text.orEmpty(),
                    reasoningStreaming = !finished,
                )
                if (finished) reasoning.remove(key)
            }
            "turn_end" -> {
                // 结束帧的代次和耗时只收敛该回合的助手行，历史中的用户消息保持原样。
                val latency = (event["latency_ms"] as? JsonPrimitive)?.longOrNull
                pending.keys.removeAll { it.first == turn }
                reasoning.keys.removeAll { it.first == turn }
                rows.indices.forEach { slot ->
                    val row = rows[slot]
                    if (row.role == "assistant" && row.turnId == turn) {
                        rows[slot] = row.completeProjectedTurn(latency, timestamp)
                    }
                }
            }
        }
    }
    // 规范缓存只保存投影后的消息，避免把同一历史连同原始事件一起写入。
    return copy(messages = rows, projection = null, events = emptyList())
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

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
