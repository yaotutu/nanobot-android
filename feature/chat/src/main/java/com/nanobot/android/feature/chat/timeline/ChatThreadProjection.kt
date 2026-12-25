package com.nanobot.android.feature.chat.timeline

import com.nanobot.android.core.model.ToolProgressEvent
import com.nanobot.android.core.model.UiFileEdit
import com.nanobot.android.core.model.UiMessage
import com.nanobot.android.core.model.UiMediaAttachment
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
    val fileEditRows = mutableMapOf<Pair<String, List<String>>, Int>()
    events.forEachIndexed { index, event ->
        val turn = event.string("turn_id")
        val key = turn to event.string("stream_id")
        val text = event.string("text")
        val timestamp = (event["created_at_ms"] as? JsonPrimitive)?.longOrNull
        fun append(
            role: String,
            kind: String? = null,
            streaming: Boolean = false,
            contentOverride: String? = null,
            reasoningText: String? = null,
            reasoningStreaming: Boolean? = null,
        ): Int {
            rows += UiMessage(
                id = event.string("projection_id") ?: "replay:$index",
                role = role,
                content = contentOverride ?: text.orEmpty(),
                kind = kind,
                reasoning = reasoningText,
                reasoningStreaming = reasoningStreaming,
                createdAt = timestamp ?: 0L,
                turnId = turn,
                turnPhase = event.string("turn_phase"),
                turnSeq = (event["turn_seq"] as? JsonPrimitive)?.intOrNull,
                isStreaming = streaming,
                // 保留已有 UI 模型支持的附件和工具数据；单项格式变化不应丢掉整条消息。
                images = event.list("media_urls"),
                media = event.list<UiMediaAttachment>("media_urls"),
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
            "message" -> {
                val rawKind = event.string("kind")
                val toolEvents = event.list<ToolProgressEvent>("tool_events")
                when {
                    // 历史快照中的 reasoning message 事件只承载思考过程；空文本不生成占位行。
                    rawKind == "reasoning" -> {
                        if (!text.isNullOrBlank()) {
                            append(
                                role = "assistant",
                                kind = null,
                                contentOverride = "",
                                reasoningText = text,
                                reasoningStreaming = false,
                            )
                        }
                    }

                    // tool_hint / progress 以及“无正文仅携带 tool_events”的事件都属于执行活动；
                    // 统一归一成 kind="trace"，与实时流折叠及时间轴活动归类口径对齐。
                    rawKind == "tool_hint" ||
                        rawKind == "progress" ||
                        (text.isNullOrBlank() && toolEvents != null) ->
                        append(role = "assistant", kind = "trace")

                    else -> append("assistant", rawKind)
                }
            }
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
                // 历史页可能从结束帧开始；仅在存在有效非空正文时才独立恢复，
                // 避免工具调用前空 text="" 的 stream_end 凭空创建一条全空 assistant 行。
                val slot = pending[key] ?: text?.takeIf(String::isNotBlank)?.let { append("assistant") }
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
                    // 同一批文件更新原位置；不同调用保留其时序，避免整轮 Diff 被挪到第一个文件之后。
                    val editKey = turn?.let { it to edits.map(UiFileEdit::callId).distinct().sorted() }
                    val slot = fileEditRows[editKey] ?: append("assistant", kind = "trace")
                    if (editKey != null) fileEditRows[editKey] = slot
                    val previous = rows[slot]
                    rows[slot] = previous.copy(
                        turnPhase = event.string("turn_phase") ?: "activity",
                        fileEdits = mergeFileEdits(previous.fileEdits.orEmpty(), edits),
                    )
                }
            }
            "reasoning_delta", "reasoning_end" -> {
                val finished = event.string("event") == "reasoning_end"
                val existingSlot = reasoning[key]
                // 无前置 reasoning_delta 且结束帧本身无有效内容时，不凭空构造空思考行。
                if (finished && existingSlot == null && text.isNullOrBlank()) {
                    // 无可追加内容，忽略该空结束帧。
                } else {
                    val slot = existingSlot ?: rows.size.also {
                        append("assistant", contentOverride = "")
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
    // 遍历期间 pending/reasoning/fileEditRows 通过下标索引 rows，因此只能在所有事件投影并
    // 收敛完成后统一清理“已结束且没有任何可展示载荷”的空 assistant 占位行。
    val filteredRows = rows.filterNot { row ->
        row.role == "assistant" &&
            row.kind == null &&
            row.isStreaming != true &&
            row.reasoningStreaming != true &&
            row.content.isBlank() &&
            row.reasoning.isNullOrBlank() &&
            row.toolEvents.isNullOrEmpty() &&
            row.fileEdits.isNullOrEmpty() &&
            row.media.isNullOrEmpty() &&
            row.images.isNullOrEmpty() &&
            row.cliApps.isNullOrEmpty() &&
            row.mcpPresets.isNullOrEmpty()
    }
    // 规范缓存只保存投影后的消息，避免把同一历史连同原始事件一起写入。
    return copy(messages = filteredRows, projection = null, events = emptyList())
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
