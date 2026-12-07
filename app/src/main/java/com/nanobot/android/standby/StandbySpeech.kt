package com.nanobot.android.standby

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

/** 从待机页主协程播放回复。系统回调只完成当前片段的信号，不直接修改页面状态。 */
internal class StandbySpeech(context: Context) {
    private val ready = CompletableDeferred<Boolean>()
    private val engine = TextToSpeech(context.applicationContext) { status ->
        ready.complete(status == TextToSpeech.SUCCESS)
    }
    private var generation = 0
    private var closed = false

    suspend fun speak(text: String, onStarted: () -> Unit) {
        check(!closed)
        val request = ++generation
        try {
            check(withTimeout(5_000L) { ready.await() })
            val chunks = standbySpeechChunks(text, TextToSpeech.getMaxSpeechInputLength())
            withTimeout(3 * 60_000L) {
                for ((index, chunk) in chunks.withIndex()) {
                    // 打断后已入队的旧回调仍可能到达。播放下一段前先核对回复所有权。
                    check(!closed && generation == request)
                    val id = "standby-$request-$index"
                    val started = CompletableDeferred<Unit>()
                    val finished = CompletableDeferred<Unit>()
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            if (utteranceId == id) started.complete(Unit)
                        }

                        override fun onDone(utteranceId: String?) {
                            if (utteranceId == id) finished.complete(Unit)
                        }

                        @Deprecated("Android keeps this callback for legacy synthesis engines.")
                        override fun onError(utteranceId: String?) = fail(utteranceId)

                        override fun onError(utteranceId: String?, errorCode: Int) = fail(utteranceId)

                        override fun onStop(utteranceId: String?, interrupted: Boolean) = fail(utteranceId)

                        private fun fail(utteranceId: String?) {
                            if (utteranceId != id) return
                            val error = IllegalStateException("standby_synthesis_interrupted")
                            started.completeExceptionally(error)
                            finished.completeExceptionally(error)
                        }
                    })
                    check(engine.speak(chunk, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS)
                    withTimeout(10_000L) { started.await() }
                    if (index == 0) onStarted()
                    finished.await()
                }
            }
        } finally {
            // 旧协程的 finally 可能晚于新一轮。只有仍拥有引擎的回复可以停止它。
            if (!closed && generation == request) stop()
        }
    }

    fun stop() {
        generation++
        if (!closed) engine.stop()
    }

    fun close() {
        if (closed) return
        stop()
        closed = true
        engine.shutdown()
    }
}

/** 在系统单次限制内优先从句尾拆分，并保留所有正文及 Unicode 代理对。 */
internal fun standbySpeechChunks(text: String, limit: Int): Sequence<String> = sequence {
    require(limit >= 2)
    var start = 0
    while (start < text.length) {
        var end = start + minOf(limit, text.length - start)
        if (end < text.length) {
            if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
            // 保留至少半段长度，避免开头一个标点造成过多极短播报请求。
            for (candidate in end - 1 downTo (start + limit / 2)) {
                if (text[candidate] in "。！？.!?\n") {
                    end = candidate + 1
                    break
                }
            }
        }
        val chunk = text.substring(start, end)
        if (chunk.isNotBlank()) yield(chunk)
        start = end
    }
}
