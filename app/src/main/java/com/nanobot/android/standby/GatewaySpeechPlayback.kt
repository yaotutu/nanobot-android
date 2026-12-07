package com.nanobot.android.standby

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.SystemClock
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException

/** 界面主协程持有播放器；换会话、退出或打断时只释放本轮资源。 */
internal class GatewaySpeechPlayback(private val cacheDir: File) {
    private var active: MediaPlayer? = null

    private class PlaybackSignal {
        @Volatile var frames: List<FloatArray> = emptyList()
        var sampledAt = Long.MIN_VALUE
        var sampledPosition = 0
    }

    private var signal: PlaybackSignal? = null

    fun voiceWaveform(): FloatArray {
        val current = active ?: return QuietVoiceWaveform
        val reading = signal ?: return QuietVoiceWaveform
        val frames = reading.frames
        if (frames.isEmpty()) return QuietVoiceWaveform
        val now = SystemClock.elapsedRealtime()
        // 只在跨越一个采样帧时读取播放器时钟，避免每次 Canvas 绘制都走系统音频服务。
        if (reading.sampledAt == Long.MIN_VALUE || now - reading.sampledAt >= PlaybackWaveformFrameMs) {
            reading.sampledAt = now
            reading.sampledPosition = runCatching { current.currentPosition }.getOrDefault(0)
        }
        return frames.getOrNull(reading.sampledPosition / PlaybackWaveformFrameMs) ?: QuietVoiceWaveform
    }

    suspend fun play(encoded: String, onStarted: () -> Unit) = coroutineScope {
        // Gateway 只返回音频数据，不让播放器跟随其它网络地址。临时文件在结束或取消时清理。
        require(encoded.length <= 10_666_668)
        val file = File.createTempFile("standby-speech-", ".mp3", cacheDir)
        var player: MediaPlayer? = null
        var analysis: Job? = null
        try {
            withContext(Dispatchers.IO) {
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                require(bytes.isNotEmpty())
                file.writeBytes(bytes)
            }
            stop()
            val current = MediaPlayer()
            val playbackSignal = PlaybackSignal()
            player = current
            active = current
            signal = playbackSignal
            analysis = launch(Dispatchers.IO) {
                // 分析与播放器准备并行；失败仅降级视觉，旧任务也只能写入自己的本轮快照。
                try {
                    playbackSignal.frames = readPlaybackWaveform(file)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    playbackSignal.frames = emptyList()
                }
            }
            val prepared = CompletableDeferred<Unit>()
            val finished = CompletableDeferred<Unit>()
            current.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            current.setOnPreparedListener { prepared.complete(Unit) }
            current.setOnCompletionListener { finished.complete(Unit) }
            current.setOnErrorListener { _, _, _ ->
                val failure = IOException("gateway_speech_playback_failed")
                prepared.completeExceptionally(failure)
                finished.completeExceptionally(failure)
                true
            }
            current.setDataSource(file.absolutePath)
            current.prepareAsync()
            withTimeout(10_000L) { prepared.await() }
            if (active !== current) return@coroutineScope
            current.start()
            onStarted()
            withTimeout(3 * 60_000L) { finished.await() }
        } finally {
            // 旧协程的清理不能释放已接管的新播放器。分析释放文件句柄后再删除音频。
            if (player != null && active === player) stop()
            withContext(NonCancellable) { analysis?.cancelAndJoin() }
            file.delete()
        }
    }

    fun stop() {
        val previous = active
        active = null
        signal = null
        previous?.release()
    }

    fun close() = stop()
}
