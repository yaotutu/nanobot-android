package com.nanobot.android.feature.chat.ui

import androidx.compose.animation.AnimatedVisibility
import android.animation.ValueAnimator
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlin.math.sin
import kotlinx.coroutines.launch
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlin.math.roundToInt
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.nanobot.android.core.model.ToolProgressEvent
import com.nanobot.android.core.model.SubagentActivityStatus
import kotlinx.coroutines.flow.first
import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.timeline.ChatTimelineItem
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 执行详情只占用弹窗内部滚动区，保留 Gateway 已收到的工具回执与文件修改。 */
@Composable
internal fun AgentActivityRecordDialog(
    item: ChatTimelineItem.AgentActivity,
    onDismiss: () -> Unit,
    onPreview: (String) -> Unit,
    subagentActivity: Map<String, SubagentActivityStatus> = emptyMap(),
) {
    val record = remember(item.messages) { buildActivityPresentation(item.messages) }
    val entries = remember(item.messages, record) { orderedTrajectory(item.messages, record) }
    var observedStop by remember { mutableStateOf(false) }
    SideEffect { if (item.isStopped) observedStop = true }
    val stopped = item.isStopped || !item.isStreaming &&
        (observedStop || record.tools.any { it.wasCancelled })
    val errored = remember(record, entries) {
        record.failed || entries.any { entry ->
            when (entry) {
                is TrajectoryEntry.Tool -> {
                    val terminal = entry.statusEvent
                    terminal.error != null || terminal.phase.isFailurePhase() || terminal.terminalObservation().failed
                }
                is TrajectoryEntry.File -> !entry.edit.error.isNullOrBlank() || entry.edit.status.isFailurePhase()
                else -> false
            }
        }
    }
    val geometry = remember(entries, item.isStreaming, stopped, subagentActivity) {
        trajectoryGeometry(entries, item.isStreaming, stopped, subagentActivity)
    }
    val active = item.isStreaming || geometry.any { line -> line.rails.any { it.outcome == TrajectoryOutcome.Open } }
    // 动画由弹窗持有，而非懒列表行。滚出、滚回或切到文件详情都不会重建原有进度。
    val reveal = rememberTrajectoryReveal(entries, geometry)
    val listState = rememberLazyListState()
    val contentState = rememberSaveableStateHolder()
    var selectedEdit by remember(item.key) { mutableStateOf<TrajectoryEntry.File?>(null) }
    val selected = selectedEdit
    val maxHeight = minOf((LocalConfiguration.current.screenHeightDp * 0.55f).dp, 480.dp)
    // 详情与列表共用一个弹窗。返回仅清除详情选择，保留列表位置和已打开的工具回执。
    val navigateBack = { if (selected != null) selectedEdit = null else onDismiss() }
    AlertDialog(
        onDismissRequest = navigateBack,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (selected == null) {
                    ActivityTrajectoryGlyph(
                        hasBranches = geometry.any { it.rails.isNotEmpty() },
                        hasEdits = entries.any { it is TrajectoryEntry.File },
                        active = active,
                        stopped = stopped,
                        errored = errored,
                        haloColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    )
                }
                Text(stringResource(if (selected == null) R.string.activity_record_title else R.string.activity_file_changes))
            }
        },
        text = {
            if (selected == null) {
                contentState.SaveableStateProvider("trajectory") {
                    AgentActivityRecord(
                        item.isStreaming, active, stopped, record, entries, geometry, reveal, listState, maxHeight, subagentActivity,
                        onFileClick = { selectedEdit = it },
                    )
                }
            } else {
                FileEditDetails(selected.edit, maxHeight, selected.netUnavailable)
            }
        },
        confirmButton = {
            TextButton(onClick = navigateBack) {
                Text(stringResource(if (selected == null) R.string.close else R.string.activity_back_to_record))
            }
        },
        dismissButton = if (selected == null) null else {
            {
                TextButton(onClick = { onPreview(selected.edit.absolutePath ?: selected.edit.path) }) {
                    Text(stringResource(R.string.file_preview))
                }
            }
        },
    )
}

private data class RowReveal(
    val text: State<Float>,
    val node: State<Float>,
    val pulse: State<Float>,
)

private data class TrajectoryReveal(
    val stemFrontier: State<Float>,
    val rows: Map<String, RowReveal>,
    val branchFrontier: Map<String, State<Float>>,
    val joins: Map<String, State<Float>>,
    val shimmerAlpha: Map<String, State<Float>>,
)

private class ChoreographyStateHolder {
    var snapshot: TrajectoryChoreographySnapshot? = null
}

private val TrajectoryEaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * 首次打开按行扫屏错峰生长；实时流式更新时只推进新增主干、支线前沿和合拢段，
 * 已出现节点继续锁存原有节奏，不重复播放入场动画。
 */
@Composable
private fun rememberTrajectoryReveal(
    entries: List<TrajectoryEntry>,
    geometry: List<TrajectoryGeometry>,
): TrajectoryReveal {
    val holder = remember { ChoreographyStateHolder() }
    val (schedule, nextSnapshot) = remember(entries, geometry) {
        computeTrajectoryMotionSchedule(entries, geometry, holder.snapshot)
    }
    val branches = geometry.flatMap { it.rails }.distinctBy { it.id }
    val branchFrontier = mutableMapOf<String, State<Float>>()
    val joins = mutableMapOf<String, State<Float>>()
    val shimmerAlpha = mutableMapOf<String, State<Float>>()
    for (branch in branches) {
        key(branch.id) {
            val span = (branch.lastRow - branch.firstRow + 1).coerceAtLeast(1).toFloat()
            val firstMerged = remember { branch.merges }
            val mergingNow = branch.merges && !firstMerged
            val isFirstSpawn = remember { mutableStateOf(true) }
            var prevSpan by remember { mutableFloatStateOf(span) }
            val forkDelay = remember { schedule.branchForkDelays[branch.id] ?: 0 }
            val mergeDelay = remember(mergingNow) { schedule.branchMergeDelays[branch.id] ?: 0 }
            val extendDelay = schedule.branchExtendDelays[branch.id] ?: 0
            val (frontierDelay, frontierDuration) = when {
                branch.inherited -> 0 to 0
                isFirstSpawn.value -> forkDelay to if (branch.syncAtNode) 340 else 380
                mergingNow -> mergeDelay to if (branch.id.startsWith("parallel:")) 360 else 380
                else -> {
                    val delta = (span - prevSpan).roundToInt().coerceAtLeast(1)
                    extendDelay to incrementalGrowthDurationMs(delta)
                }
            }
            branchFrontier[branch.id] = rememberFrontierProgress(
                target = span,
                delay = frontierDelay,
                duration = frontierDuration,
                initial = if (branch.inherited) span else 0f,
                snap = branch.inherited,
            )
            // 初次打开已完成的历史直接随整体轨迹呈现；实时运行中转为汇合时按外→内错峰画出合拢段。
            if (mergingNow) {
                joins[branch.id] = rememberTraceProgress(
                    delay = mergeDelay,
                    duration = if (branch.id.startsWith("parallel:")) 360 else 380,
                )
            }
            // 运行中的持续流光延迟到分叉完成大部分生长后再淡入，避免与线头光斑重叠。
            val shimmerDelay = remember { schedule.shimmerDelays[branch.id] ?: 260 }
            shimmerAlpha[branch.id] = if (branch.inherited) {
                remember { mutableFloatStateOf(1f) }
            } else {
                rememberTraceProgress(delay = shimmerDelay, duration = 320, initial = 0f)
            }
            SideEffect {
                isFirstSpawn.value = false
                prevSpan = span
            }
        }
    }
    val rows = mutableMapOf<String, RowReveal>()
    entries.forEachIndexed { index, entry ->
        val id = trajectoryRowKey(index, entry)
        key(id) {
            val textDelay = remember { schedule.rowTextDelays[id] ?: 0 }
            val nodeDelay = remember { schedule.rowNodeDelays[id] ?: 0 }
            rows[id] = RowReveal(
                text = rememberTraceProgress(textDelay, 240),
                node = rememberTraceProgress(nodeDelay, 220),
                // 运行态脉冲滞后节点绽放 170ms 接入，避免节点刚出现时脉冲圈突兀闪出。
                pulse = rememberTraceProgress(nodeDelay + 170, 160),
            )
        }
    }
    val stemFrontier = rememberFrontierProgress(
        target = entries.size.toFloat(),
        delay = 0,
        duration = schedule.stemDurationMs,
        initial = 0f,
    )
    SideEffect {
        if (entries.isNotEmpty()) {
            holder.snapshot = nextSnapshot
        }
    }
    return TrajectoryReveal(stemFrontier, rows, branchFrontier, joins, shimmerAlpha)
}

@Composable
private fun rememberTraceProgress(delay: Int, duration: Int, initial: Float = 0f): State<Float> {
    val progress = remember { Animatable(initial) }
    LaunchedEffect(progress) {
        // Animatable 遵循系统动画时长缩放，关闭动画时直接跳到完整轨迹。
        if (!ValueAnimator.areAnimatorsEnabled() || duration <= 0) {
            progress.snapTo(1f)
        } else {
            progress.animateTo(1f, tween(duration, delayMillis = delay, easing = TrajectoryEaseOut))
        }
    }
    return progress.asState()
}

@Composable
private fun rememberFrontierProgress(
    target: Float,
    delay: Int,
    duration: Int,
    initial: Float = 0f,
    snap: Boolean = false,
): State<Float> {
    val progress = remember { Animatable(initial) }
    LaunchedEffect(target) {
        if (snap || !ValueAnimator.areAnimatorsEnabled() || duration <= 0) {
            progress.snapTo(target)
        } else {
            progress.animateTo(target, tween(duration, delayMillis = delay, easing = TrajectoryEaseOut))
        }
    }
    return progress.asState()
}

/** 轨迹只在弹窗内渲染，事件和左侧分支使用同一个滚动容器。 */
@Composable
private fun AgentActivityRecord(
    streaming: Boolean,
    active: Boolean,
    stopped: Boolean,
    record: ActivityPresentation,
    entries: List<TrajectoryEntry>,
    geometry: List<TrajectoryGeometry>,
    reveal: TrajectoryReveal,
    scroll: LazyListState,
    maxHeight: Dp,
    subagentActivity: Map<String, SubagentActivityStatus>,
    onFileClick: (TrajectoryEntry.File) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val commands = remember(entries) {
        entries.filterIsInstance<TrajectoryEntry.Tool>().mapNotNull { entry ->
            val id = entry.event.spawnedExecId() ?: return@mapNotNull null
            val command = entry.event.activityPreview(entry.event.callId.orEmpty()).target ?: return@mapNotNull null
            id to command
        }.toMap()
    }
    val liveMotion = if (active && ValueAnimator.areAnimatorsEnabled()) {
        rememberInfiniteTransition(label = "activity flow").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2050, easing = LinearEasing)), label = "flow phase",
        )
    } else null
    val dragging by scroll.interactionSource.collectIsDraggedAsState()
    var followTail by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(dragging) {
        if (dragging) {
            followTail = false
        } else {
            snapshotFlow { scroll.isScrollInProgress }.first { !it }
            if (!scroll.canScrollForward) followTail = true
        }
    }
    LaunchedEffect(streaming, entries.size, followTail, dragging) {
        if (streaming && followTail && !dragging && entries.isNotEmpty()) {
            scroll.animateScrollToItem(entries.lastIndex)
        }
    }
    Box(Modifier.fillMaxWidth()) {
        LazyColumn(
            state = scroll,
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).padding(end = 13.dp),
        ) {
            items(entries.size, key = { index -> trajectoryRowKey(index, entries[index]) }) { index ->
                val entry = entries[index]
                val event = (entry as? TrajectoryEntry.Tool)?.statusEvent
                val track = geometry[index]
                val rowReveal = reveal.rows.getValue(trajectoryRowKey(index, entry))
                val running = streaming && event != null && event.phase.isRunningPhase() && event.error == null
                val activeRow = running || track.rails.any {
                    it.lane == track.nodeLane && it.outcome == TrajectoryOutcome.Open
                }
                ActivityTrajectoryRow(
                    rowIndex = index,
                    rowReveal = rowReveal.text,
                    nodeReveal = rowReveal.node,
                    pulseReveal = rowReveal.pulse,
                    stemFrontier = reveal.stemFrontier,
                    activeTurn = active,
                    flow = liveMotion,
                    branchFrontier = reveal.branchFrontier,
                    joins = reveal.joins,
                    shimmerAlpha = reveal.shimmerAlpha,
                    stopped = stopped,
                    hasPrevious = index > 0,
                    hasNext = index < entries.lastIndex,
                    lane = track.nodeLane,
                    mergeLane = track.mergeLane,
                    rails = track.rails,
                    hollow = entry is TrajectoryEntry.Reasoning,
                    diamond = entry is TrajectoryEntry.File,
                    running = running,
                    failed = when (entry) {
                        is TrajectoryEntry.File -> !entry.edit.error.isNullOrBlank() || entry.edit.status.isFailurePhase()
                        else -> event != null && (event.error != null || event.phase.isFailurePhase() ||
                            event.terminalObservation().failed)
                    },
                ) {
                    when (entry) {
                        is TrajectoryEntry.Reasoning -> TrajectoryTextRow(entry.text, true,
                            liveMotion.takeIf { streaming && index == entries.lastIndex })
                        is TrajectoryEntry.Note -> TrajectoryTextRow(entry.text, false)
                        is TrajectoryEntry.Tool -> {
                            val observedMs = subagentActivity[entry.event.subagentTaskId()]?.elapsedSeconds
                                ?.let { (it * 1000).toLong() }
                            ToolRecordRow(entry.event, streaming, observedMs ?: entry.elapsedMs,
                                track.mergeLane ?: track.nodeLane, liveMotion.takeIf { activeRow }, entry.followUp,
                                commands[entry.event.argumentText("session_id")])
                        }
                        is TrajectoryEntry.File -> FileEditItem(entry.edit, onClick = { onFileClick(entry) })
                        is TrajectoryEntry.CommandChecks -> ActivityTextRecordRow(
                            title = stringResource(R.string.activity_terminal_checks, entry.count),
                            detail = stringResource(R.string.activity_preview_exec_session),
                        )
                    }
                }
            }
            items(record.cliApps) { app ->
                val title = app.displayName?.takeIf(String::isNotBlank) ?: app.name
                ActivityRecordRow(
                    title = title,
                    detail = app.category ?: stringResource(R.string.activity_cli),
                    icon = {
                        ActivityBrandIcon(
                            logoUrl = app.logoUrl,
                            displayName = title,
                            brandColorHex = app.brandColor,
                            fallbackDrawable = R.drawable.ic_webui_terminal,
                            preferMonogram = true,
                        )
                    },
                )
            }
            items(record.mcpPresets) { preset ->
                val title = preset.displayName?.takeIf(String::isNotBlank) ?: preset.name
                ActivityRecordRow(
                    title = title,
                    detail = preset.status ?: preset.transport ?: stringResource(R.string.activity_mcp),
                    icon = {
                        ActivityBrandIcon(
                            logoUrl = preset.logoUrl,
                            displayName = title,
                            brandColorHex = preset.brandColor,
                            fallbackDrawable = R.drawable.ic_webui_mcp,
                            preferMonogram = false,
                        )
                    },
                )
            }
        }
        // 右侧标记对应事件在全记录中的位置，读取可见范围只触发轨道重绘。
        val scope = rememberCoroutineScope()
        fun seekRail(y: Float, extent: Int) {
            val count = scroll.layoutInfo.totalItemsCount
            if (count == 0 || !scroll.canScrollForward && !scroll.canScrollBackward) return
            val target = ((y / extent.coerceAtLeast(1)) * count).toInt().coerceIn(0, count - 1)
            followTail = target == count - 1
            scope.launch { scroll.scrollToItem(target) }
        }
        Box(Modifier.matchParentSize()) {
            Canvas(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(16.dp)
                    .pointerInput(entries.size) { detectTapGestures { seekRail(it.y, size.height) } }
                    .pointerInput(entries.size) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            seekRail(change.position.y, size.height)
                        }
                    },
            ) {
                val layout = scroll.layoutInfo
                val count = layout.totalItemsCount
                if (!scroll.canScrollForward && !scroll.canScrollBackward || count == 0) return@Canvas
                val x = size.width - 5.dp.toPx()
                val top = 6.dp.toPx()
                val length = (size.height - top * 2f).coerceAtLeast(1f)
                drawLine(colors.outlineVariant, Offset(x, top), Offset(x, top + length), 2.dp.toPx())
                val first = layout.visibleItemsInfo.firstOrNull()?.index ?: return@Canvas
                val last = layout.visibleItemsInfo.lastOrNull()?.index ?: first
                drawLine(colors.outline, Offset(x, top + length * first / count),
                    Offset(x, top + length * (last + 1) / count), 3.dp.toPx())
                entries.forEachIndexed { index, entry ->
                    val y = top + length * (index + 0.5f) / count
                    val color = if (entry is TrajectoryEntry.File || geometry[index].nodeLane >= 0)
                        colors.tertiary else colors.outline
                    drawCircle(color, radius = 2.dp.toPx(), center = Offset(x, y))
                }
            }
        }
    }
}

@Composable
private fun ToolRecordRow(
    tool: ToolProgressEvent, turnRunning: Boolean, elapsedMs: Long?, lane: Int, flow: State<Float>?,
    followUp: ToolProgressEvent?,
    commandOverride: String?,
) {
    val name = tool.activityName()
    val terminal = followUp ?: tool
    val observation = terminal.terminalObservation()
    val failed = terminal.error != null || terminal.phase.isFailurePhase() || observation.failed
    val chip = when (observation.issue) {
        TerminalIssue.NonzeroExit -> stringResource(R.string.activity_terminal_exit, observation.exitCode ?: 1)
        TerminalIssue.RuntimeTimeout -> stringResource(R.string.activity_terminal_timeout)
        TerminalIssue.IdleTimeout -> stringResource(R.string.activity_terminal_idle_timeout)
        TerminalIssue.Terminated -> stringResource(R.string.activity_record_stopped)
        TerminalIssue.WaitTimeout -> stringResource(R.string.activity_terminal_wait_timeout)
        null -> if (followUp != null && failed) stringResource(R.string.activity_command_check_failed) else null
    }
    val status = when {
        chip != null -> chip
        followUp != null && failed -> stringResource(R.string.activity_command_check_failed)
        failed -> stringResource(R.string.activity_record_failed)
        terminal.phase.isActivityWaitingPhase() -> stringResource(R.string.activity_record_waiting)
        terminal.phase.isRunningPhase() && turnRunning -> stringResource(R.string.activity_in_progress)
        else -> stringResource(R.string.activity_completed)
    }
    // 结果按原始类型读取，字符串不额外显示引号，非字符串保留服务端结构。
    val body = observation.output ?: (terminal.error ?: terminal.result).recordText()
    val sources = remember(tool) { tool.searchSources() }
    val preview = tool.activityPreview(tool.callId.orEmpty())
    val subagent = tool.startsSubagent || tool.checksSubagent
    var expanded by rememberSaveable { mutableStateOf(false) }
    // 成功的命令默认只显示目标；点开单行才阅读回执，避免重复状态淹没轨迹。
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp)
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (name.isCommandTool() || name == "exec_session") {
                // 终端使用实际命令及异常状态；未找到启动记录时只显示操作名，不展示 session_id。
                val colors = MaterialTheme.colorScheme
                val ink = if (failed) colors.error else colors.onSurface
                Text(
                    text = if (name.isCommandTool()) "$ ${preview.target ?: name.orEmpty()}"
                        else commandOverride?.let { "$ $it" } ?: stringResource(R.string.activity_preview_exec_session),
                    modifier = Modifier.weight(1f),
                    style = activitySheenStyle(flow, ink),
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (chip != null) {
                    Surface(color = ink.copy(alpha = 0.10f), shape = MaterialTheme.shapes.extraLarge) {
                        Text(chip, Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            color = ink, style = MaterialTheme.typography.labelMedium)
                    }
                }
            } else {
                // 普通工具（读文件、列目录、搜索、网页读取等）对齐 WebUI：由左侧轨迹节点承载图标语义，
                // 行内不重复添加 Material 图标；只有子代理行渲染 WebUI 同款小猫矢量图标并随分支着色。
                if (subagent) {
                    val colors = MaterialTheme.colorScheme
                    val dark = colors.surface.red < 0.5f
                    val stoppedColor = Color(if (dark) 0xFFFBCB89 else 0xFFAD450B)
                    val subagentTint = when {
                        failed -> colors.error
                        terminal.wasCancelled -> stoppedColor
                        else -> trajectoryBranchColor(if (lane >= 0) lane else 0)
                    }
                    val iconAlpha = flow?.let { 0.55f + 0.45f * sin(it.value * Math.PI).toFloat() } ?: 1f
                    Icon(
                        painter = painterResource(R.drawable.ic_nano_subagent),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp).graphicsLayer { alpha = iconAlpha },
                        tint = subagentTint,
                    )
                }
                Text(
                    text = if (subagent) {
                        tool.argumentText("label") ?: name ?: stringResource(R.string.activity_tool)
                    } else {
                        // 查阅和搜索显示用户能识别的动作与目标，低层工具名称仅用于未知工具。
                        val action = when (name) {
                            "read", "read_file", "read_text_file" -> stringResource(R.string.activity_preview_read)
                            "list_dir", "list_directory", "list_files" -> stringResource(R.string.activity_preview_list)
                            "web_search", "x_search" -> stringResource(R.string.activity_preview_search)
                            "web_fetch" -> stringResource(R.string.activity_preview_web_read)
                            else -> null
                        }
                        listOfNotNull(action, preview.target).joinToString(" ")
                            .ifBlank { name ?: stringResource(R.string.activity_tool) }
                    },
                    style = activitySheenStyle(flow, if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface),
                    fontFamily = if (name.isCommandTool()) FontFamily.Monospace else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (tool.startsSubagent && elapsedMs != null) {
                Text(
                    formatMessageLatency(elapsedMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // 搜索结果优先列出干净的来源；终端正文使用等宽容器，其他工具保留原始回执。
        AnimatedVisibility(visible = expanded) {
            Column(Modifier.padding(start = 12.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (sources.isNotEmpty()) {
                    sources.forEach { source ->
                        Column {
                            Text(source.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            Text(source.host, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    Text(status, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!body.isNullOrBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Text(
                                body, modifier = Modifier.padding(8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = if (name.isCommandTool() || name == "exec_session") FontFamily.Monospace else null,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 思考和日志只占一行，保留原文展开入口，避免长说明把工具与图形拆开。 */
@Composable
private fun TrajectoryTextRow(text: String, muted: Boolean, flow: State<Float>? = null) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    // 只有思考文本约定支持 Markdown。普通工具日志保留字面符号，例如路径通配符。
    val displayText = if (muted) inlineMarkdown(text, styled = expanded) else AnnotatedString(text)
    val chevron by animateFloatAsState(if (expanded) 90f else 0f, tween(200), label = "activity detail indicator")
    val color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp)
            .animateContentSize(tween(200)).clickable { expanded = !expanded },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = displayText,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            maxLines = if (expanded) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Ellipsis,
            style = activitySheenStyle(flow.takeUnless { expanded }, color),
        )
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp).rotate(chevron), tint = MaterialTheme.colorScheme.outline)
    }
}

/** 只让当前工具或推理标签有一束轻扫高光，普通文字和已完成行保持稳定。 */
@Composable
private fun activitySheenStyle(flow: State<Float>?, color: Color): androidx.compose.ui.text.TextStyle {
    val style = MaterialTheme.typography.bodyMedium.copy(color = color)
    val phase = flow?.value ?: return style
    val center = -0.22f + 1.44f * phase
    val left = (center - 0.16f).coerceIn(0f, 1f)
    val middle = center.coerceIn(0f, 1f)
    val right = (center + 0.16f).coerceIn(0f, 1f)
    if (left >= right) return style
    return style.copy(brush = Brush.horizontalGradient(
        0f to color, left to color,
        middle to MaterialTheme.colorScheme.primary, right to color, 1f to color,
    ))
}

private fun JsonElement?.recordText(): String? = when (this) {
    null, JsonNull -> null
    is JsonPrimitive -> contentOrNull?.takeIf(String::isNotBlank)
    else -> toString()
}

/** 对齐 WebUI 的紧凑文字记录行（例如批量折叠的命令查询），不额外添加多余图标。 */
@Composable
private fun ActivityTextRecordRow(title: String, detail: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 渲染 CLI App / MCP 条目；优先加载服务端 logoUrl，失败或缺失时按 WebUI 规则回退首字母徽章或矢量图标。 */
@Composable
private fun ActivityBrandIcon(
    logoUrl: String?,
    displayName: String,
    brandColorHex: String?,
    fallbackDrawable: Int,
    preferMonogram: Boolean,
) {
    val safeUrl = remember(logoUrl) {
        logoUrl?.trim()?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
    }
    var imageFailed by remember(safeUrl) { mutableStateOf(false) }
    val showImage = safeUrl != null && !imageFailed
    if (showImage) {
        AsyncImage(
            model = safeUrl,
            contentDescription = null,
            modifier = Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)),
            contentScale = ContentScale.Fit,
            onError = { imageFailed = true },
        )
        return
    }
    val initials = remember(displayName) { capabilityInitials(displayName) }
    if (preferMonogram && initials.isNotEmpty()) {
        val bg = parseBrandColorHex(brandColorHex) ?: trajectoryBranchColor(1)
        Box(
            modifier = Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)).background(bg),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initials,
                color = Color.White,
                fontSize = 7.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 8.sp,
                maxLines = 1,
            )
        }
    } else {
        Icon(
            painter = painterResource(fallbackDrawable),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 提取能力显示名的 1-2 个首字母，与 WebUI capabilityInitials 保持一致。 */
internal fun capabilityInitials(name: String): String {
    val words = name.trim().split(Regex("""[\s._-]+""")).filter { it.isNotBlank() }
    if (words.isEmpty()) return ""
    return if (words.size >= 2) {
        (words[0].first().uppercaseChar().toString() + words[1].first().uppercaseChar())
    } else {
        words[0].take(2).uppercase()
    }
}

/** 安全解析服务端下发的十六进制品牌色（支持 #RGB / #RRGGBB / #AARRGGBB），非法值返回 null。 */
internal fun parseBrandColorHex(raw: String?): Color? {
    val hex = raw?.trim()?.removePrefix("#") ?: return null
    val normalized = when (hex.length) {
        3 -> buildString {
            append("FF")
            hex.forEach { append(it).append(it) }
        }
        6 -> "FF$hex"
        8 -> hex
        else -> return null
    }
    val value = normalized.toLongOrNull(16) ?: return null
    return Color(value.toInt())
}

@Composable
private fun ActivityRecordRow(
    title: String,
    detail: String,
    icon: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 2.dp)) { icon() }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
