package com.nanobot.android.standby

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private val shellLight = Color(0xFFFFDDB8)
private val shellWarm = Color(0xFFE8A778)
private val shellShade = Color(0xFF925847)
private val faceplate = Color(0xFF222329)
private val eye = Color(0xFFCBEACC)
private val floor = Color(0xFF1C292D)

private val headShell = Brush.linearGradient(
    colors = listOf(shellLight, shellWarm, shellShade),
    start = Offset(106f, 84f),
    end = Offset(224f, 225f),
)
private val bodyShell = Brush.linearGradient(
    colors = listOf(shellLight, shellWarm, shellShade),
    start = Offset(124f, 173f),
    end = Offset(199f, 255f),
)

/**
 * 角色使用 320×320 的舞台坐标。待机动画控制呼吸、眨眼和尾巴；
 * 触摸只控制注视与回应，动作完成后回到同一个坐姿。
 */
internal fun DrawScope.drawSeatedNanobot(
    phase: Float,
    look: Offset,
    reaction: Float,
    reducedMotion: Boolean,
    voice: StandbyVoice,
) {
    val zoom = size.minDimension / 320f
    val breath = sin(phase * 4 * PI).toFloat()
    val tailSway = sin(phase * 2 * PI).toFloat()
    val motion = if (reducedMotion) 0f else reaction
    val blink = maxOf(blinkNear(phase, 0.26f), blinkNear(phase, 0.71f))
    scale(zoom, zoom, pivot = Offset.Zero) {
        // 让阴影固定在脚下。头部和尾巴的变化有明确支点，角色不会整张上下漂浮。
        drawOval(floor, Offset(75f, 229f), Size(170f, 27f))
        drawOval(Color(0xFF0B1113), Offset(104f, 239f), Size(120f, 12f))

        val tail = Path().apply {
            moveTo(183f, 224f)
            cubicTo(213f, 243f, 247f, 227f, 237f + tailSway * 5f, 207f)
            quadraticTo(231f + tailSway * 5f, 200f - motion * 9f, 223f + tailSway * 5f, 211f - motion * 7f)
        }
        drawPath(tail, shellShade, style = Stroke(17f, cap = StrokeCap.Round))
        translate(top = -2f) {
            drawPath(tail, shellWarm, style = Stroke(12f, cap = StrokeCap.Round))
        }
        scale(1f + 0.012f * breath, 1f + 0.028f * breath, pivot = Offset(160f, 239f)) {
            drawOval(bodyShell, Offset(114f, 169f), Size(91f, 76f))
            drawOval(Color(0xFFF5C999), Offset(137f, 182f), Size(48f, 46f))
        }
        drawRoundRect(shellShade, Offset(107f, 222f), Size(44f, 23f), CornerRadius(12f))
        drawRoundRect(shellShade, Offset(169f, 222f), Size(44f, 23f), CornerRadius(12f))
        drawRoundRect(shellWarm, Offset(114f, 220f), Size(37f, 20f), CornerRadius(10f))
        drawRoundRect(shellWarm, Offset(169f, 220f), Size(37f, 20f), CornerRadius(10f))

        translate(top = -breath * 1.6f - motion * 8f) {
            rotate(
                degrees = (if (reducedMotion) 0f else look.x * 8f) + tailSway * 1.4f - motion * 4f,
                pivot = Offset(160f, 176f),
            ) {
                // 角色只展示当前真实音频阶段，播报开始前仍保持处理表情。
                val mouth = if (voice == StandbyVoice.Speaking) 3f + abs(sin(phase * 56 * PI)).toFloat() * 7f else 0f
                val attention = if (voice == StandbyVoice.Listening) 0.32f else reaction
                drawHead(look, blink, attention, motion, mouth)
            }
        }
    }
}

private fun blinkNear(phase: Float, center: Float): Float =
    (1f - abs(phase - center) / 0.012f).coerceAtLeast(0f)

private fun DrawScope.drawHead(look: Offset, blink: Float, reaction: Float, motion: Float, mouth: Float) {
    val ears = Path().apply {
        moveTo(107f, 124f)
        quadraticTo(91f, 96f, 102f, 80f - motion * 4f)
        quadraticTo(111f, 72f - motion * 7f, 136f, 101f)
        lineTo(184f, 101f)
        quadraticTo(210f, 73f - motion * 7f, 219f, 81f - motion * 4f)
        quadraticTo(229f, 95f, 213f, 124f)
        close()
    }
    drawPath(ears, headShell)
    drawRoundRect(headShell, Offset(94f, 98f), Size(132f, 104f), CornerRadius(37f))
    drawRoundRect(Color(0xFFFBE3C6), Offset(106f, 115f), Size(108f, 72f), CornerRadius(29f))
    drawRoundRect(faceplate, Offset(109f, 117f), Size(102f, 67f), CornerRadius(27f))

    // 眼睛在面罩内部寻找触点，眨眼与喜悦用不同轮廓表达。
    val gazeX = look.x * 9f
    val gazeY = look.y * 6f
    drawEye(141f + gazeX, 150f + gazeY, blink, reaction)
    drawEye(179f + gazeX, 150f + gazeY, blink, reaction)
    val mouthY = 168f + gazeY * 0.45f
    if (mouth > 0f) {
        drawOval(eye, Offset(155f + gazeX, mouthY - mouth / 2f), Size(10f, mouth))
        return
    }
    drawPath(
        Path().apply {
            moveTo(155f + gazeX, mouthY)
            quadraticTo(160f + gazeX, mouthY + 5f + reaction * 4f, 165f + gazeX, mouthY)
        },
        eye.copy(alpha = 0.84f),
        style = Stroke(2.2f, cap = StrokeCap.Round),
    )
}

private fun DrawScope.drawEye(x: Float, y: Float, blink: Float, reaction: Float) {
    if (reaction > 0.45f) {
        drawPath(
            Path().apply {
                moveTo(x - 7f, y + 2f)
                quadraticTo(x, y - 11f, x + 7f, y + 2f)
            },
            eye,
            style = Stroke(3.7f, cap = StrokeCap.Round),
        )
    } else {
        val height = 21f * (1f - blink * 0.87f)
        drawRoundRect(eye, Offset(x - 6f, y - height / 2), Size(12f, height), CornerRadius(6f))
    }
}
