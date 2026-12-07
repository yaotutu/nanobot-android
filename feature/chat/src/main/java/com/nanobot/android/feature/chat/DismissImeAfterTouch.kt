package com.nanobot.android.feature.chat

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController

/** 只挂在浏览区域，输入框、候选项和其它编辑控件留在监听范围之外。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Modifier.dismissImeAfterTouch(): Modifier {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible by rememberUpdatedState(WindowInsets.isImeVisible)
    return pointerInput(focus, keyboard) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.type != PointerType.Touch && down.type != PointerType.Stylus) return@awaitEachGesture
            // 末阶段只观察事件。消息长按、列表拖动、按钮点击仍由各自控件消费；
            // 等松手再收键盘，避免 IME 扩大视口时让列表在手指下方重排。
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
            } while (event.changes.any { it.pressed })
            if (imeVisible) {
                focus.clearFocus()
                keyboard?.hide()
            }
        }
    }
}
