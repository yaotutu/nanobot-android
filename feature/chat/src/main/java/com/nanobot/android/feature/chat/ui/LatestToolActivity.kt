package com.nanobot.android.feature.chat.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import android.os.SystemClock
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.feature.chat.R

private class ToolWheelTiming(var key: String, var lastChange: Long = Long.MIN_VALUE)
private val ToolWheelEasing = CubicBezierEasing(0.22f, 0.7f, 0.26f, 1f)

/** 只在新调用抵达时切换内容。共享的一行视口保持高度，避免把聊天滚动锚点向下推。 */
@Composable
internal fun LatestToolActivity(preview: ToolActivityPreview, modifier: Modifier = Modifier) {
    val typography = MaterialTheme.typography.labelLarge
    val lineHeight = with(LocalDensity.current) { typography.lineHeight.toDp() }
    val timing = remember { ToolWheelTiming(preview.callKey) }
    val duration = remember(preview.callKey) {
        if (timing.lastChange != Long.MIN_VALUE && SystemClock.uptimeMillis() - timing.lastChange < 280) 120 else 240
    }
    SideEffect {
        if (timing.key != preview.callKey) {
            timing.key = preview.callKey
            timing.lastChange = SystemClock.uptimeMillis()
        }
    }
    AnimatedContent(
        targetState = preview,
        modifier = modifier.height(maxOf(24.dp, lineHeight)).clipToBounds(),
        contentKey = ToolActivityPreview::callKey,
        transitionSpec = {
            // 同一段动画让新旧行保持相同速度，由系统动画倍率控制是否立即完成。
            (slideInVertically(tween(duration, easing = ToolWheelEasing)) { it } togetherWith
                slideOutVertically(tween(duration, easing = ToolWheelEasing)) { -it }).using(SizeTransform(clip = true))
        },
        label = "latest-tool-activity",
    ) { row ->
        val action = when {
            row.name.isCommandTool() -> stringResource(R.string.activity_preview_exec)
            row.name == "exec_session" -> stringResource(R.string.activity_preview_exec_session)
            row.name == "web_fetch" || row.webHost != null -> stringResource(R.string.activity_preview_web_read)
            row.name in setOf("read_file", "read", "read_text_file") -> stringResource(R.string.activity_preview_read)
            row.name in setOf("write_file", "edit_file", "apply_patch") -> stringResource(R.string.activity_preview_edit)
            row.name in setOf("list_dir", "list_directory", "list_files") -> stringResource(R.string.activity_preview_list)
            row.name in setOf("web_search", "x_search") -> stringResource(R.string.activity_preview_search)
            else -> row.name?.replace('_', ' ') ?: stringResource(R.string.activity_tool)
        }
        val semantics = if (row.callKey == preview.callKey) Modifier else Modifier.clearAndSetSemantics {}
        Row(
            modifier = Modifier.fillMaxWidth().then(semantics),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val onWeb = row.webHost != null
            val neutral = MaterialTheme.colorScheme.onSurfaceVariant
            val isSubagent = row.name == "spawn" || row.name == "subagent"
            val isCommandPrompt = row.name.isCommandTool() && row.target != null
            // 对齐 WebUI LatestActivityWheel：普通工具不画行首 Material 图标；
            // 只有子代理（小猫）、命令行（$ 提示符）和 GitHub 站点保留前置标识。
            when {
                row.webHost == "github.com" || row.webHost?.endsWith(".github.com") == true -> {
                    Icon(painterResource(R.drawable.ic_activity_github), null, Modifier.size(16.dp), tint = neutral)
                }
                isSubagent -> {
                    Icon(
                        painter = painterResource(R.drawable.ic_nano_subagent),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = trajectoryBranchColor(0),
                    )
                }
                isCommandPrompt -> {
                    Text(
                        text = "$",
                        style = typography,
                        fontFamily = FontFamily.Monospace,
                        color = neutral.copy(alpha = 0.7f),
                        maxLines = 1,
                    )
                }
            }
            if (!isCommandPrompt) {
                Text(
                    text = action,
                    modifier = Modifier.widthIn(max = 120.dp),
                    style = typography,
                    fontWeight = FontWeight.Medium,
                    color = if (onWeb) MaterialTheme.colorScheme.primary else neutral,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            row.target?.let { target ->
                // 地址标签只在滚动区域内部截断；左侧状态和右侧脚本行数保持可读。
                var targetModifier: Modifier = Modifier.weight(1f, fill = false)
                if (onWeb) targetModifier = targetModifier
                    .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
                    .padding(horizontal = 8.dp, vertical = 1.dp)
                Text(
                    text = target,
                    modifier = targetModifier,
                    style = typography,
                    fontFamily = if (onWeb || isCommandPrompt) FontFamily.Monospace else typography.fontFamily,
                    color = neutral,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (row.scriptLines > 1) {
                Text(
                    text = pluralStringResource(R.plurals.activity_script_lines, row.scriptLines, row.scriptLines),
                    style = MaterialTheme.typography.labelMedium,
                    color = neutral,
                    maxLines = 1,
                )
            }

        }
    }
}
