package com.nanobot.android.feature.chat.ui

import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.timeline.MessageAction

/** 正文或代码持有选字焦点时，先释放该焦点，再把后续返回交给聊天页面。 */
@Composable
internal fun MessageSelectionContainer(modifier: Modifier, content: @Composable () -> Unit) {
    val focusManager = LocalFocusManager.current
    var isFocused by remember { mutableStateOf(false) }
    // Android 浮动工具栏本身不拦截返回键；清除焦点会一并释放选区、手柄和工具栏。
    BackHandler(enabled = isFocused) { focusManager.clearFocus() }
    SelectionContainer(modifier = modifier.onFocusChanged { isFocused = it.isFocused }, content = content)
}

@Composable
internal fun Modifier.messageSelectionActions(
    actions: List<MessageAction>,
    onAction: (MessageAction) -> Unit,
): Modifier = selectionActions(
    actions.map { action ->
        val label = when (action) {
            MessageAction.COPY -> R.string.copy_entire_message
            MessageAction.QUOTE -> R.string.quote_action
            MessageAction.FORK -> R.string.fork
            MessageAction.VIEW -> R.string.view_full_message
        }
        TextSelectionAction(label) { onAction(action) }
    },
)

internal data class TextSelectionAction(@param:StringRes val label: Int, val onClick: () -> Unit)

/**
 * 正文只注册原生选字的长按手势。整条复制和消息操作随当前选区进入同一个系统菜单，
 * 屏幕阅读器也能从正文的操作列表调用这些动作。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.selectionActions(actions: List<TextSelectionAction>): Modifier {
    if (actions.isEmpty()) return this

    val focusManager = LocalFocusManager.current
    val labels = actions.map { stringResource(it.label) }
    return appendTextContextMenuComponents {
        separator()
        actions.forEachIndexed { index, action ->
            item(key = action.label, label = labels[index]) {
                // 先结束这次选字，再执行消息动作。打开引用或全文后返回时，旧选区不会恢复。
                close()
                focusManager.clearFocus()
                action.onClick()
            }
        }
    }.semantics {
        customActions = actions.mapIndexed { index, action ->
            CustomAccessibilityAction(labels[index]) {
                focusManager.clearFocus()
                action.onClick()
                true
            }
        }
    }
}
