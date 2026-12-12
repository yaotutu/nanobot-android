package com.nanobot.android.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

private val NON_PREVIEW_KINDS = setOf("reasoning", "tool_hint", "progress", "trace")
private val FENCED_CODE_MARKER_REGEX = Regex("```[a-zA-Z0-9_-]*")
private val WHITESPACE_REGEX = Regex("\\s+")
private const val MAX_LATEST_REPLY_PREVIEW_CHARS = 140

/**
 * 从会话末尾轻量历史载荷中提取“真正最后一条可读消息”摘要。
 *
 * 与服务端会话目录里的开场 `preview` 不同：这里按规范事件或兼容消息列表向后归并，
 * 跳过思考（reasoning）、工具轨迹（tool_hint/progress/trace）与文件编辑等中间活动帧，
 * 仅保留最终落地的对话文本并规整成干净的 1～2 行展示文案。
 */
fun extractLatestReplyPreview(payload: WebUiThreadPayload): String? {
    val rawLatest = if (payload.projection == "events") {
        extractFromEvents(payload.events)
    } else {
        payload.messages
            .asReversed()
            .firstOrNull { message ->
                message.kind !in NON_PREVIEW_KINDS && message.content.isNotBlank()
            }
            ?.content
    } ?: return null

    val cleaned = rawLatest
        .replace(FENCED_CODE_MARKER_REGEX, " ")
        .replace(WHITESPACE_REGEX, " ")
        .trim()

    if (cleaned.isBlank()) return null
    return if (cleaned.length > MAX_LATEST_REPLY_PREVIEW_CHARS) {
        cleaned.take(MAX_LATEST_REPLY_PREVIEW_CHARS)
    } else {
        cleaned
    }
}

private fun extractFromEvents(events: List<JsonObject>): String? {
    val streamBuffers = mutableMapOf<Pair<String?, String?>, String>()
    var latestText: String? = null

    for (event in events) {
        val type = event.stringField("event")
        val text = event.stringField("text")
        when (type) {
            "user_message" -> {
                if (!text.isNullOrBlank()) {
                    latestText = text
                }
            }
            "message" -> {
                val kind = event.stringField("kind")
                if (kind !in NON_PREVIEW_KINDS && !text.isNullOrBlank()) {
                    latestText = text
                }
            }
            "delta" -> {
                val key = event.stringField("turn_id") to event.stringField("stream_id")
                val accumulated = (streamBuffers[key] ?: "") + text.orEmpty()
                streamBuffers[key] = accumulated
                if (accumulated.isNotBlank()) {
                    latestText = accumulated
                }
            }
            "stream_end" -> {
                val key = event.stringField("turn_id") to event.stringField("stream_id")
                val resolved = text?.takeIf(String::isNotBlank) ?: streamBuffers[key]
                if (!resolved.isNullOrBlank()) {
                    latestText = resolved
                }
                val keepOpen = event.booleanField("resuming") || event.booleanField("merge_next")
                if (keepOpen && resolved != null) {
                    streamBuffers[key] = resolved
                } else {
                    streamBuffers.remove(key)
                }
            }
        }
    }

    return latestText
}

private fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.booleanField(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.booleanOrNull == true
