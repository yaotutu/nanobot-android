package com.nanobot.android.standby

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val Turn = 2f * PI.toFloat()
private val AccentColors = listOf(Color(0xFFFFC484), Color(0xFFF5907C), Color(0xFFA9DDC8), Color(0xFFAEBFFE))

/** 绘制圆脸背后的状态反馈，装饰保持在 1.45 个半径内，避免窄窗口裁切。 */
internal fun DrawScope.drawStandbyMotionEffect(
    motion: StandbyMotion,
    center: Offset,
    radius: Float,
    cycle: Float,
    running: Boolean,
) {
    val fraction = cycle / Turn % 1f
    val degrees = fraction * 360f
    val ink = MascotFill
    when (motion) {
        StandbyMotion.Thinking, StandbyMotion.Working, StandbyMotion.Dictating -> {
            // 思考点逐颗提亮；工作用更紧凑的条形；听写用从中间向两侧延伸的声纹。
            val count = if (motion == StandbyMotion.Dictating) 5 else 3
            for (index in 0 until count) {
                val x = (index - (count - 1) / 2f) * radius * .17f
                val strength = if (running) ((sin(cycle - index * .8f) + 1f) / 2f) else .6f
                val mark = center + Offset(x, radius * 1.18f)
                if (motion == StandbyMotion.Thinking) {
                    drawCircle(ink.copy(alpha = .4f + strength * .6f), radius * .041f, mark)
                } else {
                    val height = radius * (.026f + strength * .056f)
                    drawLine(ink, mark - Offset(0f, height), mark + Offset(0f, height), radius * .031f, StrokeCap.Round)
                }
            }
        }
        StandbyMotion.Searching, StandbyMotion.Orbit, StandbyMotion.Radar, StandbyMotion.Progress -> {
            val ring = radius * 1.11f
            if (motion == StandbyMotion.Orbit) {
                // 轨道环绕角色，沿环移动的亮点保留独立的运动方向。
                drawCircle(ink.copy(alpha = .28f), ring, center, style = Stroke(radius * .023f))
                drawCircle(ink, radius * .062f, center + polar(ring, cycle))
                return
            }
            if (motion == StandbyMotion.Radar || motion == StandbyMotion.Progress) {
                drawCircle(ink.copy(alpha = .25f), ring, center, style = Stroke(radius * .024f))
            }
            val start = when (motion) {
                StandbyMotion.Progress -> -90f
                StandbyMotion.Searching -> 180f + sin(cycle) * 110f
                else -> degrees - 90f
            }
            val sweep = when (motion) {
                StandbyMotion.Progress -> if (running) 32f + (1f - cos(cycle)) * 145f else 175f
                StandbyMotion.Radar -> 72f
                else -> 50f
            }
            drawArc(ink, start, sweep, false, center - Offset(ring, ring), Size(ring * 2f, ring * 2f),
                style = Stroke(radius * .037f, cap = StrokeCap.Round))
            if (motion == StandbyMotion.Radar) {
                val dotAngle = cycle + .6f
                drawCircle(ink.copy(alpha = .68f), radius * .034f, center + polar(ring + radius * .16f, dotAngle))
            }
        }
        StandbyMotion.Spawning, StandbyMotion.Alerting, StandbyMotion.PoweringDown, StandbyMotion.Waking -> {
            // 唤醒的光圈轻且短，出现向外扩散，提醒交错闪烁，关机反向收拢。
            val count = if (motion == StandbyMotion.Alerting || motion == StandbyMotion.Spawning) 2 else 1
            for (index in 0 until count) {
                val phase = if (running) (fraction + index * .5f) % 1f else .3f
                val extent = if (motion == StandbyMotion.PoweringDown) 1f - phase else phase
                val alpha = when (motion) {
                    StandbyMotion.Waking, StandbyMotion.PoweringDown -> .32f
                    else -> .60f
                }
                // 先亮起、再扩散隐去，环回到起点时已经透明，避免状态环突然闪回。
                val visibility = sin(phase * PI.toFloat()) * (1f - phase * .55f)
                drawCircle(ink.copy(alpha = alpha * visibility), radius * (1.045f + extent * .30f),
                    center, style = Stroke(radius * .034f))
            }
        }
        StandbyMotion.Writing, StandbyMotion.Sending, StandbyMotion.Receiving, StandbyMotion.Uploading -> {
            // 用短划的行进方向传达上行、发出和接收。书写保留左右往返的笔画。
            val angle = when (motion) {
                StandbyMotion.Uploading -> -90f
                StandbyMotion.Sending -> -12f
                StandbyMotion.Receiving -> 168f
                else -> 70f
            }
            for (index in 0..2) {
                val phase = if (running) (fraction + index / 3f) % 1f else index / 3f
                val progress = if (motion == StandbyMotion.Receiving) 1f - phase else phase
                val x = radius * (1.04f + progress * .29f)
                val y = radius * (index - 1) * .15f
                val mark = center + Offset(x, y)
                rotate(angle, center) {
                    val tint = ink.copy(alpha = .3f + .7f * sin(phase * PI.toFloat()))
                    val end = if (motion == StandbyMotion.Writing) Offset(0f, radius * .10f) else Offset(radius * .10f, 0f)
                    drawLine(tint, mark, mark + end, radius * .037f, StrokeCap.Round)
                }
            }
        }
        StandbyMotion.Celebrate, StandbyMotion.Playful, StandbyMotion.Surprised, StandbyMotion.Excited -> {
            // 庆祝和玩耍用彩色粒子。惊讶与兴奋只给短亮线，避免所有情绪共享同一个爆发效果。
            val colorBurst = motion == StandbyMotion.Celebrate || motion == StandbyMotion.Playful
            val count = if (motion == StandbyMotion.Celebrate) 12 else if (colorBurst) 7 else 5
            for (index in 0 until count) {
                val angle = index * Turn / count + if (motion == StandbyMotion.Playful) cycle else -.4f
                val progress = if (running) (fraction + (index % 4) * .06f) % 1f else .36f
                val alpha = sin(progress * PI.toFloat())
                // 粒子离开圆脸时速度较快，向外扩散时逐渐减速。
                val distance = progress * (2f - progress)
                val mark = center + polar(radius * (1.04f + distance * .34f), angle)
                if (colorBurst) {
                    val color = AccentColors[index % AccentColors.size].copy(alpha = alpha)
                    drawCircle(color, radius * (.024f + index % 3 * .009f) * (1f - progress * .34f), mark)
                } else {
                    drawLine(ink.copy(alpha = alpha * .75f), mark, mark + polar(radius * .07f, angle),
                        radius * .024f, StrokeCap.Round)
                }
            }
        }
        else -> Unit
    }
}

private fun polar(distance: Float, radians: Float): Offset =
    Offset(cos(radians) * distance, sin(radians) * distance)
