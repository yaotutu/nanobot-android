package com.nanobot.android.standby

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import java.io.File
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val PlaybackWaveformFrameMs = 40

/**
 * 播报跟踪本轮 MP3 解码后的 PCM。工作在 IO 线程，只返回每段短帧的包络，不保留额外的 PCM 文件。
 * 解码无法取得进展时返回已有帧，播放器不依赖分析结果即可继续。
 */
internal suspend fun readPlaybackWaveform(file: File): List<FloatArray> {
    val context = currentCoroutineContext()
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    try {
        extractor.setDataSource(file.absolutePath)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return emptyList()
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return emptyList()
        val codec = MediaCodec.createDecoderByType(mime)
        decoder = codec
        codec.configure(format, null, null, 0)
        codec.start()

        val frames = mutableListOf<FloatArray>()
        val info = MediaCodec.BufferInfo()
        var samples = ShortArray(0)
        var collected = 0
        var channels = 0
        var inputEnded = false
        var lastProgress = SystemClock.elapsedRealtime()
        // 原播放器允许最长三分钟；达到分析上限后仍允许播放其余音频。
        while (frames.size < 180_000 / PlaybackWaveformFrameMs &&
            SystemClock.elapsedRealtime() - lastProgress < 3_000
        ) {
            context.ensureActive()
            if (!inputEnded) {
                val input = codec.dequeueInputBuffer(5_000)
                if (input >= 0) {
                    val buffer = checkNotNull(codec.getInputBuffer(input))
                    buffer.clear()
                    val length = extractor.readSampleData(buffer, 0)
                    inputEnded = length < 0
                    if (inputEnded) codec.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    else {
                        codec.queueInputBuffer(input, 0, length, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                    lastProgress = SystemClock.elapsedRealtime()
                }
            }

            val output = codec.dequeueOutputBuffer(info, 5_000)
            if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                // 默认输出是 PCM16；显式拒绝其它编码，避免把浮点样本误当作短整型。
                val outputFormat = codec.outputFormat
                if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT
                ) return frames
                channels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                val rate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                samples = ShortArray((rate * PlaybackWaveformFrameMs / 1_000).coerceAtLeast(12))
                collected = 0
            } else if (output >= 0) {
                val buffer = codec.getOutputBuffer(output)
                if (buffer != null && samples.isNotEmpty() && info.size > 0) {
                    buffer.limit(info.offset + info.size).position(info.offset)
                    val pcm = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                    // 合成语音通常为单声道。对多声道取每组峰值，声道相位相反时也不会相互抵消。
                    while (pcm.remaining() >= channels) {
                        var peak = 0
                        repeat(channels) { peak = maxOf(peak, kotlin.math.abs(pcm.get().toInt())) }
                        samples[collected++] = peak.coerceAtMost(32767).toShort()
                        if (collected == samples.size) {
                            frames += voiceWaveform(collected, .010f, .16f) { samples[it] / 32768f }
                            collected = 0
                        }
                    }
                }
                codec.releaseOutputBuffer(output, false)
                lastProgress = SystemClock.elapsedRealtime()
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        if (collected > 0) frames += voiceWaveform(collected, .010f, .16f) { samples[it] / 32768f }
        return frames
    } finally {
        // 退出页面和打断播报都会取消分析，系统编解码资源在所有路径上归还。
        try {
            decoder?.release()
        } finally {
            extractor.release()
        }
    }
}
