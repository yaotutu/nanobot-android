package com.nanobot.android.standby

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.PI
import kotlin.math.sin

internal val MascotFill = Color(0xFFFFC484)
private val MascotEyes = Color(0xFF10191D)

@Composable
internal fun StandbyMascot(
    motion: StandbyMotion,
    running: Boolean,
    tap: Int,
    wakeAcknowledged: Boolean,
    voice: StandbyVoice,
    voiceWaveform: () -> FloatArray,
    gaze: Offset?,
    modifier: Modifier = Modifier,
) {
    val faceTarget = motion.faceTarget
    val tiltTarget = motion.tilt
    // 手指只改变注视方向。抬手时状态目标仍来自语音阶段，避免回到上一个阶段的姿势。
    val lookTarget = gaze?.let { it * .50f } ?: faceTarget
    val look = if (running) animateOffsetAsState(lookTarget, spring(dampingRatio = .88f, stiffness = 560f), label = "mascotLook") else null
    val tilt = if (running) animateFloatAsState(tiltTarget, tween(340), label = "mascotTilt") else null
    // 注视方向先到位，眼睑和头部倾斜稍后收稳，让表情切换有先后关系。
    val lids = if (running) animateFloatAsState(motion.lids, tween(270), label = "mascotLids") else null
    val smileTarget = if (motion.eyes == StandbyEyes.Smile) 1f else 0f
    val smile = if (running) animateFloatAsState(smileTarget, tween(180), label = "mascotSmile") else null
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
        // 连点时从当前姿势再次蓄力，避免角色突然跳回圆心；后台和减少动效仍立即归位。
        if (tap == 0 || !running) {
            bounce.snapTo(0f)
            return@LaunchedEffect
        }
        bounce.animateTo(-.22f, tween(78, easing = FastOutSlowInEasing))
        bounce.animateTo(.91f, tween(155, easing = LinearOutSlowInEasing))
        bounce.animateTo(0f, spring(dampingRatio = .66f, stiffness = 155f))
    }

    val wakeProgress = remember { Animatable(1f) }
    LaunchedEffect(wakeAcknowledged, running) {
        // 每轮实际唤醒只扩散一次。退出录音或关闭系统动效时立即清除残留光环。
        wakeProgress.snapTo(1f)
        if (wakeAcknowledged && running) {
            wakeProgress.snapTo(0f)
            wakeProgress.animateTo(1f, tween(durationMillis = 680, easing = LinearEasing))
        }
    }

    Box(modifier.drawWithCache {
        val radius = size.minDimension * .32f
        // 光源绑定在角色自己的坐标系。渐变和线宽放在绘制缓存中，
        // 每帧通过平移、缩放和透明度合成，也不会因为回弹重新创建着色器。
        val skin = Brush.radialGradient(
            0f to Color(0xFFFFDFAD),
            .59f to MascotFill,
            1f to Color(0xFFF1A665),
            center = Offset(-.28f, -.38f) * radius,
            radius = radius * 1.5f,
        )
        val rim = Brush.linearGradient(
            listOf(Color(0x52FFF2D9), Color.Transparent, Color(0x256F3428)),
            start = Offset(-radius, -radius),
            end = Offset(radius, radius),
        )
        val shadow = Brush.radialGradient(
            listOf(Color(0x76020509), Color.Transparent),
            center = Offset.Zero,
            radius = radius,
        )
        val voiceHalo = StandbyVoiceHalo()
        val edge = Stroke(radius * .009f)
        val smileStroke = Stroke(radius * .055f, cap = StrokeCap.Round)
        onDrawBehind {
            // 动画值只在绘制阶段读取，眨眼、回弹和语音动效不让页面逐帧重组。
            val time = clock?.value ?: 0f
            val reaction = if (running) bounce.value else 0f
            // 所有频率都在 12 秒内完成整数个周期，循环边界不会突然改变姿势。
            val cycle = time * PI.toFloat() * motion.beats / 6f
            val wave = sin(cycle)
            val pulse = if (voice == StandbyVoice.Speaking) 0f else motion.pulse
            val breath = sin(time * PI.toFloat() / 3f) * .012f + wave * pulse
            val restingLook = look?.value ?: faceTarget
            val drift = if (gaze == null) {
                Offset(sin(time * PI.toFloat() / 2f) * .045f + wave * motion.sway, sin(time * PI.toFloat() / 3f) * .035f)
            } else {
                Offset.Zero
            }
            val face = (restingLook + drift) * radius
            val lift = motion.lift * if (running) (.5f + .5f * wave) else 0f
            val wakePhase = if (wakeAcknowledged && running) wakeProgress.value else 1f
            // 抬眼和光环共享同一个时钟，环扩散到最外侧时角色正好回到聆听姿势。
            val wakeLift = if (wakePhase < 1f) sin(wakePhase * PI.toFloat()) * .09f else 0f
            val orbCenter = center - Offset(0f, (reaction * .19f + lift + wakeLift) * radius)
            // 眨眼时快速合拢、稍慢睁开。闭眼类动作本身已有眼睑姿势，无需追加眨眼。
            val blink = if (motion.eyes == StandbyEyes.Closed) 1f else minOf(blinkAt(time, 4.1f), blinkAt(time, 9.7f))
            val eyeTilt = (tilt?.value ?: tiltTarget) + reaction * 9f
            val eyeWidth = radius * .185f
            val eyeHeight = radius * .44f * (lids?.value ?: motion.lids) * blink
            val smileBlend = smile?.value ?: smileTarget
            translate(center.x + radius * .12f, center.y + radius * .95f) {
                // 下方阴影形状集中在圆脸底部，角色离开基线越远，投影越淡。
                scale(.91f + reaction * .08f, .18f, Offset.Zero) {
                    drawCircle(shadow, radius, Offset.Zero, alpha = (1f - reaction * .31f).coerceIn(0f, 1f))
                }
            }
            val audioActive = voice == StandbyVoice.Listening || voice == StandbyVoice.Speaking
            if (audioActive && running) {
                // 聆听沿用暖色，播报用清浅的青色；休止时跟随真实包络淡出。
                val haloColor = if (voice == StandbyVoice.Listening) MascotFill else Color(0xFFA9DDC8)
                voiceHalo.draw(this, voiceWaveform(), orbCenter, radius, haloColor, time)
            } else if (!audioActive) {
                drawStandbyMotionEffect(motion, orbCenter, radius, cycle, running)
            }
            if (wakeLift > 0f) {
                drawCircle(
                    color = MascotFill.copy(alpha = wakeLift * 5.8f * (1f - wakePhase * .4f)),
                    radius = radius * (1.05f + wakePhase * .34f),
                    center = orbCenter,
                    style = Stroke(radius * .026f),
                )
            }

            scale(1f + breath - reaction * .05f, 1f + breath + reaction * .075f, orbCenter) {
                translate(orbCenter.x, orbCenter.y) {
                    drawCircle(skin, radius, Offset.Zero)
                    drawCircle(rim, radius - edge.width / 2f, Offset.Zero, style = edge)
                }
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
                        // 弧眼和胶囊眼在同一落点交接，进入开心或庆祝时不会闪切。
                        if (smileBlend > 0f) {
                            val arch = eyeWidth * 1.18f
                            drawArc(
                                color = MascotEyes,
                                startAngle = 194f,
                                sweepAngle = 152f,
                                useCenter = false,
                                topLeft = eyeCenter - Offset(arch / 2f, arch * .30f),
                                size = Size(arch, arch * .76f * blink),
                                style = smileStroke,
                                alpha = smileBlend,
                            )
                        }
                        if (smileBlend < 1f) {
                            val width = if (motion.eyes == StandbyEyes.Closed) eyeWidth * 1.4f else eyeWidth
                            drawRoundRect(
                                color = MascotEyes,
                                topLeft = eyeCenter - Offset(width / 2, height / 2),
                                size = Size(width, height),
                                cornerRadius = CornerRadius(minOf(width, height) / 2),
                                alpha = 1f - smileBlend,
                            )
                        }
                    }
                }
            }
        }
    })
}

/** 合眼约 85 毫秒，睁开约 155 毫秒；缓动保证贴合和张开时的速度连续。 */
private fun blinkAt(time: Float, closedAt: Float): Float {
    val elapsed = time - closedAt
    val openness = if (elapsed < 0f) -elapsed / .085f else elapsed / .155f
    val t = openness.coerceIn(0f, 1f)
    return .14f + .86f * t * t * (3f - 2f * t)
}
