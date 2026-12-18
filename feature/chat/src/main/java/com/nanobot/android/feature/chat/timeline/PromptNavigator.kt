package com.nanobot.android.feature.chat.timeline

import com.nanobot.android.core.model.UiMessage

private const val PROMPT_LABEL_LENGTH = 80
private val promptWhitespace = Regex("\\s+")

/**
 * 从已合并的正式消息、乐观消息与流式折叠结果中提取的一条用户 Prompt。
 * 字段形状与 RN 端的 `PromptAnchor` 保持一致，便于两端共享相同导航语义。
 */
data class PromptNavigatorItem(
    /** Stable identifier — the message id. */
    val stableId: String,
    /** The user message id (same as stableId for now). */
    val messageId: String,
    /** Short label (first 80 chars). */
    val label: String,
    /** Preview text (first 320 chars, compacted whitespace). */
    val preview: String,
    /** First 240 chars of the following assistant message, if any. */
    val answerPreview: String,
    /** Unix-epoch milliseconds. */
    val createdAt: Long,
    /** 0-based sequential index across all user prompts. */
    val ordinal: Int,
    /** 保留完整的单行提问，列表展示摘要时仍能匹配被截断的正文。 */
    val searchText: String = preview,
)

/**
 * 从合并后的消息列表中提取用户 Prompt 锚点。
 * 这里只接收 `role == "user"` 的消息，并与 RN 端 `userPromptAnchors()` 保持相同筛选规则。
 */
fun extractPromptAnchors(messages: List<UiMessage>): List<PromptNavigatorItem> {
    var promptOrdinal = 0
    return buildList {
        for (i in messages.indices) {
            val message = messages[i]
            if (!message.isPromptNavigatorEntry()) continue
            val singleLine = message.content.replace(promptWhitespace, " ").trim()
            add(
                PromptNavigatorItem(
                    stableId = message.id,
                    messageId = message.id,
                    label = truncatePreview(singleLine.ifEmpty { "Prompt ${promptOrdinal + 1}" }, PROMPT_LABEL_LENGTH),
                    preview = promptPreview(message.content, promptOrdinal),
                    answerPreview = nextAssistantPreview(messages, i),
                    createdAt = message.createdAt,
                    ordinal = promptOrdinal,
                    searchText = singleLine,
                )
            )
            promptOrdinal += 1
        }
    }
}

/**
 * 只检索已有历史锚点的提问正文和展示标签，保持原来的顺序及跳转标识。
 */
fun filterPrompts(
    items: List<PromptNavigatorItem>,
    query: String,
): List<PromptNavigatorItem> {
    val needle = query.trim().replace(promptWhitespace, " ")
    if (needle.isEmpty()) return items
    return items.filter { item ->
        item.label.contains(needle, ignoreCase = true) || item.searchText.contains(needle, ignoreCase = true)
    }
}

/** 命中截断位置之后时显示关键词附近的片段，便于从结果列表辨认要跳转的那一条。 */
internal fun promptSearchLabel(item: PromptNavigatorItem, query: String): String {
    val needle = query.trim().replace(promptWhitespace, " ")
    if (item.label.contains(needle, ignoreCase = true)) return item.label
    val match = item.searchText.indexOf(needle, ignoreCase = true)
    if (match < 0) return item.label
    val start = (match - 16).coerceAtLeast(0)
    val prefix = if (start > 0) "…" else ""
    return prefix + truncatePreview(item.searchText.substring(start), PROMPT_LABEL_LENGTH - prefix.length)
}

/**
 * Prompt 导航只收录已经进入会话历史的用户指令。尚未被服务端接受或已经失败的消息不属于
 * 可稳定跳转的历史锚点；Automation 指令仍然是 role=user，因此会自然保留并由 UI 展示来源标签。
 */
private fun UiMessage.isPromptNavigatorEntry(): Boolean {
    if (role != "user" || kind == "trace") return false
    val phase = turnPhase?.lowercase()
    return phase !in setOf("queued", "pending", "failed", "error", "send_failed")
}

// ---------------------------------------------------------------------------
// 私有辅助函数直接对齐 RN 端 prompt-navigation.ts 的文本规整规则。
// ---------------------------------------------------------------------------

private fun promptPreview(content: String, index: Int): String {
    val text = compactPreview(content)
    if (text.isEmpty()) return "Prompt ${index + 1}"
    return truncatePreview(text, 320)
}

private fun nextAssistantPreview(messages: List<UiMessage>, promptIndex: Int): String {
    for (i in (promptIndex + 1) until messages.size) {
        val message = messages[i]
        if (message.role == "user") return ""
        if (message.role != "assistant") continue
        val preview = truncatePreview(compactPreview(message.content), 240)
        if (preview.isNotEmpty()) return preview
    }
    return ""
}

private fun compactPreview(content: String): String =
    content.replace(Regex("\\n{3,}"), "\n\n").trim()

private fun truncatePreview(text: String, maxLength: Int): String =
    if (text.length > maxLength) "${text.take(maxLength - 3)}..." else text
