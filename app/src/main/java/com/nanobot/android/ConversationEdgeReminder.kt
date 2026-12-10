package com.nanobot.android

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotMotion
import com.nanobot.android.feature.sidebar.ConversationListItem
import kotlinx.coroutines.delay

/** 从会话列表投影后台运行与未读状态；跳转和已读仍由当前聊天的可见性负责。 */
@Composable
internal fun ConversationEdgeReminder(
    conversations: List<ConversationListItem>,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val unread = conversations.filter { it.unread }
    val running = conversations.filter { it.running }
    val directTarget = unread.singleOrNull()?.takeIf { running.isEmpty() }
    val keys = unread.map { it.key }.toSet()
    var previousKeys by remember { mutableStateOf(emptySet<String>()) }
    var previewKey by remember { mutableStateOf<String?>(null) }
    var chooserOpen by remember { mutableStateOf(false) }
    LaunchedEffect(keys) {
        // 新到达的会话才重新露出标题；已读或刷新标题时保留现有预览，避免页面反复闪动。
        val newKey = unread.firstOrNull { it.key !in previousKeys }?.key
        previousKeys = keys
        if (newKey != null) previewKey = newKey
        if (previewKey !in keys) previewKey = null

    }
    val preview = unread.firstOrNull { it.key == previewKey }
    LaunchedEffect(previewKey) {
        if (previewKey != null) {
            // 系统扩大触控目标的用户仍可通过常驻半胶囊访问全部未读，预览计时不会清除未读。
            delay(4_000)
            previewKey = null
        }
    }
    // 弹层只依赖是否还有条目；一个会话从运行变为未读时保持展开。
    LaunchedEffect(conversations.isEmpty()) {
        if (conversations.isEmpty()) chooserOpen = false
    }
    if (conversations.isEmpty()) return

    val unreadLabel = pluralStringResource(R.plurals.conversation_edge_unread, unread.size, unread.size)
    val runningLabel = pluralStringResource(R.plurals.conversation_edge_running, running.size, running.size)
    val previewLabel = preview?.let { stringResource(R.string.conversation_edge_preview, it.title) }
    val label = listOfNotNull(
        previewLabel ?: unreadLabel.takeIf { unread.isNotEmpty() },
        runningLabel.takeIf { running.isNotEmpty() },
    ).joinToString(", ")

    Box(modifier) {
        Surface(
            onClick = {
                // 单条结果保留一键打开；运行中或混合状态由用户展开查看。
                if (directTarget != null) onOpen(directTarget.key) else chooserOpen = true
            },
            modifier = Modifier.semantics {
                contentDescription = label
                liveRegion = LiveRegionMode.Polite
            },
            // 贴边一侧使用直角，绘制边界和实际热区保持一致。
            shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Column(
                modifier = Modifier
                    .animateContentSize(animationSpec = NanobotMotion.spatialFast())
                    .widthIn(min = 48.dp, max = 240.dp)
                    .padding(horizontal = 12.dp),
            ) {
                if (unread.isNotEmpty()) {
                    Row(
                        modifier = Modifier.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.MailOutline, contentDescription = null)
                        AnimatedVisibility(visible = previewLabel != null || unread.size > 1 || running.isNotEmpty()) {
                            Text(
                                text = previewLabel ?: unread.size.toString(),
                                modifier = Modifier.padding(start = 8.dp),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (running.isNotEmpty()) {
                    // 每个胶囊只绘制一个不定进度环，数字按会话计数，不暗示任务完成百分比。
                    Row(
                        modifier = Modifier.heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(running.size.toString(), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        DropdownMenu(expanded = chooserOpen, onDismissRequest = { chooserOpen = false }) {
            val runningOnly = running.filterNot { it.unread }
            // 同一会话的新结果排在前面再附运行标记，避免两个入口跳到同一条会话。
            val runningOnlyLabel = pluralStringResource(
                R.plurals.conversation_edge_running, runningOnly.size, runningOnly.size,
            )
            listOf(unreadLabel to unread, runningOnlyLabel to runningOnly)
                .filter { (_, items) -> items.isNotEmpty() }
                .forEachIndexed { index, (heading, items) ->
                    if (index > 0) HorizontalDivider()
                    Text(
                        text = heading,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    items.forEach { item ->
                        DropdownMenuItem(
                            text = { Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = {
                                if (item.unread) Icon(Icons.Outlined.MailOutline, contentDescription = null)
                                else Icon(Icons.Rounded.Refresh, contentDescription = null)
                            },
                            trailingIcon = if (item.unread && item.running) {
                                {
                                    Icon(
                                        Icons.Rounded.Refresh,
                                        contentDescription = pluralStringResource(R.plurals.conversation_edge_running, 1, 1),
                                    )
                                }
                            } else null,
                            onClick = {
                                chooserOpen = false
                                onOpen(item.key)
                            },
                        )
                    }
                }
        }
    }
}
