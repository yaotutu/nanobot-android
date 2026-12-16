package com.nanobot.android.feature.chat.ui

import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.timeline.ACTIVITY_TRACE_KINDS
import com.nanobot.android.feature.chat.timeline.ChatTimelineItem
import com.nanobot.android.feature.chat.timeline.hasRenderableAssistantContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import com.nanobot.android.core.model.ToolProgressEvent
import com.nanobot.android.core.model.UiCliAppAttachment
import com.nanobot.android.core.model.UiFileEdit
import com.nanobot.android.core.model.UiMcpPresetAttachment
import kotlinx.coroutines.delay

/** Activity 在主时间轴中的视觉等级；成功的纯 reasoning/trace 不再占据独立空间。 */
internal enum class ActivityDisplayMode {
    Hidden,
    Compact,
    Emphasized,
}

private enum class ActivityStatus {
    Running,
    Waiting,
    Stopped,
    Failed,
    Completed,
}

internal data class ActivityPresentation(
    val reasoning: List<String>,
    val tools: List<ToolProgressEvent>,
    val latestTool: ToolActivityPreview?,
    val cliApps: List<UiCliAppAttachment>,
    val mcpPresets: List<UiMcpPresetAttachment>,
    val fileEdits: List<UiFileEdit>,
    val legacyToolResults: List<String>,
    val notes: List<String>,
) {
    val isEmpty: Boolean
        get() = reasoning.isEmpty() && tools.isEmpty() && cliApps.isEmpty() && mcpPresets.isEmpty() &&
            fileEdits.isEmpty() && legacyToolResults.isEmpty() && notes.isEmpty()

    val itemCount: Int
        // 流式轮次可能先收到一个没有正文和结构化事件的 assistant 占位。状态栏仍应显示“1 个步骤”，
        // 不能暴露“0 个步骤”这种实现细节；真实事件到达后会自动替换该占位计数。
        get() =
            if (isEmpty) {
                1
            } else {
                reasoning.size + tools.size + cliApps.size + mcpPresets.size + fileEdits.size +
                    legacyToolResults.size + notes.size
            }

    val failed: Boolean
        get() =
            tools.any { it.error != null || it.phase.isFailurePhase() } ||
                fileEdits.any { !it.error.isNullOrBlank() || it.status.isFailurePhase() }

    val waiting: Boolean
        // 只把服务端明确标记为“等待用户/确认”的 phase 提升为等待状态；普通 pending 仍属于
        // 执行中，避免尚未开始的工具被误报成需要用户操作。
        get() =
            tools.any { it.phase.isActivityWaitingPhase() } ||
                fileEdits.any { it.pending == true || it.phase.isActivityWaitingPhase() }

    val hasDurableActivity: Boolean
        // Reasoning 和普通 trace 只解释内部过程，成功后不值得永久占用时间轴；结构化工具、
        // 旧 role=tool 结果、CLI/MCP 与文件修改则是用户可能需要复查的真实执行记录，应保留
        // 一个可展开的轻量摘要。
        get() =
            tools.isNotEmpty() || legacyToolResults.isNotEmpty() || cliApps.isNotEmpty() ||
                mcpPresets.isNotEmpty() || fileEdits.isNotEmpty()
}

/**
 * 返回 LazyColumn 实际渲染的时间轴单元。
 *
 * 成功的纯 reasoning/trace Activity 与无任何可展示载荷的空助手消息都不应生成零高度 item，
 * 否则不仅会按 LazyColumn 间距规则叠加出大段空白，还会让 Prompt 导航和“回到底部”使用错误索引。
 * 该过滤保持为共享纯函数，确保所有滚动入口与渲染列表使用完全一致的索引体系。
 */
internal fun visibleChatTimelineItems(items: List<ChatTimelineItem>): List<ChatTimelineItem> =
    items.filterNot { item ->
        (item is ChatTimelineItem.AgentActivity &&
            activityDisplayMode(item) == ActivityDisplayMode.Hidden) ||
            (item is ChatTimelineItem.AssistantMessage &&
                !hasRenderableAssistantContent(item.message))
    }

/**
 * 决定 Activity 是否应该出现在主时间轴。
 *
 * 该函数同时供共享时间轴过滤策略和组件本身的防御性判断使用，保证隐藏 Activity 不会因为
 * LazyColumn 的 item 间距留下“看不见但占空间”的空洞。
 */
internal fun activityDisplayMode(item: ChatTimelineItem.AgentActivity): ActivityDisplayMode {
    val presentation = buildActivityPresentation(item.messages)
    return when {
        item.isStreaming || presentation.failed || presentation.waiting -> ActivityDisplayMode.Emphasized
        presentation.hasDurableActivity -> ActivityDisplayMode.Compact
        else -> ActivityDisplayMode.Hidden
    }
}

/** 供纯单元测试锁定摘要计数，避免 role=tool 兼容逻辑与实际 UI 文案数量发生漂移。 */
internal fun activityStepCount(item: ChatTimelineItem.AgentActivity): Int =
    buildActivityPresentation(item.messages).itemCount

/** 时间线上只呈现一个状态行，记录的显示与滚动由列表外层的弹窗负责。 */
@Composable
internal fun AgentActivityCluster(
    item: ChatTimelineItem.AgentActivity,
    onOpenRecord: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val presentation = remember(item.messages) { buildActivityPresentation(item.messages) }
    if (activityDisplayMode(item) == ActivityDisplayMode.Hidden) return

    val status =
        when {
            item.isStopped || !item.isStreaming && presentation.tools.any { it.wasCancelled } -> ActivityStatus.Stopped
            presentation.failed -> ActivityStatus.Failed
            presentation.waiting -> ActivityStatus.Waiting
            item.isStreaming -> ActivityStatus.Running
            else -> ActivityStatus.Completed
        }
    var nowMs by remember(item.key) { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(item.isStreaming) {
        while (item.isStreaming) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    val durationMs = activityDurationMs(item, nowMs)
    val latestTool = presentation.latestTool.takeIf { status == ActivityStatus.Running }
    val stopped = status == ActivityStatus.Stopped
    // 复算一次轨迹条目并同时驱动标题计数、分支图标与文件菱形标记，避免多处遍历重复推导。
    val entries = remember(item.messages, presentation) { orderedTrajectory(item.messages, presentation) }
    val hasBranches = remember(entries, item.isStreaming, stopped) {
        trajectoryGeometry(entries, item.isStreaming, stopped).any { it.rails.isNotEmpty() }
    }
    val hasEdits = presentation.fileEdits.isNotEmpty() || entries.any { it is TrajectoryEntry.File }
    val recordCount = remember(entries, presentation) {
        // 有终端会话或文件修改时，摘要数量与弹窗使用同一份合并规则，避免把被动等待计作第二条命令。
        if (presentation.fileEdits.isNotEmpty() || presentation.tools.any { it.activityName() == "exec_session" }) {
            (entries.size + presentation.cliApps.size + presentation.mcpPresets.size)
                .coerceAtLeast(1)
        } else presentation.itemCount
    }
    val statusText =
        when (status) {
            ActivityStatus.Stopped -> stringResource(R.string.activity_record_stopped)
            ActivityStatus.Failed ->
                pluralStringResource(
                    R.plurals.activity_failed_count,
                    recordCount,
                    recordCount,
                )
            ActivityStatus.Waiting ->
                pluralStringResource(
                    R.plurals.activity_waiting_count,
                    recordCount,
                    recordCount,
                )
            ActivityStatus.Running ->
                pluralStringResource(
                    R.plurals.activity_running_count,
                    recordCount,
                    recordCount,
                )
            ActivityStatus.Completed ->
                pluralStringResource(
                    R.plurals.activity_completed_count,
                    recordCount,
                    recordCount,
                )
        }
    val summaryText =
        if (durationMs > 0L && status != ActivityStatus.Stopped) {
            stringResource(
                R.string.activity_status_with_duration,
                statusText,
                formatMessageLatency(durationMs),
            )
        } else {
            statusText
        }
    val openLabel = stringResource(R.string.activity_open_record)
    val completed = status == ActivityStatus.Completed
    Row(
        modifier = modifier
            // 正常完成的摘要贴合自身内容，正文保持主导；运行、停止或异常仍有完整行宽展示状态。
            .then(if (completed) Modifier else Modifier.fillMaxWidth())
            .heightIn(min = 48.dp)
            .clickable(enabled = !presentation.isEmpty, role = Role.Button, onClickLabel = openLabel, onClick = onOpenRecord)
            .semantics { if (latestTool != null) stateDescription = summaryText }
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 聊天主时间线与执行记录弹窗统一使用 WebUI 的 TrajectoryMiniGraph 矢量轨迹图标，
        // 空心节点和菱形外沿传入聊天画布底色 surface，避免出现灰底穿帮。
        ActivityTrajectoryGlyph(
            hasBranches = hasBranches,
            hasEdits = hasEdits,
            active = status == ActivityStatus.Running || status == ActivityStatus.Waiting,
            stopped = stopped,
            errored = status == ActivityStatus.Failed,
            haloColor = MaterialTheme.colorScheme.surface,
        )
        if (status == ActivityStatus.Running) {
            val elapsed = formatMessageLatency(durationMs)
            // 计时独立于滚动区域，调用切换只替换右侧图标、动作和目标。
            Text(
                text = stringResource(R.string.activity_processing_time, elapsed),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            latestTool?.let { LatestToolActivity(it, Modifier.weight(1f).padding(start = 4.dp)) }
        } else {
            Text(
                text = summaryText,
                modifier = Modifier.weight(1f, fill = false),
                color = when (status) {
                    ActivityStatus.Failed -> MaterialTheme.colorScheme.error
                    ActivityStatus.Waiting, ActivityStatus.Stopped -> NanobotThemeDefaults.statusColors.warning
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                style = if (completed) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                maxLines = if (completed) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (completed) {
                // 轻量箭头提示这行可以打开记录，整行仍是同一个触控目标和读屏节点。
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

internal fun buildActivityPresentation(messages: List<com.nanobot.android.core.model.UiMessage>): ActivityPresentation {
    val reasoning = messages.mapNotNull { it.reasoning?.trim()?.takeIf(String::isNotBlank) }.distinct()
    // 只有缺少结构化载荷的 role=tool 才属于旧工具结果；新协议同样使用 role=tool，但会同时
    // 携带 toolEvents/fileEdits 等字段，若再次按 content 计数会把一次调用重复显示为两个步骤。
    // 对真正的旧记录不做 distinct/filter：相同或空结果仍然分别代表一次真实工具执行。
    val legacyToolResults =
        messages.filter { message ->
            message.role.equals("tool", ignoreCase = true) &&
                message.toolEvents.isNullOrEmpty() &&
                message.fileEdits.isNullOrEmpty() &&
                message.cliApps.isNullOrEmpty() &&
                message.mcpPresets.isNullOrEmpty()
        }.map { it.content.trim() }
    val toolByKey = linkedMapOf<String, ToolProgressEvent>()
    val fileByKey = linkedMapOf<String, UiFileEdit>()
    val cliByName = linkedMapOf<String, UiCliAppAttachment>()
    val mcpByName = linkedMapOf<String, UiMcpPresetAttachment>()

    messages.forEach { message ->
        message.toolEvents.orEmpty().forEachIndexed { index, event ->
            // callId 在 start/end 更新之间稳定；旧服务端缺失 callId 时退化到 name+index，仍保持确定顺序。
            val key = event.callId?.takeIf(String::isNotBlank) ?: "${message.id}:$index"
            val previous = toolByKey[key]
            // 历史投影可能分别返回开始和结束事件；结束事件缺字段时保留节点的分组与描述。
            toolByKey[key] = event.copy(
                name = event.name ?: previous?.name,
                arguments = event.arguments ?: previous?.arguments,
                function = event.function ?: previous?.function,
                batchId = event.batchId ?: previous?.batchId,
            )
        }
        message.fileEdits.orEmpty().forEach { edit ->
            fileByKey["${edit.callId}:${edit.path}"] = edit
        }
        message.cliApps.orEmpty().forEach { cliByName[it.name] = it }
        message.mcpPresets.orEmpty().forEach { mcpByName[it.name] = it }
    }

    val hasStructuredActivity =
        toolByKey.isNotEmpty() || fileByKey.isNotEmpty() || cliByName.isNotEmpty() ||
            mcpByName.isNotEmpty() || legacyToolResults.isNotEmpty()
    val notes =
        buildList {
            messages.filterNot { it.role.equals("tool", ignoreCase = true) }
                .flatMap { it.traces.orEmpty() }
                .map(String::trim)
                .filter(String::isNotBlank)
                .forEach(::add)
            // 某些旧历史只有 trace/tool_hint/progress 的文本内容，没有 toolEvents。只有缺少结构化数据时
            // 才显示该文本，避免把工具 hint 与同一工具行重复展示。
            if (!hasStructuredActivity) {
                messages.filter { it.kind in ACTIVITY_TRACE_KINDS && !it.role.equals("tool", ignoreCase = true) }
                    .map { it.content.trim() }
                    .filter(String::isNotBlank).forEach(::add)
            }
        }.distinct()

    return ActivityPresentation(
        reasoning = reasoning,
        tools = toolByKey.values.toList(),
        // LinkedHashMap 替换同一调用的回执时保留首见顺序，迟到的旧回执不会把预览滚回去。
        latestTool = toolByKey.entries.lastOrNull()?.let { (key, event) ->
            event.activityPreview(key)
        },
        cliApps = cliByName.values.toList(),
        mcpPresets = mcpByName.values.toList(),
        fileEdits = fileByKey.values.toList(),
        legacyToolResults = legacyToolResults,
        notes = notes,
    )
}

private fun activityDurationMs(item: ChatTimelineItem.AgentActivity, nowMs: Long): Long {
    item.turnLatencyMs?.takeIf { it >= 0L }?.let { return it }
    if (!item.isStreaming) {
        val completedAt = item.messages.mapNotNull { it.completedAt }.maxOrNull()
        val startedAt = item.startedAtMs ?: item.messages.minOfOrNull { it.createdAt }
        if (completedAt != null && startedAt != null) return (completedAt - startedAt).coerceAtLeast(0L)
        return 0L
    }
    val startedAt = item.startedAtMs ?: item.messages.minOfOrNull { it.createdAt } ?: nowMs
    return (nowMs - startedAt).coerceAtLeast(0L)
}

internal fun String?.isRunningPhase(): Boolean =
    this?.lowercase() in setOf("start", "started", "running", "pending", "in_progress")

internal fun String?.isFailurePhase(): Boolean =
    this?.lowercase() in setOf("error", "failed", "failure", "cancelled", "canceled")

/** 仅识别服务端明确要求用户介入的阶段；普通 pending 仍归入运行状态。 */
internal fun String?.isActivityWaitingPhase(): Boolean =
    this?.lowercase() in
        setOf(
            "waiting_for_user",
            "awaiting_user",
            "awaiting_confirmation",
            "requires_action",
            "requires_confirmation",
            "blocked",
        )
