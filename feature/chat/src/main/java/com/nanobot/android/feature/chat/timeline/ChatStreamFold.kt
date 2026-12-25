package com.nanobot.android.feature.chat.timeline

import com.nanobot.android.feature.chat.media.inferTimelineMediaKind
import com.nanobot.android.core.model.InboundEvent
import com.nanobot.android.core.model.UiImage
import com.nanobot.android.core.model.ToolProgressEvent
import com.nanobot.android.core.model.UiFileEdit
import com.nanobot.android.core.model.UiMediaAttachment
import com.nanobot.android.core.model.UiMessage
import java.util.UUID

/**
 * Pure in-memory fold for one chat's transient WebSocket stream.
 * Canonical history remains owned by [ChatRepository]; this class only models events that have
 * not yet been reconciled into the server thread payload.
 */
internal class ChatStreamFold(
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val messages = mutableListOf<UiMessage>()
    private val activeMessageByKey = mutableMapOf<String, String>()
    /**
     * 服务端重连或缓冲重放时可能重复投递同一 delta。按与 activeMessage 相同的流身份保存
     * sequence 水位，确保重复或乱序的旧片段不会再次追加到正文/思考内容。
     */
    private val lastSequenceByKey = mutableMapOf<String, Int>()
    private val completedTurns = mutableSetOf<String>()
    private val mediaCompletedTurns = mutableSetOf<String>()

    fun snapshot(): List<UiMessage> = messages.toList()

    fun reset() {
        messages.clear()
        activeMessageByKey.clear()
        lastSequenceByKey.clear()
        completedTurns.clear()
        mediaCompletedTurns.clear()
    }

    /** Removes transient projections now represented by canonical history. */
    fun discardTurns(turnIds: Set<String>) {
        if (turnIds.isEmpty()) return
        val removedMessageIds = messages
            .filter { it.turnId in turnIds }
            .mapTo(mutableSetOf(), UiMessage::id)
        messages.removeAll { it.turnId in turnIds }
        activeMessageByKey.entries.removeAll { entry ->
            entry.value in removedMessageIds || turnIds.any { turnId -> entry.key.startsWith("turn:$turnId") }
        }
        lastSequenceByKey.keys.removeAll { key ->
            turnIds.any { turnId -> key.startsWith("turn:$turnId") }
        }
        mediaCompletedTurns.removeAll(turnIds)
    }

    /** Records canonical completion so late socket events cannot recreate a finished turn. */
    fun markCompletedTurns(turnIds: Set<String>) {
        discardTurns(turnIds)
        completedTurns.addAll(turnIds)
    }

    fun fold(event: InboundEvent): List<UiMessage> {
        when (event) {
            is InboundEvent.Delta -> appendDelta(
                turnId = event.turnId,
                streamId = event.streamId,
                text = event.text,
                reasoning = false,
                phase = event.turnPhase,
                sequence = event.turnSeq,
            )
            is InboundEvent.ReasoningDelta -> appendDelta(
                turnId = event.turnId,
                streamId = event.streamId,
                text = event.text,
                reasoning = true,
                phase = event.turnPhase,
                sequence = event.turnSeq,
            )
            is InboundEvent.ReasoningEnd -> updateActive(event.turnId, event.streamId) {
                it.copy(reasoningStreaming = false)
            }
            is InboundEvent.FileEdit -> foldFileEdits(event)
            is InboundEvent.Message -> foldMessage(event)
            is InboundEvent.StreamEnd -> endStream(event)
            is InboundEvent.TurnEnd -> endTurn(event)
            else -> Unit
        }
        return snapshot()
    }

    /**
     * 本地停止指定 turn 的流式视觉状态，但不把它伪装成服务端已经完成。
     *
     * Stop 点击后 Gateway 仍可能需要一段时间才发出 `goal_status:idle` 或 `turn_end`。UI 不应在
     * 这段确认窗口继续展示 reasoning/tool loading，因此这里立即关闭对应临时消息的流式标记并
     * 释放增量缓冲身份。刻意不写入 [completedTurns]：如果停止请求失败，后续服务端增量仍然可以
     * 继续进入同一 turn；真正禁止迟到事件只能由服务端终态事件或 canonical 快照决定。
     */
    fun finishTurnLocally(turnId: String?) {
        val completedAt = now()
        messages.replaceAll { message ->
            if (turnId == null || message.turnId == turnId) {
                message.copy(
                    isStreaming = false,
                    reasoningStreaming = false,
                    completedAt = message.completedAt ?: completedAt,
                )
            } else {
                message
            }
        }
        if (turnId == null) {
            activeMessageByKey.clear()
            lastSequenceByKey.clear()
        } else {
            activeMessageByKey.keys.removeAll { key -> key.startsWith("turn:$turnId") }
            lastSequenceByKey.keys.removeAll { key -> key.startsWith("turn:$turnId") }
        }
    }

    private fun appendDelta(
        turnId: String?,
        streamId: String?,
        text: String,
        reasoning: Boolean,
        phase: String?,
        sequence: Int?,
    ) {
        if (turnId != null && (turnId in completedTurns || turnId in mediaCompletedTurns)) return
        val key = streamKey(turnId, streamId)
        if (!acceptSequence(key, sequence)) return
        updateOrCreate(turnId, streamId, phase, sequence) { current ->
            if (reasoning) {
                current.copy(
                    reasoning = current.reasoning.orEmpty() + text,
                    reasoningStreaming = true,
                )
            } else {
                current.copy(content = current.content + text, isStreaming = true)
            }
        }
    }

    private fun foldMessage(event: InboundEvent.Message) {
        val turnId = event.turnId
        if (turnId != null && turnId in completedTurns) return
        // 实时流与历史事件投影共享同一工具活动边界：progress、tool_hint 以及携带 toolEvents 的事件
        // 都应折叠成 trace 活动行，而不是作为空正文 assistant 正文行输出。
        val isProgress = event.kind == "progress" || event.kind == "tool_hint" || !event.toolEvents.isNullOrEmpty()
        val existingIndex = findTurnMessageIndex(turnId, preferTrace = isProgress)
        val base = if (existingIndex >= 0) {
            messages[existingIndex]
        } else {
            newAssistant(turnId, event.turnPhase, event.turnSeq, trace = isProgress)
        }
        val foldedTools = mergeToolEvents(base.toolEvents.orEmpty(), event.toolEvents.orEmpty())
        val media =
            event.media?.map { url ->
                UiMediaAttachment(kind = inferTimelineMediaKind(url = url), url = url)
            }
        val descriptors = event.mediaUrls?.map { descriptor ->
            UiMediaAttachment(
                kind = descriptor.kind,
                url = descriptor.url,
                name = descriptor.name,
                mime = descriptor.mime,
                size = descriptor.size,
                document = descriptor.document,
            )
        }
        val completed = base.copy(
            content = event.text,
            kind = if (isProgress) "trace" else event.kind,
            isStreaming = false,
            toolEvents = foldedTools.ifEmpty { null },
            latencyMs = event.latencyMs,
            source = event.source,
            media = descriptors ?: media,
            // 保留旧 UiImage 投影，确保旧的时间线渲染和缓存仍可读取名称与 URL。
            images = event.mediaUrls?.map { UiImage(it.url, it.name) },
            completedAt = now(),
            turnId = turnId ?: base.turnId,
            turnPhase = event.turnPhase ?: if (isProgress) "activity" else "answer",
            turnSeq = event.turnSeq ?: base.turnSeq,
        )
        if (existingIndex >= 0) messages[existingIndex] = completed else messages += completed
        turnId?.let { id ->
            activeMessageByKey.entries.removeAll { it.value == completed.id && it.key.startsWith("turn:$id") }
            if (!event.media.isNullOrEmpty() || !event.mediaUrls.isNullOrEmpty()) mediaCompletedTurns += id
        }
    }

    private fun foldFileEdits(event: InboundEvent.FileEdit) {
        if (event.turnId != null && event.turnId in completedTurns) return
        val index = findTurnMessageIndex(event.turnId, preferTrace = true)
        val base = if (index >= 0) messages[index] else newAssistant(
            event.turnId,
            event.turnPhase ?: "activity",
            event.turnSeq,
            trace = true,
        )
        val updated = base.copy(
            kind = "trace",
            turnPhase = event.turnPhase ?: "activity",
            fileEdits = mergeFileEdits(base.fileEdits.orEmpty(), event.edits),
        )
        if (index >= 0) messages[index] = updated else messages += updated
    }

    private fun endStream(event: InboundEvent.StreamEnd) {
        if (event.turnId != null && event.turnId in completedTurns) return
        val key = streamKey(event.turnId, event.streamId)
        val id = activeMessageByKey[key] ?: return
        val index = messages.indexOfFirst { it.id == id }
        if (index < 0) return
        val keepOpen = shouldKeepAnswerStream(event.resuming, event.mergeNext)
        messages[index] = messages[index].finishAnswerStream(event.text, keepOpen, now())
        if (!keepOpen) activeMessageByKey.remove(key)
    }

    private fun endTurn(event: InboundEvent.TurnEnd) {
        val turnId = event.turnId
        if (turnId != null) {
            completedTurns += turnId
            mediaCompletedTurns -= turnId
        }
        finishTurnLocally(turnId)
        val completedAt = now()
        messages.replaceAll { message ->
            if (turnId == null || message.turnId == turnId) {
                message.completeProjectedTurn(event.latencyMs, completedAt)
            } else {
                message
            }
        }
        messages.removeAll { message ->
            (turnId == null || message.turnId == turnId) &&
                message.content.isBlank() &&
                message.toolEvents.isNullOrEmpty() &&
                message.fileEdits.isNullOrEmpty() &&
                message.media.isNullOrEmpty() &&
                message.images.isNullOrEmpty()
        }
    }

    private fun updateActive(
        turnId: String?,
        streamId: String?,
        update: (UiMessage) -> UiMessage,
    ) {
        val id = activeMessageByKey[streamKey(turnId, streamId)] ?: return
        val index = messages.indexOfFirst { it.id == id }
        if (index >= 0) messages[index] = update(messages[index])
    }

    private fun updateOrCreate(
        turnId: String?,
        streamId: String?,
        phase: String?,
        sequence: Int?,
        update: (UiMessage) -> UiMessage,
    ) {
        val key = streamKey(turnId, streamId)
        val existingId = activeMessageByKey[key]
        val index = existingId?.let { id -> messages.indexOfFirst { it.id == id } } ?: -1
        if (index >= 0) {
            messages[index] = update(messages[index])
        } else {
            val created = update(newAssistant(turnId, phase, sequence))
            messages += created
            activeMessageByKey[key] = created.id
        }
    }

    /**
     * 旧协议没有 turn_seq 时保持兼容，不做猜测性去重；新协议只接受严格递增的序号。
     * 水位与 [streamKey] 共用身份规则，避免用另一套 key 导致 reasoning/content 分叉失效。
     */
    private fun acceptSequence(key: String, sequence: Int?): Boolean {
        if (sequence == null) return true
        val previous = lastSequenceByKey[key]
        if (previous != null && sequence <= previous) return false
        lastSequenceByKey[key] = sequence
        return true
    }

    private fun findTurnMessageIndex(turnId: String?, preferTrace: Boolean): Int {
        if (turnId == null) return -1
        val preferred = messages.indexOfLast {
            it.turnId == turnId && ((it.kind == "trace") == preferTrace)
        }
        return if (preferred >= 0) preferred else messages.indexOfLast { it.turnId == turnId }
    }

    private fun newAssistant(
        turnId: String?,
        phase: String?,
        sequence: Int?,
        trace: Boolean = false,
    ): UiMessage = UiMessage(
        id = "stream:${newId()}",
        role = "assistant",
        content = "",
        kind = if (trace) "trace" else null,
        isStreaming = true,
        createdAt = now(),
        turnId = turnId,
        turnPhase = phase ?: if (trace) "activity" else null,
        turnSeq = sequence,
    )

    private fun mergeToolEvents(
        existing: List<ToolProgressEvent>,
        incoming: List<ToolProgressEvent>,
    ): List<ToolProgressEvent> {
        val merged = existing.toMutableList()
        incoming.forEach { event ->
            val index = merged.indexOfFirst { current ->
                event.callId != null && current.callId == event.callId ||
                    event.callId == null && current.callId == null && current.name == event.name
            }
            if (index >= 0) {
                val previous = merged[index]
                // 结束回执可省略名称和参数；保留开始事件的描述，避免同一行在完成时丢失目标。
                merged[index] = event.copy(
                    name = event.name ?: previous.name,
                    arguments = event.arguments ?: previous.arguments,
                    function = event.function ?: previous.function,
                    batchId = event.batchId ?: previous.batchId,
                )
            } else merged += event
        }
        return merged
    }

    private fun streamKey(turnId: String?, streamId: String?): String = when {
        turnId != null && streamId != null -> "turn:$turnId:stream:$streamId"
        turnId != null -> "turn:$turnId"
        streamId != null -> "stream:$streamId"
        else -> "unscoped"
    }

}

/** 网关仅在两个续写标志均为真时保留当前回答片段；历史和实时入口使用同一条件。 */
internal fun shouldKeepAnswerStream(resuming: Boolean?, mergeNext: Boolean?): Boolean =
    resuming == true && mergeNext == true

/** 结束帧的缺省正文保留增量，显式空正文同样属于服务端的完整替换。 */
internal fun UiMessage.finishAnswerStream(
    text: String?,
    keepOpen: Boolean,
    endedAt: Long?,
): UiMessage = copy(
    content = text ?: content,
    isStreaming = keepOpen,
    completedAt = endedAt.takeUnless { keepOpen },
)

/** 回合级完成状态只应用于助手投影，用户行不继承回复耗时。 */
internal fun UiMessage.completeProjectedTurn(latency: Long?, endedAt: Long?): UiMessage = copy(
    isStreaming = false,
    reasoningStreaming = false,
    latencyMs = latency ?: latencyMs,
    completedAt = endedAt ?: completedAt,
    turnPhase = "complete",
)

/** 同一次工具调用可改多个路径；已知路径可替换该调用尚未解析路径的占位记录。 */
internal fun mergeFileEdits(existing: List<UiFileEdit>, incoming: List<UiFileEdit>): List<UiFileEdit> =
    existing.toMutableList().apply {
        incoming.forEach { edit ->
            val sameFile = indexOfFirst { current ->
                current.callId == edit.callId && current.tool == edit.tool && current.path == edit.path
            }
            val index = if (sameFile >= 0 || edit.path.isBlank()) {
                sameFile
            } else {
                indexOfFirst { current ->
                    current.callId == edit.callId && current.tool == edit.tool &&
                        current.path.isBlank() && current.pending == true
                }
            }
            if (index >= 0) set(index, edit) else add(edit)
        }
    }
