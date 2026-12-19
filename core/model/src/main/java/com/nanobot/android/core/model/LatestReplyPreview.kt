package com.nanobot.android.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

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

/**
 * 最近一条已落盘回复的服务端时间。用于确认实时更新确实有新回复；用户输入、
 * 工具活动、未结束的流和没有可靠时间的历史记录均不能触发自动提醒。
 */
fun latestPersistedReplyTime(payload: WebUiThreadPayload): Long? {
    if (payload.projection != "events") {
        return payload.messages.asReversed().firstNotNullOfOrNull { message ->
            message.createdAt.takeIf {
                it > 0 && message.role == "assistant" && message.kind !in NON_PREVIEW_KINDS &&
                    message.isStreaming != true &&
                    (message.turnId == null || message.turnId != payload.activeTurnId) &&
                    (message.content.isNotBlank() || !message.media.isNullOrEmpty() || !message.images.isNullOrEmpty())
            }
        }
    }
    val turnEndTimes = payload.events.mapNotNull { event ->
        if (event.stringField("event") != "turn_end") return@mapNotNull null
        val turnId = event.stringField("turn_id") ?: return@mapNotNull null
        val time = (event["created_at_ms"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
        turnId to time
    }.toMap()
    return payload.events.asReversed().firstNotNullOfOrNull { event ->
        val turnId = event.stringField("turn_id")
        val type = event.stringField("event")
        val answer = when (type) {
            "message" -> event.stringField("kind") !in NON_PREVIEW_KINDS
            "stream_end" -> !event.booleanField("merge_next") && !event.booleanField("resuming")
            else -> false
        }
        val hasContent = !event.stringField("text").isNullOrBlank() ||
            (event["media"] as? JsonArray)?.isNotEmpty() == true ||
            (event["media_urls"] as? JsonArray)?.isNotEmpty() == true
        val answerTime = (event["created_at_ms"] as? JsonPrimitive)?.longOrNull?.takeIf {
            it > 0 && answer && hasContent && (turnId == null || turnId != payload.activeTurnId)
        }
        // 流式正文可能早于最后一次目录刷新，完成帧才是这一轮回复可提醒的时间。
        answerTime?.let { maxOf(it, turnEndTimes[turnId] ?: 0L) }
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
