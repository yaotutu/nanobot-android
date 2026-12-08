package com.nanobot.android.feature.chat.timeline

import com.nanobot.android.core.transport.NanobotTransport
import com.nanobot.android.core.transport.TransportState
import com.nanobot.android.core.transport.TransportStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 历史读取由 Repository 的作用域持有，单个等待者取消不影响同一请求的其他消费者。 */
internal class ThreadRefreshCoordinator(private val scope: CoroutineScope, private val stateLock: Any) {
    private data class Pending(val generation: Long, val connection: Long, val result: Deferred<CanonicalRefreshResult>)

    private val reads = Mutex()
    private var pending: Pending? = null
    private val inFlight = mutableSetOf<Deferred<CanonicalRefreshResult>>()

    fun request(generation: Long, connection: Long, forceRead: Boolean, fetch: suspend () -> CanonicalRefreshResult): Deferred<CanonicalRefreshResult> =
        synchronized(stateLock) {
            pending?.let { active ->
                // 终态广播后的补读须走新请求，不能复用广播前捕获的历史窗口。
                if (!forceRead && active.generation == generation && active.connection == connection &&
                    !active.result.isCompleted
                ) return active.result
            }
            scope.async(start = CoroutineStart.LAZY) { fetch() }.also { task ->
                pending = Pending(generation, connection, task)
                inFlight += task
                task.invokeOnCompletion {
                    synchronized(stateLock) {
                        inFlight.remove(task)
                        if (pending?.result === task) pending = null
                    }
                }
            }
        }

    /** 同一时刻只有一个 latest 请求读写 HTTP 验证器，分页独立执行。 */
    suspend fun <R> serialize(block: suspend () -> R): R = reads.withLock { block() }

    suspend fun recover(
        transport: NanobotTransport,
        canRead: () -> Boolean,
        refresh: suspend () -> CanonicalRefreshResult,
    ) {
        transport.state.map(TransportState::toCanonicalRefreshTrigger).distinctUntilChanged().collectLatest { trigger ->
            // 活动中的回合不能确认缺口已补齐。等待规范历史结束后，才确认原连接代次。
            while (canRead() && trigger.canRefresh && transport.state.value.toCanonicalRefreshTrigger() == trigger) {
                val result = refresh()
                if (result.applied && result.settled) {
                    transport.acknowledgeCanonicalRefresh(trigger.generation)
                    break
                }
                delay(2_000)
            }
        }
    }

    fun invalidate() = synchronized(stateLock) {
        pending = null
        val stale = inFlight.toList()
        inFlight.clear()
        stale.forEach { it.cancel() }
    }
}

private data class CanonicalRefreshTrigger(
    val needed: Boolean,
    val generation: Long,
    val status: TransportStatus,
    val networkAvailable: Boolean,
    val appForeground: Boolean,
) {
    /**
     * HTTP latest 是 WebSocket 事件缺口的独立恢复通道，不能再要求 WebSocket 已经 OPEN。
     * 只要应用在前台且网络可用就持续尝试规范快照，从而打破“WS 重连失败
     * → HTTP 永远不跑 → activeTurn 永远不清”的假死环。
     */
    val canRefresh: Boolean
        get() = needed && networkAvailable && appForeground
}

private fun TransportState.toCanonicalRefreshTrigger(): CanonicalRefreshTrigger =
    CanonicalRefreshTrigger(
        needed = needsCanonicalRefresh,
        generation = canonicalRefreshGeneration,
        status = status,
        networkAvailable = networkAvailable,
        appForeground = appForeground,
    )

internal data class CanonicalRefreshResult(
    val applied: Boolean,
    val settled: Boolean,
) {
    companion object {
        val Ignored = CanonicalRefreshResult(applied = false, settled = false)
        val Failed = CanonicalRefreshResult(applied = false, settled = false)
        val AppliedActive = CanonicalRefreshResult(applied = true, settled = false)
        val AppliedSettled = CanonicalRefreshResult(applied = true, settled = true)
    }
}
