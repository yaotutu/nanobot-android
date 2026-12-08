package com.nanobot.android.feature.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.model.ToolProgressEvent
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
) {
    val record = remember(item.messages) { buildActivityPresentation(item.messages) }
    val maxHeight = minOf((LocalConfiguration.current.screenHeightDp * 0.55f).dp, 480.dp)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.activity_record_title)) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(record.reasoning) { text ->
                    ActivityRecordRow(Icons.Rounded.Psychology, stringResource(R.string.reasoning), text)
                }
                items(record.tools) { ToolRecordRow(it, item.isStreaming) }
                items(record.legacyToolResults) { result ->
                    ActivityRecordRow(
                        Icons.Rounded.Build,
                        stringResource(R.string.activity_tool),
                        result.ifBlank { stringResource(R.string.activity_completed) },
                    )
                }
                items(record.cliApps) { app ->
                    ActivityRecordRow(
                        Icons.Rounded.Terminal,
                        app.displayName?.takeIf(String::isNotBlank) ?: app.name,
                        app.category ?: stringResource(R.string.activity_cli),
                    )
                }
                items(record.mcpPresets) { preset ->
                    ActivityRecordRow(
                        Icons.Rounded.Extension,
                        preset.displayName?.takeIf(String::isNotBlank) ?: preset.name,
                        preset.status ?: preset.transport ?: stringResource(R.string.activity_mcp),
                    )
                }
                items(record.notes) { note ->
                    ActivityRecordRow(Icons.Rounded.Build, stringResource(R.string.activity_step), note)
                }
                items(record.fileEdits) { edit -> FileEditItem(edit = edit, onPreview = onPreview) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

@Composable
private fun ToolRecordRow(tool: ToolProgressEvent, turnRunning: Boolean) {
    val name = tool.activityName()
    val status = when {
        tool.error != null || tool.phase.isFailurePhase() -> stringResource(R.string.activity_record_failed)
        tool.phase.isActivityWaitingPhase() -> stringResource(R.string.activity_record_waiting)
        tool.phase.isRunningPhase() && turnRunning -> stringResource(R.string.activity_in_progress)
        else -> stringResource(R.string.activity_completed)
    }
    // 结果按原始类型读取，字符串不额外显示引号，非字符串保留服务端结构。
    val body = (tool.error ?: tool.result).recordText()
    ActivityRecordRow(
        icon = toolActivityIcon(name),
        title = name ?: stringResource(R.string.activity_tool),
        detail = listOfNotNull(status, body).joinToString("\n"),
    )
}

private fun JsonElement?.recordText(): String? = when (this) {
    null, JsonNull -> null
    is JsonPrimitive -> contentOrNull?.takeIf(String::isNotBlank)
    else -> toString()
}

@Composable
private fun ActivityRecordRow(icon: ImageVector, title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
