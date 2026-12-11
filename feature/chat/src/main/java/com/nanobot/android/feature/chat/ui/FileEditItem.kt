package com.nanobot.android.feature.chat.ui

import com.nanobot.android.feature.chat.R
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.stringResource
import com.nanobot.android.core.model.UiFileEdit

private const val COLLAPSED_DIFF_LINE_COUNT = 18

/** 文件行仅承载摘要，点击后由弹窗切换详情，列表行高不受 Diff 内容影响。 */
@Composable
internal fun FileEditItem(
    edit: UiFileEdit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val failed = !edit.error.isNullOrBlank() || edit.status.isFailurePhase()
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 38.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        // 左侧 Git 轨迹菱形节点已承担状态染色，此处不再重复画行首感叹号图标；失败时改为右侧胶囊标签。
        Text(
            text = edit.path.substringAfterLast('/').substringAfterLast('\\').ifBlank { edit.path },
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (failed) {
            Surface(
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
                shape = MaterialTheme.shapes.extraLarge,
            ) {
                Text(
                    text = stringResource(R.string.activity_record_failed),
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        if (edit.added != 0 || edit.deleted != 0) {
            Text("+${edit.added}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            Text("-${edit.deleted}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 详情独立滚动，滚动和展开全文都不会改动轨迹列表的布局状态。 */
@Composable
internal fun FileEditDetails(edit: UiFileEdit, maxHeight: Dp, netUnavailable: Boolean = false) {
    val diffText = edit.diff?.text.orEmpty()
    val diffLines = rememberDiffLines(diffText)
    val error = edit.error?.takeIf(String::isNotBlank)
    val path = edit.absolutePath ?: edit.path
    var showAll by rememberSaveable(edit.callId, edit.path) { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 完整路径用于区分同名文件；预览仍使用 Gateway 提供的路径。
        Text(path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (netUnavailable) {
            // 旧记录的多个补丁无法恢复整轮原始文件，明确表示没有可展示的净差异。
            Text(stringResource(R.string.activity_file_net_unavailable), style = MaterialTheme.typography.bodySmall)
        }
        if (error != null) {
            Text(
                text = error,
                modifier = Modifier.padding(vertical = 4.dp),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (diffText.isNotBlank() && edit.binary != true) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text =
                        if (showAll || diffLines.size <= COLLAPSED_DIFF_LINE_COUNT) {
                            diffText
                        } else {
                            diffLines.take(COLLAPSED_DIFF_LINE_COUNT).joinToString("\n")
                        },
                    modifier = Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            if (diffLines.size > COLLAPSED_DIFF_LINE_COUNT) {
                TextButton(onClick = { showAll = !showAll }) {
                    Text(
                        stringResource(
                            if (showAll) R.string.file_diff_show_less
                            else R.string.file_diff_show_more
                        )
                    )
                }
            }
            if (edit.diff?.truncated == true) {
                Text(
                    text = stringResource(R.string.file_diff_truncated),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

/** 避免每次重组都重新切割可能较大的 Diff 文本。 */
@Composable
private fun rememberDiffLines(diffText: String): List<String> =
    androidx.compose.runtime.remember(diffText) { diffText.lines() }
