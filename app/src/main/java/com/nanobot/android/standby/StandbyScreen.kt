package com.nanobot.android.standby

import android.animation.ValueAnimator
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.nanobot.android.R

@Composable
internal fun StandbyScreen(onExit: () -> Unit) {
    val view = LocalView.current
    val animate = remember { mutableStateOf(false) }
    val foreground = remember { mutableStateOf(false) }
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
    val shadow = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f)
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // 用窗口可用的短边排布，横屏和分屏优先确保耳朵、尾巴与脚掌都保留在画面内。
        val side = minOf(maxWidth, maxHeight) * 0.76f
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
                .semantics { contentDescription = roleLabel },
        ) {
            // 在绘制阶段读取时间，动画的每帧只更新角色，不重组页面或导航入口。
            drawSeatedNanobot(phase?.value ?: 0f, shadow)
        }
        IconButton(
            onClick = onExit,
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
        ) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = stringResource(R.string.standby_exit),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
