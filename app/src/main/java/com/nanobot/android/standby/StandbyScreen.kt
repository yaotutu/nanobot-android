package com.nanobot.android.standby

import android.animation.ValueAnimator
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.unit.IntSize
import com.nanobot.android.R
import kotlinx.coroutines.delay

@Composable
internal fun StandbyScreen(onExit: () -> Unit) {
    val view = LocalView.current
    val animate = remember { mutableStateOf(false) }
    val foreground = remember { mutableStateOf(false) }
    var gazeTarget by remember { mutableStateOf(Offset.Zero) }
    var tapSignal by remember { mutableIntStateOf(0) }
    val reaction = remember { Animatable(0f) }
    val gaze = animateOffsetAsState(gazeTarget, tween(135), label = "standbyGaze")
    LaunchedEffect(tapSignal, foreground.value) {
        if (tapSignal == 0 || !foreground.value) {
            reaction.snapTo(0f)
        } else if (animate.value) {
            // 再点一次直接打断当前回应，不排队播放之前的点按。
            reaction.animateTo(1f, tween(130))
            delay(220)
            reaction.animateTo(0f, tween(360))
        } else {
            // 关闭系统动画仍能收到静态表情反馈，不播放抬头或摇摆。
            reaction.snapTo(1f)
            delay(620)
            reaction.snapTo(0f)
        }
    }
    LifecycleResumeEffect(view) {
        // 只在前台的待机画面持续绘制；返回桌面、锁屏或系统弹层拿走活动焦点后停在坐姿。
        foreground.value = true
        animate.value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ValueAnimator.areAnimatorsEnabled()
        } else {
            // Android 7 没有系统查询方法，使用同一动画时长设置保留减少动态效果的选择。
            Settings.Global.getFloat(view.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }
        onPauseOrDispose {
            animate.value = false
            foreground.value = false
            gazeTarget = Offset.Zero
            tapSignal = 0
        }
    }
    if (foreground.value) {
        DisposableEffect(view) {
            val previous = view.keepScreenOn
            // 模式开在桌面上时可以一直看见角色，离开以后还原页面自己的熄屏策略。
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = previous }
        }
    }
    BackHandler(onBack = onExit)

    val roleLabel = stringResource(R.string.standby_mascot)
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(Color(0xFF10191D))
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // 用窗口可用的短边排布，横屏和分屏优先确保耳朵、尾巴与脚掌都保留在画面内。
        val side = minOf(maxWidth, maxHeight) * 0.88f
        val phase = if (animate.value) {
            rememberInfiniteTransition(label = "standbyPose").animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(9_600, easing = LinearEasing)),
                label = "standbyCycle",
            )
        } else {
            null
        }
        Canvas(
            Modifier.align(Alignment.Center)
                .size(side.coerceAtMost(520.dp))
                // 单击回应可以经 TalkBack 或键盘触发，拖动仅改变临时注视方向。
                .semantics { contentDescription = roleLabel }
                .clickable(interactionSource = null, indication = null, role = Role.Button) {
                    tapSignal++
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { gazeTarget = normalizedGaze(it, size) },
                        onDragEnd = { gazeTarget = Offset.Zero },
                        onDragCancel = { gazeTarget = Offset.Zero },
                    ) { change, _ ->
                        change.consume()
                        gazeTarget = normalizedGaze(change.position, size)
                    }
                },
        ) {
            // 在绘制阶段读取时间，动画的每帧只更新角色，不重组页面或导航入口。
            drawSeatedNanobot(
                phase = phase?.value ?: 0f,
                look = if (animate.value) gaze.value else gazeTarget,
                reaction = reaction.value,
                reducedMotion = !animate.value,
            )
        }
        IconButton(
            onClick = onExit,
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
        ) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = stringResource(R.string.standby_exit),
                tint = Color(0xFFBAC6C7),
            )
        }
    }
}


// 把拖动位置映射到角色坐标，窗口变化或手指越过舞台边缘时眼睛仍留在面罩内。
private fun normalizedGaze(position: Offset, size: IntSize): Offset = Offset(
    x = (position.x * 2f / size.width - 1f).coerceIn(-1f, 1f),
    y = (position.y * 2f / size.height - 1f).coerceIn(-1f, 1f),
)
