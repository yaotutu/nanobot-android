package com.nanobot.android.standby

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

internal val MascotFill = Color(0xFFFFC484)
private val MascotEyes = Color(0xFF10191D)

@Composable
internal fun StandbyMascot(
    motion: StandbyMotion,
    running: Boolean,
    tap: Int,
    gaze: Offset?,
    modifier: Modifier = Modifier,
) {
    val faceTarget = motion.faceTarget
    val tiltTarget = motion.tilt
    // 手指只改变注视方向。抬手时状态目标仍来自语音阶段，避免回到上一个阶段的姿势。
    val lookTarget = gaze?.let { it * .50f } ?: faceTarget
    val look = if (running) animateOffsetAsState(lookTarget, tween(180), label = "mascotLook") else null
    val tilt = if (running) animateFloatAsState(tiltTarget, tween(240), label = "mascotTilt") else null
    val clock = if (running) {
        rememberInfiniteTransition(label = "mascotClock").animateFloat(
            initialValue = 0f,
            targetValue = 12f,
            animationSpec = infiniteRepeatable(tween(12_000, easing = LinearEasing)),
            label = "mascotTime",
        )
    } else {
        null
    }

    val bounce = remember { Animatable(0f) }
    LaunchedEffect(tap, running) {
        // 新点按会取消上一轮回弹。离开前台或关闭系统动画时清零，
        // 返回页面不会接着播放上一轮点按。
        bounce.snapTo(0f)
        if (tap == 0 || !running) return@LaunchedEffect
        bounce.animateTo(
            targetValue = 0f,
            animationSpec = keyframes {
                durationMillis = 540
                -0.24f at 55
                1f at 190
                -0.20f at 340
                0.13f at 445
            },
        )
    }

    Canvas(modifier) {
        // 在绘制时采样动画，连续帧只重画角色，不重组语音控制或导航。
        // 采用和预览一致的直径占比，给两侧注视和向上回弹留出空间。
        val radius = size.minDimension * .32f
        val time = clock?.value ?: 0f
        val reaction = if (running) bounce.value else 0f
        // 所有频率都在 12 秒内完成整数个周期，循环边界不会突然改变姿势。
        val cycle = time * PI.toFloat() * motion.beats / 6f
        val wave = sin(cycle)
        val breath = sin(time * PI.toFloat() / 3f) * .012f + wave * motion.pulse
        val restingLook = look?.value ?: faceTarget
        val drift = if (gaze == null) {
            Offset(sin(time * PI.toFloat() / 2f) * .045f + wave * motion.sway, sin(time * PI.toFloat() / 3f) * .035f)
        } else {
            Offset.Zero
        }
        val face = (restingLook + drift) * radius
        val lift = motion.lift * if (running) (.5f + .5f * wave) else 0f
        val orbCenter = center - Offset(0f, (reaction * .19f + lift) * radius)
        // 两次短眨眼分散在循环里。压缩以眼睛自己的中心为轴，视线方向不会跳动。
        val blink = minOf(abs(time - 4.1f), abs(time - 9.7f)).times(9f).coerceIn(.14f, 1f)
        val eyeTilt = (tilt?.value ?: tiltTarget) + reaction * 9f
        val eyeWidth = radius * .185f
        val eyeHeight = radius * .44f * motion.lids * blink
        drawStandbyMotionEffect(motion, orbCenter, radius, cycle, running)


        scale(1f + breath - reaction * .05f, 1f + breath + reaction * .075f, orbCenter) {
            drawCircle(MascotFill, radius = radius, center = orbCenter)
            val faceCenter = orbCenter + face
            for (eye in 0..1) {
                val side = if (eye == 0) -1f else 1f
                val eyeCenter = faceCenter + Offset(side * radius * .224f, side * radius * eyeTilt * .002f)
                // 两只眼可用不同的开合与倾斜角度，避免把怀疑、好奇和困惑都画成斜视。
                val height = if (motion.eyes == StandbyEyes.Asymmetric && eye == 0) eyeHeight * .56f else eyeHeight
                val angle = eyeTilt + when (motion.eyes) {
                    StandbyEyes.Scowl -> side * -32f
                    StandbyEyes.Worried -> side * 28f
                    else -> 0f
                }
                rotate(angle, eyeCenter) {
                    if (motion.eyes == StandbyEyes.Smile) {
                        val arch = eyeWidth * 1.18f
                        drawArc(
                            color = MascotEyes,
                            startAngle = 194f,
                            sweepAngle = 152f,
                            useCenter = false,
                            topLeft = eyeCenter - Offset(arch / 2f, arch * .30f),
                            size = Size(arch, arch * .76f * blink),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(radius * .060f, cap = androidx.compose.ui.graphics.StrokeCap.Round),
                        )
                    } else {
                        val width = if (motion.eyes == StandbyEyes.Closed) eyeWidth * 1.4f else eyeWidth
                        drawRoundRect(
                            color = MascotEyes,
                            topLeft = eyeCenter - Offset(width / 2, height / 2),
                            size = Size(width, height),
                            cornerRadius = CornerRadius(minOf(width, height) / 2),
                        )
                    }
                }
            }
        }
    }
}
