package com.nanobotkt.feature.chat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/**
 * 消息操作交给 Material 菜单处理焦点、触控目标、滚动和边缘定位。
 * 关闭时立即移除菜单窗口，随后打开全文阅读器时不会和 Android 选字工具栏争抢焦点。
 */
@Composable
internal fun MessageActionsMenu(
    expanded: Boolean,
    actions: List<MessageAction>,
    onDismiss: () -> Unit,
    onAction: (MessageAction) -> Unit,
) {
    if (!expanded || actions.isEmpty()) return

    DropdownMenu(expanded = true, onDismissRequest = onDismiss) {
        actions.forEach { action ->
            val (icon, label) = when (action) {
                MessageAction.COPY -> Icons.Rounded.ContentCopy to R.string.copy_entire_message
                MessageAction.QUOTE -> Icons.Rounded.FormatQuote to R.string.quote_action
                MessageAction.FORK -> Icons.AutoMirrored.Rounded.CallSplit to R.string.fork
                MessageAction.VIEW -> Icons.Rounded.Visibility to R.string.view_full_message
            }
            DropdownMenuItem(
                text = { Text(stringResource(label)) },
                leadingIcon = { Icon(icon, contentDescription = null) },
                onClick = { onAction(action) },
            )
        }
    }
}
