package com.nanobot.android

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MailOutline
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

/** 从会话列表已有未读状态投影边缘提醒，让打开会话与清除提醒共用同一个已读判定。 */
@Composable
internal fun ConversationEdgeReminder(
    unread: List<ConversationListItem>,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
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
        if (keys.size < 2) chooserOpen = false
    }
    val preview = unread.firstOrNull { it.key == previewKey }
    LaunchedEffect(previewKey) {
        if (previewKey != null) {
            // 系统扩大触控目标的用户仍可通过常驻半胶囊访问全部未读，预览计时不会清除未读。
            delay(4_000)
            previewKey = null
        }
    }
    if (unread.isEmpty()) return

    val count = pluralStringResource(R.plurals.conversation_edge_unread, unread.size, unread.size)
    val label = preview?.let { stringResource(R.string.conversation_edge_preview, it.title) } ?: count
    Box(modifier) {
        Surface(
            onClick = {
                // 点击之前以当前快照重新判断数量，避免另一条会话刚被读过时打开已失效的列表。
                val only = unread.singleOrNull()
                if (only != null) onOpen(only.key) else chooserOpen = true
            },
            modifier = Modifier.semantics {
                contentDescription = label
                liveRegion = LiveRegionMode.Polite
            },
            // 贴边一侧使用直角，模拟胶囊藏入窗口；绘制边界和实际热区保持一致。
            shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Row(
                modifier = Modifier
                    .animateContentSize(animationSpec = NanobotMotion.spatialFast())
                    .widthIn(min = 48.dp, max = 240.dp)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.MailOutline, contentDescription = null)
                AnimatedVisibility(visible = preview != null || unread.size > 1) {
                    Text(
                        text = if (preview != null) label else unread.size.toString(),
                        modifier = Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        DropdownMenu(expanded = chooserOpen, onDismissRequest = { chooserOpen = false }) {
            unread.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        chooserOpen = false
                        onOpen(item.key)
                    },
                )
            }
        }
    }
}
