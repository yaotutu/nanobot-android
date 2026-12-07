package com.nanobot.android.standby

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Base64
import android.os.SystemClock
import com.nanobot.android.feature.chat.EncodedVoiceRecording
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/** 同一个麦克风流同时提供预览和最终录音。缓冲按 30 秒封顶，快照不打断采集。 */
internal class StandbyLiveRecorder {
    private class Capture(val microphone: AudioRecord, var armed: Boolean) {
        val pcm = ByteArrayOutputStream()
        var bufferStart = 0L
        var turnStartedAt = SystemClock.elapsedRealtime()
        var lastSpeechAt = 0L
        var consecutiveVoice = 0
        var noiseFloor = 120.0
        @Volatile var waveform = QuietVoiceWaveform
            private set

        @Synchronized fun append(chunk: ByteArray, read: Int): Boolean {
            // 唤醒时只保留最近数秒；进入一轮录音后再使用原有的 30 秒上限。
            if (armed && pcm.size() + read > Rate * 2 * 4) {
                val old = pcm.toByteArray()
                val keep = Rate * 2 * 3
                bufferStart += old.size - keep
                pcm.reset()
                pcm.write(old, old.size - keep, keep)
            }
            val writable = minOf(read, Rate * 2 * 30 - pcm.size()) and -2
            if (writable <= 0) return false
            pcm.write(chunk, 0, writable)
            var energy = 0L
            for (index in 0 until writable step 2) {
                val sample = (chunk[index].toInt() and 255) or (chunk[index + 1].toInt() shl 8)
                energy += sample.toLong() * sample
            }
            // 用慢速上升、快速下降的噪声估计适配持续底噪。判定使用更新前的噪声线，
            // 连续两帧才算发声，避免瞬态噪声刷新停顿计时。
            val rms = sqrt(energy.toDouble() / (writable / 2))
            val threshold = maxOf(350.0, noiseFloor * 2.5)
            if (!armed) {
                // 原有 VAD 与缓冲不受绘制影响，只在正式录音时把短帧包络发布给 Canvas。
                waveform = voiceWaveform(
                    sampleCount = writable / 2,
                    noiseFloor = (noiseFloor / 24_000).toFloat().coerceAtLeast(.003f),
                    range = .13f,
                ) { index ->
                    val offset = index * 2
                    val sample = (chunk[offset].toInt() and 255) or (chunk[offset + 1].toInt() shl 8)
                    sample / 32768f
                }
            }
            val adjustment = if (rms < noiseFloor) .25 else .035
            noiseFloor += (rms.coerceAtMost(1600.0) - noiseFloor) * adjustment
            if (rms >= threshold) {
                consecutiveVoice++
                if (consecutiveVoice >= 2) lastSpeechAt = SystemClock.elapsedRealtime()
            } else {
                consecutiveVoice = 0
            }
            return true
        }

        @Synchronized fun wakeWindow(): Pair<Long, ByteArray>? {
            if (!armed || pcm.size() < Rate * 2 ||
                lastSpeechAt == 0L || SystemClock.elapsedRealtime() - lastSpeechAt > 1350L) return null
            val bytes = pcm.toByteArray()
            val from = (bytes.size - Rate * 2 * 5 / 2).coerceAtLeast(0)
            return (bufferStart + from) to bytes.copyOfRange(from, bytes.size)
        }

        @Synchronized fun promote(windowStart: Long, endMs: Long) {
            // 用词尾时间剪掉唤醒词，保留请求往返期间已经录到的后续命令。
            val bytes = pcm.toByteArray()
            val offset = ((windowStart + endMs * (Rate * 2 / 1000) - bufferStart)
                .coerceIn(0L, bytes.size.toLong()).toInt()) and -2
            pcm.reset()
            pcm.write(bytes, offset, bytes.size - offset)
            bufferStart = 0
            armed = false
            turnStartedAt = SystemClock.elapsedRealtime()
            // 词尾之后已有足够音频且最近仍在说话时保留发声状态，否则重新等待开口。
            if (bytes.size - offset < Rate * 2 * 3 / 10 ||
                lastSpeechAt < turnStartedAt - (bytes.size - offset) * 1000L / (Rate * 2)) {
                lastSpeechAt = 0
                consecutiveVoice = 0
            }
        }

        @Synchronized fun endState(now: Long): EndState =
            standbyUtteranceEnd(now, turnStartedAt, lastSpeechAt)
        lateinit var reader: Job
        // stop 与 release 共用锁；工作协程中的阻塞 read 不持有这把锁。
        @Synchronized fun stop() {
            if (microphone.state == AudioRecord.STATE_INITIALIZED) runCatching { microphone.stop() }
        }
        @Synchronized fun release() {
            microphone.release()
        }
    }
    private var active: Capture? = null

    @SuppressLint("MissingPermission") // 待机页只有在确认 RECORD_AUDIO 权限后才创建采集。
    fun start(scope: CoroutineScope, armed: Boolean = false) {
        check(active == null)
        val min = AudioRecord.getMinBufferSize(Rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0)
        val mic = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, Rate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4096),
        )
        val capture = Capture(mic, armed)
        try {
            check(mic.state == AudioRecord.STATE_INITIALIZED)
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        } catch (error: Exception) {
            mic.release()
            throw error
        }
        active = capture
        capture.reader = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withContext(Dispatchers.IO) {
                    val chunk = ByteArray(4096)
                    while (isActive) {
                        val read = mic.read(chunk, 0, chunk.size)
                        if (read <= 0) break
                        if (!capture.append(chunk, read)) break
                    }
                }
            } finally {
                capture.stop()
                capture.release()
            }
        }
        // 先进入 try 再切换到 IO，确保极早取消也能执行资源清理。
    }

    data class WakeWindow(val firstByte: Long, val recording: EncodedVoiceRecording)
    enum class EndState { Continue, Silence, Empty }

    suspend fun wakeWindow(): WakeWindow? {
        val capture = active ?: return null
        return withContext(Dispatchers.IO) {
            capture.wakeWindow()?.let { (start, bytes) -> WakeWindow(start, encode(bytes)) }
        }
    }

    fun beginAfterWake(window: WakeWindow, endMs: Long) {
        checkNotNull(active).promote(window.firstByte, endMs)
    }

    // 采集线程发布不可变快照，绘制线程无需等麦克风的读锁。
    fun voiceWaveform(): FloatArray = active?.waveform ?: QuietVoiceWaveform

    fun endState(): EndState = active?.endState(SystemClock.elapsedRealtime()) ?: EndState.Continue

    suspend fun preview(): EncodedVoiceRecording? {
        val capture = active ?: return null
        return withContext(Dispatchers.IO) {
            val bytes = capture.pcm.toByteArray()
            if (bytes.size < Rate) null else encode(bytes)
        }
    }

    suspend fun finish(): EncodedVoiceRecording {
        val capture = checkNotNull(active)
        active = null
        capture.stop()
        capture.reader.join()
        return withContext(Dispatchers.IO) { encode(capture.pcm.toByteArray()) }
    }

    fun cancel() {
        val capture = active ?: return
        active = null
        capture.stop()
    }

    private fun encode(pcm: ByteArray): EncodedVoiceRecording {
        val size = pcm.size and -2
        // 每个快照都有完整 WAV 头，MiniMax 可独立解码尚未结束的录音。
        val wav = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(Rate).putInt(Rate * 2)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
            .put(pcm, 0, size).array()
        return EncodedVoiceRecording(
            dataUrl = "data:audio/wav;base64," + Base64.encodeToString(wav, Base64.NO_WRAP),
            durationMs = size * 1000L / (Rate * 2),
            maxReached = false, // 30 秒截到采集边界，现有完整录音仍可转写。
            bytes = wav.size.toLong(),
        )
    }

    private companion object { const val Rate = 16_000 }
}


/** 使用单调时钟。未检测到语音时始终只能取消，不能走提交录音的分支。 */
internal fun standbyUtteranceEnd(now: Long, startedAt: Long, lastSpeechAt: Long): StandbyLiveRecorder.EndState =
    when {
        lastSpeechAt == 0L && now - startedAt >= 8_000L -> StandbyLiveRecorder.EndState.Empty
        lastSpeechAt != 0L && now - lastSpeechAt >= 1_100L -> StandbyLiveRecorder.EndState.Silence
        else -> StandbyLiveRecorder.EndState.Continue
    }
