package com.nanobot.android.standby

import android.animation.ValueAnimator
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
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
import com.nanobot.android.BuildConfig
import com.nanobot.android.R

@Composable
internal fun StandbyScreen(onExit: () -> Unit) {
    val view = LocalView.current
    val animate = remember { mutableStateOf(false) }
    val foreground = remember { mutableStateOf(false) }
    var gazeTarget by remember { mutableStateOf<Offset?>(null) }
    var tapSignal by remember { mutableIntStateOf(0) }
    var previewMotion by remember { mutableStateOf<StandbyMotion?>(null) }

    LifecycleResumeEffect(view) {
        // 只在前台的待机画面持续绘制；返回桌面、锁屏或系统弹层拿走活动焦点后停止角色动效。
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
            gazeTarget = null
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

    val roleLabel = stringResource(R.string.app_name)
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(Color(0xFF10191D))
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // 按可用短边给动画留出呼吸和变形空间，让横屏时的角色也有足够的上下留白。
        val side = minOf(maxWidth, (maxHeight - 86.dp).coerceAtLeast(0.dp)) * 0.88f
        Box(Modifier.align(Alignment.Center).size(side.coerceAtMost(520.dp))) {
            StandbyMascot(
                motion = previewMotion ?: StandbyMotion.Idle,
                running = animate.value && foreground.value,
                tap = tapSignal,
                gaze = gazeTarget,
                modifier = Modifier.matchParentSize(),
            )
            // 触控层统一接收无障碍点按和拖动，下面的 Canvas 只绘制角色。
            Box(
                Modifier.matchParentSize()
                    .semantics { contentDescription = roleLabel }
                    .clickable(interactionSource = null, indication = null, role = Role.Button) {
                        tapSignal++
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { gazeTarget = normalizedGaze(it, size) },
                            onDragEnd = { gazeTarget = null },
                            onDragCancel = { gazeTarget = null },
                        ) { change, _ ->
                            change.consume()
                            gazeTarget = normalizedGaze(change.position, size)
                        }
                    },
            )
        }
        if (BuildConfig.DEBUG) {
            StandbyMotionPreview(
                motion = previewMotion,
                onMotionChange = { previewMotion = it },
                active = foreground.value,
                modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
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


// 把拖动位置映射到角色坐标，窗口变化或手指越过舞台边缘时视线偏移仍受动画舞台约束。
private fun normalizedGaze(position: Offset, size: IntSize): Offset = Offset(
    x = (position.x * 2f / size.width - 1f).coerceIn(-1f, 1f),
    y = (position.y * 2f / size.height - 1f).coerceIn(-1f, 1f),
)
