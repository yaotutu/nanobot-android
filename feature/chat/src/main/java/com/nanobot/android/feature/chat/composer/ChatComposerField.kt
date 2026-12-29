package com.nanobot.android.feature.chat.composer

import android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
import android.view.WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
import com.nanobot.android.feature.chat.R
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.nanobot.android.core.designsystem.NanobotMotion

/** Chat Composer 文本输入，保留现有光标、IME Send 和最多五行的内部滚动行为。 */
@Composable
internal fun ComposerTextField(
    state: ComposerUiState,
    modifier: Modifier,
    interactionSource: MutableInteractionSource,
    placeholder: String,
    textColor: Color,
    mutedColor: Color,
    editable: Boolean,
    sendAllowed: Boolean,
    onTextChange: (String, Int) -> Unit,
    onFirstSlash: () -> Unit,
    onSend: () -> Unit,
) {
    val hasDraft =
        state.text.isNotBlank() ||
            state.attachments.isNotEmpty() ||
            !state.quotedContext.isNullOrBlank()

    // TextFieldValue 除了可见文本和光标，还携带由输入法拥有的 composition 区间。搜狗等输入法
    // 即使输入英文，也会用 composition 维护当前单词的联想、纠错和候选状态。如果每次重组都只
    // 根据 ViewModel 中的 String 重建 TextFieldValue，composition 会被置空；Compose 会把这
    // 解释为“接受并结束当前组合文本”，从而导致输入连接反复同步，表现为快速输入时偶发丢字。
    // 因此编辑期间必须由输入框本地立即保存输入法返回的完整值，业务层继续只持有可持久化的
    // 文本和光标，避免把短生命周期的 IME 状态放进 ViewModel。
    var localValue by remember {
        mutableStateOf(
            TextFieldValue(
                text = state.text,
                selection = TextRange(state.cursorPosition.coerceIn(0, state.text.length)),
            )
        )
    }
    val fieldValue =
        reconcileComposerFieldValue(
            localValue = localValue,
            externalText = state.text,
            externalCursorPosition = state.cursorPosition,
        )

    // 外部动作（发送后清空、选择 Slash Command、插入 Mention、语音转写或切换会话）可能直接
    // 修改 ViewModel 文本。把协调后的值回存到本地，确保下一次输入事件基于最新编辑缓冲区；
    // 普通按键的外部状态只是本地值的回声，此时协调函数会原样返回 localValue，不会清除
    // composition 或折叠输入法维护的选择范围。
    SideEffect {
        if (localValue != fieldValue) localValue = fieldValue
    }

    BasicTextField(
        value = fieldValue,
        onValueChange = { value ->
            // 必须先同步保存完整 TextFieldValue，再把业务需要的字段上报。这样即使 ViewModel
            // 更新触发整页重组，下一帧仍能把同一个 composition 返回给输入法。
            // 只接受用户从空白编辑缓冲输入的首个斜杠。恢复草稿、插入命令以及取消后移动光标都不会重开面板。
            val typedFirstSlash = localValue.text.isEmpty() && value.text == "/"
            localValue = value
            onTextChange(value.text, value.selection.end)
            if (typedFirstSlash) onFirstSlash()
        },
        modifier =
            modifier.heightIn(min = 48.dp, max = 128.dp).semantics {
                contentDescription = placeholder
            },
        // 与附件按钮共用调用方的编辑权限；会话加载中的占位输入栏也不会接受 IME 焦点。
        enabled = editable,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = textColor),
        // 光标和当前主题正文使用同一前景色；焦点与外层描边共享交互源，不干预输入法的组合文本。
        cursorBrush = SolidColor(textColor),
        interactionSource = interactionSource,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions =
            KeyboardActions(
                onSend = {
                    // Active turn 期间输入法仍可编辑 Draft，但不得绕过 Stop-only 产品约束发消息。
                    if (sendAllowed && hasDraft && !state.sending) onSend()
                }
            ),
        maxLines = 5,
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (state.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        // 输入框本身已经用同一文案提供无障碍标签。占位文字只负责绘制，
                        // 避免 TalkBack 在空输入框上把标签和提示文字各读一遍。
                        modifier = Modifier.clearAndSetSemantics {},
                        color = mutedColor,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                innerTextField()
            }
        },
    )
}

/**
 * 协调输入框本地编辑状态与 ViewModel 的业务状态。
 *
 * 文本和光标都一致时，外部状态只是 [BasicTextField] 回调的回声，必须返回原对象以保留 IME
 * composition 以及完整 selection。只有外部确实改变了文本或光标时，才创建新的编辑值并主动
 * 结束旧 composition；此类变化来自发送清空、命令插入或会话切换，继续沿用旧组合区间反而会
 * 让输入法把后续字符写入已经失效的文本位置。
 */
internal fun reconcileComposerFieldValue(
    localValue: TextFieldValue,
    externalText: String,
    externalCursorPosition: Int,
): TextFieldValue {
    val externalCursor = externalCursorPosition.coerceIn(0, externalText.length)
    return if (
        localValue.text == externalText && localValue.selection.end == externalCursor
    ) {
        localValue
    } else {
        TextFieldValue(
            text = externalText,
            selection = TextRange(externalCursor),
        )
    }
}

/**
 * 输入框左侧的“+”汇集低频动作，图片、文件与命令共用一个锚点。
 *
 * 采用自定义定位的 Popup，而不是直接使用 DropdownMenu 的默认窗口兜底策略。默认策略在底部
 * Composer 与输入法联动时可能把菜单回退到窗口顶部；这里仍保留 Popup 的焦点管理、返回键和
 * 点击外部关闭能力，只替换定位规则，让菜单始终贴近触发按钮。
 */
@Composable
internal fun ComposerAddMenuButton(
    enabled: Boolean,
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
    commandEnabled: Boolean,
    onOpenCommands: (() -> Unit)?,
) {
    val visibility = remember { MutableTransitionState(false) }
    var openCommandsAfterClose by remember { mutableStateOf(false) }
    LaunchedEffect(visibility.isIdle, visibility.currentState, openCommandsAfterClose) {
        if (openCommandsAfterClose && visibility.isIdle && !visibility.currentState) {
            // Popup 退场后再打开窗格内的命令面板，避免透明的旧窗口抢走首个点击或返回键。
            openCommandsAfterClose = false
            onOpenCommands?.invoke()
        }
    }
    Box {
        Surface(
            onClick = { visibility.targetState = true },
            enabled = enabled,
            modifier = Modifier.size(48.dp),
            shape = CircleShape,
            color = Color.Transparent,
        ) {
            // 对齐 WebUI 左侧附件按钮：去掉多余圆底噪点，仅保留纯净 48dp 触控热区与中性“+”号图标。
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Rounded.Add,
                    contentDescription = stringResource(
                        if (onOpenCommands == null) R.string.add_attachment else R.string.composer_add_options,
                    ),
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 退场必须保留同一个 Popup 窗口和锚点，直至动效结束。快速关闭时也不能让正在退场的菜单再次执行操作。
        if (visibility.targetState || visibility.currentState || !visibility.isIdle) {
            val density = LocalDensity.current
            val popupOrigin = TransformOrigin(
                pivotFractionX = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 0.12f else 0.88f,
                pivotFractionY = 1f,
            )
            val positionProvider =
                remember(density) {
                    AttachmentMenuPositionProvider(
                        edgeMarginPx = with(density) { 8.dp.roundToPx() },
                        anchorGapPx = with(density) { 4.dp.roundToPx() },
                    )
                }
            Popup(
                popupPositionProvider = positionProvider,
                onDismissRequest = { visibility.targetState = false },
                // 非编辑菜单与 IME 脱钩，已打开的键盘保持原位，菜单不会跟着输入框一起跳到屏幕底部。
                // 窗口仍可获得焦点以接收返回键，并保留 Compose 默认的外部触摸关闭行为和安全标记继承。
                properties = PopupProperties(flags = FLAG_ALT_FOCUSABLE_IM or FLAG_WATCH_OUTSIDE_TOUCH),
            ) {
                // 只缩放绘制层，菜单测量尺寸和定位不随帧变化，避免动画过程中在按钮上下反复换位。
                AnimatedVisibility(
                    visibleState = visibility,
                    enter = fadeIn(NanobotMotion.effectsFast()) + scaleIn(
                        animationSpec = NanobotMotion.spatialFast(),
                        initialScale = 0.92f,
                        transformOrigin = popupOrigin,
                    ),
                    exit = fadeOut(NanobotMotion.effectsFast()) + scaleOut(
                        animationSpec = NanobotMotion.effectsFast(),
                        targetScale = 0.96f,
                        transformOrigin = popupOrigin,
                    ),
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shadowElevation = 4.dp,
                    ) {
                        Column(
                            // 菜单项会填满父容器；先限定弹层宽度再按内容测量，避免 Popup 继承整屏宽度。
                            Modifier.widthIn(min = 196.dp, max = 280.dp)
                                .width(IntrinsicSize.Max)
                                .padding(vertical = 4.dp),
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.attach_image)) },
                                leadingIcon = { Icon(Icons.Rounded.Image, contentDescription = null) },
                                enabled = visibility.targetState,
                                onClick = {
                                    visibility.targetState = false
                                    onPickImages()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.attach_file)) },
                                leadingIcon = { Icon(Icons.Rounded.AttachFile, contentDescription = null) },
                                enabled = visibility.targetState,
                                onClick = {
                                    visibility.targetState = false
                                    onPickFiles()
                                },
                            )
                            if (onOpenCommands != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.composer_commands)) },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_webui_terminal), null) },
                                    enabled = visibility.targetState && commandEnabled,
                                    onClick = {
                                        openCommandsAfterClose = true
                                        visibility.targetState = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 将附件菜单固定到“+”按钮的近邻区域，并对窗口边界做最小限度保护。
 *
 * Popup 的 anchorBounds 是包裹触发按钮的 Box 边界。优先尝试按钮上方 4dp，符合底部输入区的
 * 操作习惯；如果上方空间不足则改放到按钮下方，最后才在窗口内裁切。这样键盘显示/隐藏、
 * 横竖屏和不同密度下都不会把菜单放到与触发按钮无关的窗口角落。
 */
internal data class AttachmentMenuPositionProvider(
    val edgeMarginPx: Int,
    val anchorGapPx: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val preferredX =
            if (layoutDirection == LayoutDirection.Ltr) {
                anchorBounds.left
            } else {
                anchorBounds.right - popupContentSize.width
            }
        val maxX =
            (windowSize.width - edgeMarginPx - popupContentSize.width)
                .coerceAtLeast(edgeMarginPx)
        val x = preferredX.coerceIn(edgeMarginPx, maxX)

        val aboveY = anchorBounds.top - popupContentSize.height - anchorGapPx
        val belowY = anchorBounds.bottom + anchorGapPx
        val maxY =
            (windowSize.height - edgeMarginPx - popupContentSize.height)
                .coerceAtLeast(edgeMarginPx)
        val y =
            when {
                aboveY >= edgeMarginPx -> aboveY
                belowY <= maxY -> belowY
                else -> aboveY.coerceIn(edgeMarginPx, maxY)
            }
        return IntOffset(x = x, y = y)
    }
}

private enum class ComposerActionVisualState {
    Spinner,
    Stop,
    Send,
}

/** 输入框右侧只负责发送或停止，通过平滑颜色与状态切换传达当前交互状态。 */
@Composable
internal fun ComposerPrimaryActionButton(
    showSendAction: Boolean,
    stopButton: Boolean,
    sendEnabled: Boolean,
    sending: Boolean,
    stopping: Boolean = false,
    controlColor: Color,
    sendColor: Color,
    sendContentColor: Color,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    // 停止请求一旦进入 pending，按钮立即禁用并显示进度，防止连续点击产生多条 `/stop`。
    val enabled = (stopButton && !stopping) || (showSendAction && sendEnabled)
    val actionDescription = stringResource(if (stopButton) R.string.stop else R.string.send)
    val targetColor by animateColorAsState(
        targetValue = if (showSendAction || stopButton) sendColor else controlColor,
        animationSpec = NanobotMotion.effectsFast(),
        label = "composer-action-bg",
    )
    val visualState = when {
        sending || stopping -> ComposerActionVisualState.Spinner
        stopButton -> ComposerActionVisualState.Stop
        else -> ComposerActionVisualState.Send
    }
    Surface(
        onClick = {
            when {
                stopButton -> onStop()
                showSendAction -> onSend()
            }
        },
        enabled = enabled,
        // 描述放在始终存在的点击容器上；停止图标替换为 spinner 后，无障碍节点仍保留
        // “停止”语义和 disabled 状态，测试与读屏都能感知请求已经进入 pending。
        modifier = Modifier.size(48.dp).semantics { contentDescription = actionDescription },
        shape = CircleShape,
        // 外层透明 Surface 保留完整 48dp 点击与涟漪区域，内部视觉圆对齐 WebUI h-9 w-9（36dp），
        // 让输入栏更精致轻巧且不牺牲无障碍触控面积。
        color = Color.Transparent,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.size(36.dp),
                shape = CircleShape,
                color = targetColor,
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AnimatedContent(
                        targetState = visualState,
                        transitionSpec = {
                            (fadeIn(NanobotMotion.effectsFast()) + scaleIn(
                                animationSpec = NanobotMotion.spatialFast(),
                                initialScale = 0.78f,
                            )) togetherWith (fadeOut(NanobotMotion.effectsFast()) + scaleOut(
                                animationSpec = NanobotMotion.spatialFast(),
                                targetScale = 0.78f,
                            ))
                        },
                        label = "composer-action-icon",
                    ) { target ->
                        when (target) {
                            ComposerActionVisualState.Spinner ->
                                CircularProgressIndicator(
                                    Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = sendContentColor,
                                )
                            ComposerActionVisualState.Stop ->
                                // 使用 WebUI ComposerStopIcon 圆润方角图标，区别于一般播放器方块。
                                Icon(
                                    painter = painterResource(R.drawable.ic_webui_composer_stop),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = sendContentColor,
                                )
                            ComposerActionVisualState.Send ->
                                // 使用 WebUI ComposerSendIcon 向上箭头，替代与品牌气质不符的纸飞机图标。
                                Icon(
                                    painter = painterResource(R.drawable.ic_webui_composer_send),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = sendContentColor,
                                )
                        }
                    }
                }
            }
        }
    }
}
