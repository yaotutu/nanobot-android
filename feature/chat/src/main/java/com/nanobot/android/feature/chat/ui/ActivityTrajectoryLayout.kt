package com.nanobot.android.feature.chat.ui

import com.nanobot.android.core.model.ToolProgressEvent
import com.nanobot.android.core.model.SubagentActivityStatus
import com.nanobot.android.core.model.UiFileEdit
import com.nanobot.android.core.model.UiMessage
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal sealed interface TrajectoryEntry {
    data class Reasoning(val text: String) : TrajectoryEntry
    data class Tool(
        val event: ToolProgressEvent,
        val elapsedMs: Long?,
        val followUp: ToolProgressEvent? = null,
    ) : TrajectoryEntry {
        // 回执决定状态，启动调用继续提供命令正文、稳定行 ID 和时间线位置。
        val statusEvent: ToolProgressEvent get() = followUp ?: event
    }
    data class File(val edit: UiFileEdit, val netUnavailable: Boolean = false) : TrajectoryEntry
    data class Note(val text: String) : TrajectoryEntry
    data class CommandChecks(val event: ToolProgressEvent, val count: Int) : TrajectoryEntry
}

internal enum class TrajectoryOutcome { Open, Settled, Stopped, Error }

internal data class TrajectoryRail(
    val id: String,
    val lane: Int,
    val firstRow: Int,
    val lastRow: Int,
    val merges: Boolean,
    val inherited: Boolean = false,
    val mergeAtNode: Boolean = false,
    val syncAtNode: Boolean = false,
    val outcome: TrajectoryOutcome = TrajectoryOutcome.Settled,
) {
    // 整条分支共用一个进度。每行只画属于自己的区间，上下两段不会同时从中间长出。
    fun rowProgress(branchProgress: Float, row: Int): Float =
        (branchProgress * (lastRow - firstRow + 1) - (row - firstRow)).coerceIn(0f, 1f)
}

private fun ToolProgressEvent.argumentsObject(): JsonObject? {
    val raw = (function as? JsonObject)?.get("arguments") ?: arguments
    return when (raw) {
        is JsonObject -> raw
        is JsonPrimitive -> if (raw.isString) runCatching { Json.parseToJsonElement(raw.content) as? JsonObject }
            .getOrNull() else null
        else -> null
    }
}

internal fun ToolProgressEvent.argumentText(key: String): String? =
    (argumentsObject()?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

internal val ToolProgressEvent.checksSubagent: Boolean
    get() = activityName() == "subagent" && argumentText("action") == "check"

// Gateway 的后台创建回执有固定首句。严格匹配首句，避免把正文中的 ID 当成任务引用。
private val StartedSubagent = Regex("""^Subagent \[.*?] started \(id: ([^ )]+)\)\.""")
// 只匹配 Gateway 追加的固定尾部，命令输出里相似的文字不能改变归并目标。
private val RunningExec = Regex(
    """(?:^|\n)Process (?:running|stopping)\. session_id: ([a-f0-9]{12})\n""" +
        """(?:Output silent for \d+(?:\.\d+)?s; no stdout/stderr bytes observed\. This does not establish a stall\.\n)?""" +
        """Runtime remaining: (?:unlimited|\d+(?:\.\d+)?s)\nElapsed: \d+(?:\.\d+)?s\nInitial wait ended; session remains active\.$""",
)

internal fun ToolProgressEvent.subagentTaskId(): String? =
    StartedSubagent.find(resultString())?.groupValues?.get(1) ?: argumentText("task_id")

private fun ToolProgressEvent.resultString(): String =
    (result as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

internal fun ToolProgressEvent.spawnedExecId(): String? {
    val result = resultString().takeLast(16_384)
    if (activityName() != "exec" || !result.endsWith("Initial wait ended; session remains active.")) return null
    return RunningExec.find(result)?.groupValues?.get(1)
}

private fun ToolProgressEvent.passiveExecFollowUpId(): String? {
    if (activityName() != "exec_session") return null
    val args = argumentsObject() ?: return null
    if (args["input"] != null && args["input"] != JsonNull) return null
    if (args["close_stdin"] == JsonPrimitive(true) || args["terminate"] == JsonPrimitive(true)) return null
    return (args["session_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)
}

/** 五条以上连续查询折为一个计数行；已有会话支线时，较新的观测覆盖中间的查询。 */
internal fun foldPassiveExecChecks(entries: List<TrajectoryEntry>): List<TrajectoryEntry> {
    val lastBySession = mutableMapOf<String, Int>()
    entries.forEachIndexed { index, entry ->
        (entry as? TrajectoryEntry.Tool)?.event?.passiveExecFollowUpId()?.let { lastBySession[it] = index }
    }
    fun routineCheck(entry: TrajectoryEntry?): Pair<String, ToolProgressEvent>? {
        val event = (entry as? TrajectoryEntry.Tool)?.event ?: return null
        val id = event.passiveExecFollowUpId() ?: return null
        if (event.phase != "end" || event.argumentText("wait_for") != null) return null
        val observation = event.terminalObservation()
        return if (observation.runningSessionId == id && observation.issue == null) id to event else null
    }
    val knownSessions = mutableSetOf<String>()
    return buildList {
        var index = 0
        while (index < entries.size) {
            val row = entries[index]
            (row as? TrajectoryEntry.Tool)?.event?.spawnedExecId()?.let(knownSessions::add)
            val check = routineCheck(row)
            if (check == null) {
                add(row)
                index++
                continue
            }
            val (id, event) = check
            var end = index + 1
            while (routineCheck(entries.getOrNull(end))?.first == id) end++
            if (id in knownSessions && (lastBySession[id] ?: index) >= end) {
                // 保留后续观测作为会话的可见结果，不让查询轮询增加轨迹节点。
                index = end
            } else if (end - index >= 5) {
                add(TrajectoryEntry.CommandChecks(event, end - index))
                index = end
            } else {
                addAll(entries.subList(index, end))
                index = end
            }
        }
    }
}

/** 对齐 WebUI：只合并紧邻启动行、且是该会话最后一条被动跟进的等待。 */
internal fun foldAdjacentExec(entries: List<TrajectoryEntry>): List<TrajectoryEntry> {
    val lastPassive = mutableMapOf<String, Int>()
    entries.forEachIndexed { index, row ->
        (row as? TrajectoryEntry.Tool)?.event?.passiveExecFollowUpId()?.let { lastPassive[it] = index }
    }
    return buildList {
        var index = 0
        while (index < entries.size) {
            val row = entries[index]
            val next = entries.getOrNull(index + 1) as? TrajectoryEntry.Tool
            val spawned = (row as? TrajectoryEntry.Tool)?.event?.spawnedExecId()
            if (row is TrajectoryEntry.Tool && spawned != null && next != null &&
                lastPassive[spawned] == index + 1
            ) {
                add(row.copy(followUp = next.event))
                index += 2
            } else {
                add(row)
                index += 1
            }
        }
    }
}

// 停止时 Gateway 可能只回传 phase=error 与标准取消回执，没有单独的 turn_stopped 行。
internal val ToolProgressEvent.wasCancelled: Boolean
    get() = phase?.lowercase() in setOf("cancelled", "canceled", "stopped") ||
        (error as? JsonPrimitive)?.contentOrNull?.trim()?.trimEnd('.') == "Tool execution cancelled"

internal val ToolProgressEvent.startsSubagent: Boolean
    get() = activityName() == "spawn" || activityName() == "subagent" && argumentText("action") == "create"

private fun UiFileEdit.fileIdentity(): String = absolutePath?.takeIf(String::isNotBlank)
    ?: path.takeIf(String::isNotBlank) ?: callId

/** 同一路径只显示一行；缺少整轮净 Diff 的旧记录不能拿单次增删伪装成整轮结果。 */
private fun summarizeTrajectoryFiles(history: List<UiFileEdit>): TrajectoryEntry.File? {
    val first = history.first()
    val last = history.last()
    val successes = history.filter { it.status == "done" || it.status == "success" }
    val success = successes.lastOrNull()
    val net = success?.turnDiff
    val unavailable = net == null && successes.size > 1
    val fallback = if (unavailable) null else success ?: last
    val edit = last.copy(
        callId = first.callId,
        added = net?.added ?: fallback?.added ?: 0,
        deleted = net?.deleted ?: fallback?.deleted ?: 0,
        diff = if (net != null) net.diff else fallback?.diff,
        binary = if (net != null) false else (success ?: last).binary,
    )
    val noNetChanges = success != null && !unavailable && edit.binary != true &&
        edit.added == 0 && edit.deleted == 0 && edit.diff == null && history.size > 1
    return if (noNetChanges) null else TrajectoryEntry.File(edit, unavailable)
}

/** 按事件首次出现的位置排轨迹，结束回执更新原行，文件修改保留在收到投影的位置。 */
internal fun orderedTrajectory(messages: List<UiMessage>, record: ActivityPresentation): List<TrajectoryEntry> {
    val tools = record.tools.iterator()
    // 历史投影中的 start/end 保留 Gateway 事件时间。只有两端齐全才显示子代理用时。
    val callTimes = messages.flatMap { message ->
        message.toolEvents.orEmpty().mapNotNull { event -> event.callId?.let { it to (event.phase to message.createdAt) } }
    }.groupBy({ it.first }, { it.second })
    val edits = record.fileEdits.associateBy { it.callId to it.path }
    val fileCallIds = edits.keys.mapTo(mutableSetOf()) { it.first }
    val seenCalls = mutableSetOf<String>()
    val fileSummaries = record.fileEdits.groupBy { it.fileIdentity() }
        .mapValues { (_, events) -> summarizeTrajectoryFiles(events) }
    val seenFiles = mutableSetOf<String>()
    val seenReasoning = mutableSetOf<String>()
    val rows = buildList {
        for (message in messages) {
            message.reasoning?.trim()?.takeIf(String::isNotEmpty)?.let { text ->
                if (seenReasoning.add(text)) add(TrajectoryEntry.Reasoning(text))
            }
            for ((index, event) in message.toolEvents.orEmpty().withIndex()) {
                val key = event.callId?.takeIf(String::isNotBlank) ?: "${message.id}:$index"
                if (seenCalls.add(key) && tools.hasNext()) {
                    val times = callTimes[key].orEmpty()
                    val start = times.firstOrNull { it.first == "start" }?.second
                    val end = times.lastOrNull { it.first in setOf("end", "error") }?.second
                    val elapsed = if (start != null && end != null && start > 0 && end > start) end - start else null
                    val tool = tools.next()
                    // 同一次修改已由文件行承载；只有缺少结构化文件回执时才保留通用工具行。
                    if (tool.callId !in fileCallIds) add(TrajectoryEntry.Tool(tool, elapsed))
                }
            }
            for (edit in message.fileEdits.orEmpty()) {
                val key = edit.fileIdentity()
                if (seenFiles.add(key)) fileSummaries[key]?.let { add(it) }
            }
        }
        record.notes.forEach { add(TrajectoryEntry.Note(it)) }
        record.legacyToolResults.forEach { add(TrajectoryEntry.Note(it)) }
    }
    return foldPassiveExecChecks(foldAdjacentExec(rows))
}

internal data class TrajectoryGeometry(val nodeLane: Int, val rails: List<TrajectoryRail>, val mergeLane: Int?)

/** 创建子代理分出支线，查看任务结果时把支线接回主线。 */
internal fun trajectoryGeometry(
    entries: List<TrajectoryEntry>,
    active: Boolean = false,
    stopped: Boolean = false,
    subagentActivity: Map<String, SubagentActivityStatus> = emptyMap(),
): List<TrajectoryGeometry> {
    val branches = mutableListOf<TrajectoryRail>()
    val scheduledNodes = mutableMapOf<Int, Int>()
    val mergeNodes = mutableMapOf<Int, Int>()
    val openSubagents = mutableMapOf<Int, Pair<String?, String?>>()
    val openExec = mutableMapOf<String, Int>()
    val calls = entries.mapIndexedNotNull { index, entry ->
        // 已合并的顺序等待沿主线显示，不能再作为异步命令分出一条支线。
        (entry as? TrajectoryEntry.Tool)?.takeIf { it.followUp == null }?.event?.let { index to it }
    }
    for ((index, event) in calls) {
        val name = event.activityName()
        val result = event.resultString()
        val execId = event.spawnedExecId()
        if (execId != null && (active || stopped || calls.any { (otherIndex, other) ->
                otherIndex > index && other.passiveExecFollowUpId() == execId
            })) {
            scheduledNodes[index] = branches.size
            openExec[execId] = branches.size
            branches.add(TrajectoryRail(
                "exec:${event.callId ?: index}", branches.size, index, entries.lastIndex, false,
                outcome = if (stopped) TrajectoryOutcome.Stopped else if (active) TrajectoryOutcome.Open else TrajectoryOutcome.Settled,
            ))
        } else if (name == "exec_session" && (event.wasCancelled || event.terminalObservation().terminal ||
            event.phase.isFailurePhase())) {
            val lane = openExec.remove(event.argumentText("session_id"))
            if (lane != null) {
                val outcome = when {
                    event.wasCancelled || event.argumentText("terminate") == "true" -> TrajectoryOutcome.Stopped
                    event.error != null || event.phase.isFailurePhase() || event.terminalObservation().failed -> TrajectoryOutcome.Error
                    else -> TrajectoryOutcome.Settled
                }
                branches[lane] = branches[lane].copy(
                    lastRow = index, merges = outcome != TrajectoryOutcome.Stopped, mergeAtNode = true, outcome = outcome,
                )
                if (outcome != TrajectoryOutcome.Stopped) mergeNodes[index] = lane
            }
        } else if (name == "exec_session" && active && event.phase.isRunningPhase() &&
            event.passiveExecFollowUpId() !in openExec) {
            // 前一活动段启动的会话在当前段继续等待时，从上方绘制继承的活跃虚线。
            scheduledNodes[index] = branches.size
            branches.add(TrajectoryRail(
                "exec-incoming:${event.callId ?: index}", branches.size, 0, index, merges = false,
                inherited = true, outcome = TrajectoryOutcome.Open,
            ))
        } else if (event.startsSubagent && event.error == null && !event.phase.isFailurePhase()) {
            scheduledNodes[index] = branches.size
            val taskId = event.subagentTaskId()
            openSubagents[branches.size] = event.argumentText("label") to taskId
            // 创建回执只代表任务已接受。缺少明确的任务结束关联时，保持开放的支线尾部。
            branches.add(TrajectoryRail(
                "subagent:${event.callId ?: index}", branches.size, index, entries.lastIndex, false,
                outcome = when {
                    stopped -> TrajectoryOutcome.Stopped
                    subagentActivity[taskId]?.state in setOf("cancelled", "interrupted") -> TrajectoryOutcome.Stopped
                    subagentActivity[taskId]?.state == "error" -> TrajectoryOutcome.Error
                    subagentActivity[taskId]?.state in setOf("running", "queued", "stopping") -> TrajectoryOutcome.Open
                    subagentActivity[taskId]?.state in setOf("done", "incomplete") -> TrajectoryOutcome.Settled
                    active && (event.argumentText("wait") != "true" || event.phase.isRunningPhase()) -> TrajectoryOutcome.Open
                    else -> TrajectoryOutcome.Settled
                },
            ))
        } else if (name == "subagent" && event.argumentText("action") == "send") {
            val taskId = event.argumentText("task_id")
            val lane = openSubagents.entries.singleOrNull { taskId != null && it.value.second == taskId }?.key
            if (lane != null) {
                // 向已启动的任务发送消息时，只画主线到该任务支线的短连接，原任务继续运行。
                branches.add(TrajectoryRail(
                    "subagent-sync:${event.callId ?: index}", lane, index, index, false, syncAtNode = true,
                ))
            }
        } else if (event.checksSubagent || name == "subagent" && event.argumentText("action") == "cancel") {
            val label = event.argumentText("label")
            val taskId = event.argumentText("task_id")
            val cancelled = event.argumentText("action") == "cancel"
            val matching = if (taskId != null) {
                openSubagents.entries.singleOrNull { it.value.second == taskId }?.key
            } else if (label != null) {
                openSubagents.entries.singleOrNull { it.value.first == label }?.key
            } else {
                openSubagents.keys.singleOrNull()
            }
            val outcome = if (cancelled && event.error == null && !event.phase.isFailurePhase())
                TrajectoryOutcome.Stopped else if (event.error != null || event.phase.isFailurePhase())
                TrajectoryOutcome.Error else TrajectoryOutcome.Settled
            if (matching != null) {
                openSubagents.remove(matching)
                branches[matching] = branches[matching].copy(
                    lastRow = index, merges = outcome != TrajectoryOutcome.Stopped, mergeAtNode = true, outcome = outcome,
                )
                if (!cancelled) mergeNodes[index] = matching
            } else if (!cancelled) {
                // 当前回合没有可关联的创建事件时，从顶部继承虚线，绝不伪造一次创建。
                val lane = branches.size
                branches.add(TrajectoryRail(
                    "subagent-incoming:${event.callId ?: index}", lane, 0, index,
                    merges = true, inherited = true, mergeAtNode = true, outcome = outcome,
                ))
                mergeNodes[index] = lane
            }
        }
    }
    // 相同 batch_id 只在连续、且不另有会话关系的事件间共享分叉。
    val batches = mutableListOf<MutableList<Pair<Int, ToolProgressEvent>>>()
    for ((index, event) in calls) {
        val batch = event.batchId?.takeIf(String::isNotBlank) ?: continue
        if (event.activityName() == "subagent" || event.startsSubagent ||
            event.spawnedExecId() != null || event.passiveExecFollowUpId() != null) continue
        val previous = batches.lastOrNull()?.lastOrNull()
        if (previous?.first == index - 1 && previous.second.batchId == batch) {
            batches.last().add(index to event)
        } else {
            batches.add(mutableListOf(index to event))
        }
    }
    for (batch in batches.filter { it.size > 1 }) {
        batch.forEach { (index, event) ->
            scheduledNodes[index] = branches.size
            // 在收到该调用的结果前，支线只长到自己的节点；并行兄弟独立结算。
            val running = event.phase.isRunningPhase()
            val outcome = when {
                event.wasCancelled || stopped && running ->
                    TrajectoryOutcome.Stopped
                event.error != null || event.phase.isFailurePhase() || event.terminalObservation().failed -> TrajectoryOutcome.Error
                active && running -> TrajectoryOutcome.Open
                else -> TrajectoryOutcome.Settled
            }
            val merges = outcome == TrajectoryOutcome.Settled || outcome == TrajectoryOutcome.Error
            branches.add(TrajectoryRail(
                "parallel:${event.batchId}:${event.callId ?: index}",
                branches.size, batch.first().first, if (merges) batch.last().first else index, merges,
                outcome = outcome,
            ))
        }
    }
    return entries.indices.map { index ->
        TrajectoryGeometry(
            nodeLane = scheduledNodes[index] ?: -1,
            rails = branches.filter { index in it.firstRow..it.lastRow },
            mergeLane = mergeNodes[index],
        )
    }
}


// 优先使用回执内的稳定标识，文件更新与流式工具结束不会重新创建同一行。
internal fun trajectoryRowKey(index: Int, entry: TrajectoryEntry): String = when (entry) {
    is TrajectoryEntry.Tool -> entry.event.callId?.takeIf(String::isNotBlank)?.let { "tool:$it" } ?: "event:$index"
    is TrajectoryEntry.File -> "file:${entry.edit.fileIdentity()}"
    is TrajectoryEntry.CommandChecks -> "checks:${entry.event.callId ?: index}"
    else -> "event:$index"
}

/** 首次展开弹窗时的主干扫屏总时长，按行数在 320ms..520ms 之间自适应（对齐 WebUI #7144）。 */
internal fun initialSweepDurationMs(rowCount: Int): Int = (280 + rowCount * 20).coerceIn(320, 520)

/** 增量追加行或延续开放支线时的平滑生长时长，控制在 260ms..390ms 之间。 */
internal fun incrementalGrowthDurationMs(deltaRows: Int): Int = (240 + deltaRows.coerceAtLeast(1) * 50).coerceIn(260, 390)

/** 首次扫屏时按行位置换算错峰起点，保证主干扫过每一行后分支与节点依次显现。 */
internal fun initialRowSweepDelayMs(index: Int, rowCount: Int): Int {
    if (rowCount <= 1) return 0
    val clamped = index.coerceIn(0, rowCount - 1)
    return ((clamped.toFloat() / (rowCount - 1)) * (initialSweepDurationMs(rowCount) * 0.68f)).roundToInt()
}

/**
 * 已提交轨迹动效的锁存快照。
 *
 * 实时流式刷新只为新出现的行、新分叉或刚转为汇合的支线编排入场，
 * 已经入场的节点与文案继续沿用各自锁存的延迟，避免重复播放动画。
 */
internal data class TrajectoryChoreographySnapshot(
    val seenRowIds: Set<String> = emptySet(),
    val nodeDelays: Map<String, Int> = emptyMap(),
    val textDelays: Map<String, Int> = emptyMap(),
    val openBranches: Set<String> = emptySet(),
    val seenBranches: Set<String> = emptySet(),
    val branchForkDelays: Map<String, Int> = emptyMap(),
)

/** 单次构建输出的因果错峰时间表，供弹窗动画控制器与画布消费。 */
internal data class TrajectoryMotionSchedule(
    val stemDurationMs: Int,
    val rowTextDelays: Map<String, Int>,
    val rowNodeDelays: Map<String, Int>,
    val branchForkDelays: Map<String, Int>,
    val branchMergeDelays: Map<String, Int>,
    val branchExtendDelays: Map<String, Int>,
    val shimmerDelays: Map<String, Int>,
)

/**
 * 计算轨迹生长的因果错峰时间表。
 *
 * - 首次打开按主干扫屏进度均匀错开分支与节点，并在 320ms..520ms 内完成整体铺开。
 * - 增量更新时，多条新分叉由内向外间隔 50ms 依次岔出，多条支线同时汇合时由外向内间隔 55ms 依次收拢，
 *   节点与行文案分别滞后于对应路径，形成先长线、再绽放节点、最后显现文案的阅读节奏。
 */
internal fun computeTrajectoryMotionSchedule(
    entries: List<TrajectoryEntry>,
    geometry: List<TrajectoryGeometry>,
    previous: TrajectoryChoreographySnapshot?,
): Pair<TrajectoryMotionSchedule, TrajectoryChoreographySnapshot> {
    val rowCount = entries.size
    val rowKeys = entries.mapIndexed { index, entry -> trajectoryRowKey(index, entry) }
    val branches = geometry.flatMap { it.rails }.distinctBy { it.id }
    val isInitial = previous == null

    val hasNewMainRow = !isInitial && entries.indices.any { index ->
        geometry[index].nodeLane < 0 && rowKeys[index] !in previous!!.seenRowIds
    }
    val newForkLanes = if (isInitial) emptyList() else {
        branches.filter { it.id !in previous!!.seenBranches && !it.syncAtNode && !it.inherited }
            .map { it.lane }.distinct().sorted()
    }
    val settlingLanes = if (isInitial) emptyList() else {
        branches.filter { it.id in previous!!.openBranches && it.merges }.map { it.lane }
    }
    val maxSettlingLane = if (settlingLanes.size >= 2) settlingLanes.max() else -1

    val branchForkDelays = mutableMapOf<String, Int>()
    val branchMergeDelays = mutableMapOf<String, Int>()
    val branchExtendDelays = mutableMapOf<String, Int>()
    val shimmerDelays = mutableMapOf<String, Int>()

    for (branch in branches) {
        val forkDelay = when {
            !isInitial && branch.id in previous!!.branchForkDelays -> previous.branchForkDelays.getValue(branch.id)
            branch.inherited -> 0
            isInitial -> {
                val base = initialRowSweepDelayMs(branch.firstRow, rowCount)
                if (branch.syncAtNode) base else base + branch.lane.coerceAtLeast(0) * 35
            }
            branch.syncAtNode -> 20
            else -> {
                val rank = newForkLanes.indexOf(branch.lane).coerceAtLeast(0)
                (if (hasNewMainRow) 45 else 0) + rank * 50
            }
        }
        val mergeDelay = if (maxSettlingLane < 0) 0 else (maxSettlingLane - branch.lane).coerceAtLeast(0) * 55
        val extendDelay = ((branch.lane + 1) * 34).coerceAtMost(96)
        branchForkDelays[branch.id] = forkDelay
        branchMergeDelays[branch.id] = mergeDelay
        branchExtendDelays[branch.id] = extendDelay
        shimmerDelays[branch.id] = if (branch.inherited) 0 else forkDelay + 260
    }

    val rowNodeDelays = mutableMapOf<String, Int>()
    val rowTextDelays = mutableMapOf<String, Int>()
    var newMainCursor = 0
    var newTextCursor = 0

    for (index in entries.indices) {
        val rowId = rowKeys[index]
        val track = geometry[index]
        val latchedNode = previous?.nodeDelays?.get(rowId)
        rowNodeDelays[rowId] = when {
            latchedNode != null -> latchedNode
            isInitial -> initialRowSweepDelayMs(index, rowCount) + if (track.nodeLane >= 0) 115 else 35
            track.mergeLane != null -> {
                val mergeEdge = track.rails.firstOrNull {
                    it.lane == track.mergeLane && it.merges && it.lastRow == index
                }
                (mergeEdge?.let { branchMergeDelays[it.id] } ?: 0) + 165
            }
            track.rails.any { it.syncAtNode && it.firstRow == index } -> 155
            track.nodeLane >= 0 -> {
                val forkEdge = track.rails.firstOrNull { it.lane == track.nodeLane }
                (forkEdge?.let { branchForkDelays[it.id] } ?: 0) + 150
            }
            else -> 115 + (newMainCursor++) * 40
        }

        val latchedText = previous?.textDelays?.get(rowId)
        rowTextDelays[rowId] = when {
            latchedText != null -> latchedText
            isInitial -> (index * 22).coerceAtMost(220)
            else -> {
                val laneOffset = if (track.nodeLane >= 0) 75 + track.nodeLane * 45 else 55
                laneOffset + (newTextCursor++) * 36
            }
        }
    }

    val stemDurationMs = if (isInitial) {
        initialSweepDurationMs(rowCount)
    } else {
        val delta = (rowCount - previous!!.seenRowIds.size).coerceAtLeast(1)
        incrementalGrowthDurationMs(delta)
    }

    val schedule = TrajectoryMotionSchedule(
        stemDurationMs = stemDurationMs,
        rowTextDelays = rowTextDelays,
        rowNodeDelays = rowNodeDelays,
        branchForkDelays = branchForkDelays,
        branchMergeDelays = branchMergeDelays,
        branchExtendDelays = branchExtendDelays,
        shimmerDelays = shimmerDelays,
    )
    val snapshot = TrajectoryChoreographySnapshot(
        seenRowIds = rowKeys.toSet(),
        nodeDelays = rowNodeDelays,
        textDelays = rowTextDelays,
        openBranches = branches.filter {
            !it.syncAtNode && !it.merges && it.outcome == TrajectoryOutcome.Open
        }.mapTo(mutableSetOf()) { it.id },
        seenBranches = branches.mapTo(mutableSetOf()) { it.id },
        branchForkDelays = branchForkDelays,
    )
    return schedule to snapshot
}
