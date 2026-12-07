package com.nanobot.android.standby

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val VoiceSlices = 12
internal val QuietVoiceWaveform = FloatArray(VoiceSlices)

/** 把短音频块的时域能量压成等长片段，绘制端只读这份快照，原始音频留在各自的音频链路。 */
internal inline fun voiceWaveform(
    sampleCount: Int,
    noiseFloor: Float,
    range: Float,
    sampleAt: (Int) -> Float,
): FloatArray {
    if (sampleCount < QuietVoiceWaveform.size) return QuietVoiceWaveform
    return FloatArray(QuietVoiceWaveform.size) { index ->
        val start = index * sampleCount / QuietVoiceWaveform.size
        val end = (index + 1) * sampleCount / QuietVoiceWaveform.size
        var energy = 0f
        for (sampleIndex in start until end) {
            val sample = sampleAt(sampleIndex)
            energy += sample * sample
        }
        val rms = sqrt(energy / (end - start))
        sqrt(((rms - noiseFloor) / range).coerceIn(0f, 1f))
    }
}

/** 角色外围的即时语音反馈；缓存路径和缓动缓冲，绘制时不写 Compose 状态。 */
internal class StandbyVoiceHalo {
    private val levels = FloatArray(VoiceSlices)
    private val outline = Path()
    private val innerOutline = Path()

    fun draw(
        scope: DrawScope,
        waveform: FloatArray,
        center: Offset,
        radius: Float,
        color: Color,
        time: Float,
    ) = with(scope) {
        // 每段按同样的速度跟进真实包络。抬起跟手，停顿稍缓收回，避免麦克风采样边界抖动。
        for (index in levels.indices) {
            val delta = waveform[index] - levels[index]
            levels[index] += delta * if (delta > 0f) .45f else .23f
        }
        val strength = levels.average().toFloat()
        if (strength < .012f) return@with

        outline.rewind()
        innerOutline.rewind()
        val pointCount = VoiceSlices * 8
        for (point in 0 until pointCount) {
            val angle = point * 2f * PI.toFloat() / pointCount
            val slice = point * VoiceSlices.toFloat() / pointCount
            val index = slice.toInt()
            val fraction = slice - index
            val interpolation = fraction * fraction * (3f - 2f * fraction)
            val envelope = levels[index] + (levels[(index + 1) % VoiceSlices] - levels[index]) * interpolation
            // 两条轮廓共享同一份真实信号；相位只改变轮廓的细部流向，静音不会凭空起伏。
            val ripple = sin(angle * 5f - time * PI.toFloat() / 3f) * envelope
            val distance = radius * (1.045f + envelope * .24f + ripple * .055f)
            val innerDistance = radius * (1.018f + envelope * .14f - ripple * .04f)
            val x = cos(angle)
            val y = sin(angle)
            if (point == 0) {
                outline.moveTo(center.x + x * distance, center.y + y * distance)
                innerOutline.moveTo(center.x + x * innerDistance, center.y + y * innerDistance)
            } else {
                outline.lineTo(center.x + x * distance, center.y + y * distance)
                innerOutline.lineTo(center.x + x * innerDistance, center.y + y * innerDistance)
            }
        }
        outline.close()
        innerOutline.close()
        drawPath(outline, color.copy(alpha = strength * .66f), style = Stroke(radius * .018f))
        drawPath(innerOutline, color.copy(alpha = strength * .34f), style = Stroke(radius * .010f))
    }
}
