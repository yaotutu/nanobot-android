package com.nanobot.android.core.network

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

/** 协程取消时取消底层 HTTP 请求并释放迟到响应。 */
suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }
        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response) { _, undelivered, _ -> undelivered.close() } else response.close()
        }
    })
}

/** 读响应体期间也监听协程取消；先终止 socket 读取，再由调用者回收临时文件。 */
internal suspend fun <T> Call.consumeResponse(block: (Response) -> T): T = coroutineScope {
    val requestJob = coroutineContext.job
    val abort = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (requestJob.isCancelled) this@consumeResponse.cancel()
        }
    }
    try {
        await().use(block)
    } finally {
        abort.cancel()
    }
}
