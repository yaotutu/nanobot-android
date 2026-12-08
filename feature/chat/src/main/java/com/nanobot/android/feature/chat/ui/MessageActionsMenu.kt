package com.nanobot.android.feature.chat.ui

import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.timeline.MessageAction
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.absoluteOffset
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

/** 只观察按下坐标，长按判定仍由 combinedClickable 负责，保留滚动、链接及无障碍操作。 */
internal class MessageMenuAnchor {
    private var pressedAt: Offset? = null
    var position by mutableStateOf<Offset?>(null)
        private set

    fun track(modifier: Modifier): Modifier = modifier.pointerInput(this) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            pressedAt = down.position
            try {
                // 不消费或阻止手势。抬手后清空临时触点，避免键盘或 TalkBack 复用旧坐标。
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
            } finally {
                pressedAt = null
            }
        }
    }

    /** 弹出时固定本次坐标，抬手与后续手势不会移动已经显示的菜单。 */
    fun capture() {
        position = pressedAt
    }
}

/**
 * 消息操作交给 Material 菜单处理焦点、触控目标、滚动和边缘定位。
 * 关闭时立即移除菜单窗口，随后打开全文阅读器时不会和 Android 选字工具栏争抢焦点。
 */
@Composable
internal fun BoxScope.MessageActionsMenu(
    expanded: Boolean,
    anchor: MessageMenuAnchor,
    actions: List<MessageAction>,
    onDismiss: () -> Unit,
    onAction: (MessageAction) -> Unit,
) {
    if (!expanded || actions.isEmpty()) return

    // 零尺寸锚点让菜单按触点而不是按整条消息排版。坐标始终从实际左侧起算，
    // 菜单自行根据阅读方向和可用屏幕空间对齐；无触点的语义动作回退到消息中心。
    val anchorModifier = anchor.position?.let { point ->
        Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset {
            IntOffset(point.x.roundToInt(), point.y.roundToInt())
        }
    } ?: Modifier.align(Alignment.Center)
    Box(anchorModifier) {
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
}
