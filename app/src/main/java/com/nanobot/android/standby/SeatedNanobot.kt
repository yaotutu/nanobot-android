package com.nanobot.android.standby

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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

private val amber = Color(0xFFF4A949)
private val orange = Color(0xFFEF8E30)
private val furShade = Color(0xFFD97029)
private val chest = Color(0xFFFFD69D)
private val ear = Color(0xFFD66B2C)
private val ink = Color(0xFF713519)
private val eyeGlint = Color(0xFFFFF3E2)

/** 坐姿以 320×320 为绘制坐标，轮廓沿用 Nanobot 猫脸的暖橙色和折面。 */
internal fun DrawScope.drawSeatedNanobot(phase: Float, shadow: Color) {
    val zoom = size.minDimension / 320f
    val breath = sin(phase * 4f * PI).toFloat()
    val tailSway = sin(phase * 2f * PI).toFloat()
    val headTilt = sin(phase * 2f * PI).toFloat() * 1.8f
    // 两次眨眼使用短小、不等间隔的时间窗，循环首尾都是睁眼，避免循环边界跳动。
    val eyeOpen = 1f - maxOf(blink(phase, 0.30f), blink(phase, 0.73f)) * 0.92f

    scale(zoom, zoom, pivot = Offset.Zero) {
        drawOval(shadow, topLeft = Offset(67f, 257f), size = Size(191f, 20f))

        // 尾巴只在后方轻摆，根部固定到坐着的身体，脚掌落点也保持不动。
        val tail = Path().apply {
            moveTo(193f, 234f)
            cubicTo(228f, 257f, 266f, 252f, 266f + tailSway * 5f, 220f)
            cubicTo(266f + tailSway * 5f, 206f, 256f + tailSway * 9f, 197f, 246f + tailSway * 9f, 199f)
        }
        drawPath(tail, furShade, style = Stroke(width = 25f, cap = StrokeCap.Round))
        drawPath(tail, orange, style = Stroke(width = 16f, cap = StrokeCap.Round))

        scale(1f + breath * 0.018f, 1f + breath * 0.025f, pivot = Offset(153f, 252f)) {
            drawOval(furShade, topLeft = Offset(93f, 166f), size = Size(123f, 97f))
            drawOval(orange, topLeft = Offset(96f, 159f), size = Size(113f, 99f))
            drawOval(chest, topLeft = Offset(115f, 175f), size = Size(75f, 79f))
        }
        drawOval(furShade, topLeft = Offset(85f, 226f), size = Size(58f, 35f))
        drawOval(furShade, topLeft = Offset(168f, 226f), size = Size(58f, 35f))
        drawOval(amber, topLeft = Offset(105f, 238f), size = Size(44f, 26f))
        drawOval(amber, topLeft = Offset(162f, 238f), size = Size(44f, 26f))
        drawLine(furShade, Offset(153f, 229f), Offset(153f, 256f), 2f, StrokeCap.Round)

        // 呼吸带动头部微微起伏，转轴放在脖子上，避免整个角色在地面上下漂浮。
        translate(top = -breath * 2f) {
            rotate(headTilt, pivot = Offset(153f, 177f)) {
                drawHead(eyeOpen)
            }
        }
    }
}

private fun blink(phase: Float, center: Float): Float {
    val distance = abs(phase - center) / 0.011f
    return (1f - distance).coerceAtLeast(0f)
}

private fun DrawScope.drawHead(eyeOpen: Float) {
    val face = Path().apply {
        moveTo(73f, 116f)
        lineTo(75f, 58f)
        quadraticTo(76f, 48f, 85f, 54f)
        lineTo(116f, 77f)
        quadraticTo(151f, 66f, 191f, 77f)
        lineTo(226f, 54f)
        quadraticTo(235f, 48f, 235f, 59f)
        lineTo(236f, 116f)
        quadraticTo(246f, 157f, 226f, 174f)
        lineTo(189f, 201f)
        quadraticTo(176f, 211f, 153f, 211f)
        quadraticTo(130f, 211f, 116f, 201f)
        lineTo(81f, 174f)
        quadraticTo(62f, 157f, 73f, 116f)
        close()
    }
    drawPath(face, amber)
    // 用矢量折面塑形，右颊和额头保留标志的深浅分区。
    drawPath(Path().apply {
        moveTo(153f, 72f)
        quadraticTo(172f, 71f, 191f, 77f)
        lineTo(226f, 54f)
        quadraticTo(235f, 48f, 235f, 59f)
        lineTo(236f, 116f)
        quadraticTo(246f, 157f, 226f, 174f)
        lineTo(189f, 201f)
        quadraticTo(176f, 211f, 153f, 211f)
        close()
    }, orange)
    drawPath(Path().apply {
        moveTo(85f, 67f)
        lineTo(103f, 83f)
        lineTo(84f, 100f)
        close()
        moveTo(225f, 67f)
        lineTo(207f, 83f)
        lineTo(226f, 100f)
        close()
    }, ear)
    drawPath(Path().apply {
        moveTo(141f, 74f)
        lineTo(165f, 74f)
        lineTo(156f, 112f)
        quadraticTo(153f, 119f, 150f, 112f)
        close()
    }, furShade.copy(alpha = 0.65f))
    drawOval(chest, topLeft = Offset(113f, 158f), size = Size(80f, 48f))
    drawOval(eyeGlint.copy(alpha = 0.28f), topLeft = Offset(79f, 145f), size = Size(26f, 15f))
    drawOval(eyeGlint.copy(alpha = 0.25f), topLeft = Offset(203f, 145f), size = Size(26f, 15f))

    // 高光与眼睛共用开合比例，闭眼时只剩平滑的短线。
    for (x in listOf(116f, 190f)) {
        val height = 23f * eyeOpen
        drawOval(ink, topLeft = Offset(x - 7f, 137f - height / 2), size = Size(14f, height))
        if (eyeOpen > 0.5f) drawCircle(eyeGlint, 2.5f, Offset(x - 1.5f, 133f))
    }
    drawPath(Path().apply {
        moveTo(143f, 168f)
        quadraticTo(153f, 164f, 163f, 168f)
        quadraticTo(153f, 181f, 143f, 168f)
        close()
    }, ink)
    drawPath(Path().apply {
        moveTo(153f, 175f)
        quadraticTo(153f, 187f, 142f, 184f)
        moveTo(153f, 175f)
        quadraticTo(153f, 187f, 164f, 184f)
    }, ink, style = Stroke(width = 2f, cap = StrokeCap.Round))
}
