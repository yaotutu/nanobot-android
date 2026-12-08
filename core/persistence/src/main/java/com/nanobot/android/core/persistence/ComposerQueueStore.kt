package com.nanobot.android.core.persistence

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 本地队列不是 Gateway 收件箱；未确认的投递必须阻塞后续自动发送。 */
@Serializable
enum class ComposerQueueDelivery { WAITING, IN_FLIGHT, UNKNOWN }

@Serializable
data class ComposerQueueItem(
    val id: String,
    val payload: ComposerDraftPayload,
    val delivery: ComposerQueueDelivery = ComposerQueueDelivery.WAITING,
    val autoSend: Boolean = false,
)

@Serializable
data class ComposerQueue(val items: List<ComposerQueueItem> = emptyList()) {
    /** 只允许认领队首，且必须在写盘返回之后才能调用传输层。 */
    fun claimHead(id: String): ComposerQueue =
        if (items.firstOrNull()?.let { it.id == id && it.delivery == ComposerQueueDelivery.WAITING } == true) {
            copy(items = listOf(items.first().copy(delivery = ComposerQueueDelivery.IN_FLIGHT)) + items.drop(1))
        } else {
            this
        }

    /** 已确认未送达的认领可归还；其余条目和已有的人工暂停标记原样保留。 */
    internal fun releaseUnsent(id: String, requireManualRetry: Boolean): ComposerQueue =
        copy(items = items.map {
            if (it.id == id && it.delivery == ComposerQueueDelivery.IN_FLIGHT) {
                it.copy(delivery = ComposerQueueDelivery.WAITING, autoSend = it.autoSend && !requireManualRetry)
            } else it
        })

    /** 进程可能在写入 socket 前后任一位置终止，磁盘上的发送中状态不能解释为发送失败。 */
    fun recover(): ComposerQueue = copy(items = items.map { item ->
        if (item.delivery == ComposerQueueDelivery.IN_FLIGHT) item.copy(delivery = ComposerQueueDelivery.UNKNOWN)
        else item
    })

    /** 只允许明确的接收确认移除已认领的队首，防止迟到回执影响下一条。 */
    fun acknowledge(id: String): ComposerQueue =
        if (items.firstOrNull()?.let { it.id == id && it.delivery != ComposerQueueDelivery.WAITING } == true) {
            copy(items = items.drop(1))
        } else {
            this
        }
}

/** 由调用方在操作开始时固定身份与会话，异步写回使用同一个键。 */
data class ComposerQueueScope(val profileId: String, val sessionKey: String)

/**
 * 队列按身份和会话分区，与草稿共用数据库，便于原子移交和按身份清理。
 * 队列使用单独的键空间及序列化格式，不走草稿读取时的损坏自动删除路径。
 */
@Singleton
class ComposerQueueStore @Inject constructor(
    private val dao: ComposerDraftDao,
    private val json: Json,
) {
    private val mutex = Mutex()

    /** 冷启动恢复必须在发送调度开始前调用，返回前已将不确定状态写盘。 */
    suspend fun recover(scope: ComposerQueueScope): ComposerQueue = mutate(scope, transform = ComposerQueue::recover)

    /** 只接受新的待发送记录，不允许调用方把未确认记录重新写成待发送。 */
    suspend fun enqueue(
        scope: ComposerQueueScope, id: String, payload: ComposerDraftPayload, draft: ComposerDraftRecord? = null,
        autoSend: Boolean = false,
    ): ComposerQueue =
        mutate(scope, draft) { queue ->
            require(id.isNotBlank() && payload.sessionKey == scope.sessionKey)
            require(queue.items.none { it.id == id })
            queue.copy(items = queue.items + ComposerQueueItem(id, payload, autoSend = autoSend))
        }

    /** 返回持久化后的状态；调用方只能对成功从待发送转为发送中的记录发送。 */
    suspend fun claimHead(scope: ComposerQueueScope, id: String): ComposerQueue? {
        var claimed = false
        val result = mutate(scope) { queue ->
            queue.claimHead(id).also { claimed = it != queue }
        }
        return result.takeIf { claimed }
    }

    /** 仅供明确收到回执或从 Gateway 历史核对成功时调用。 */
    suspend fun acknowledge(scope: ComposerQueueScope, id: String): ComposerQueue =
        mutate(scope) { it.acknowledge(id) }

    /** Stop 的暂停意图应随队列落盘，杀进程后不会把被停止的一轮误认作正常完成。 */
    suspend fun pauseAutomatic(scope: ComposerQueueScope): ComposerQueue = mutate(scope) { queue ->
        queue.copy(items = queue.items.map { it.copy(autoSend = false) })
    }

    /** 明确未发出或 Gateway 明确拒绝时归还队首；失败重试须由用户触发，避免自动循环。 */
    suspend fun releaseUnsent(
        scope: ComposerQueueScope,
        id: String,
        requireManualRetry: Boolean = false,
    ): ComposerQueue = mutate(scope) { it.releaseUnsent(id, requireManualRetry) }

    /** 不明确的失败与进程中断一样：保留队首，不向后推进。 */
    suspend fun markUnknown(scope: ComposerQueueScope, id: String): ComposerQueue = mutate(scope) { queue ->
        queue.copy(items = queue.items.map {
            if (it.id == id && it.delivery == ComposerQueueDelivery.IN_FLIGHT) it.copy(delivery = ComposerQueueDelivery.UNKNOWN)
            else it
        })
    }

    /** 未确认记录不可编辑或重排，否则可能绕过防重发阻塞；用户可以显式丢弃本地记录。 */
    suspend fun edit(scope: ComposerQueueScope, id: String, text: String): ComposerQueue = mutate(scope) { queue ->
        queue.copy(items = queue.items.map {
            if (it.id == id && it.delivery == ComposerQueueDelivery.WAITING &&
                (text.isNotBlank() || it.payload.attachments.isNotEmpty() || !it.payload.quotedContext.isNullOrBlank())
            ) it.copy(payload = it.payload.copy(text = text, cursorPosition = text.length)) else it
        })
    }

    suspend fun remove(scope: ComposerQueueScope, id: String): ComposerQueue = mutate(scope) { queue ->
        queue.copy(items = queue.items.filterNot { it.id == id && it.delivery != ComposerQueueDelivery.IN_FLIGHT })
    }

    /** 只能交换相邻的待发送条目，结果未知的队首不得被越过。 */
    suspend fun moveUp(scope: ComposerQueueScope, id: String): ComposerQueue = mutate(scope) { queue ->
        val index = queue.items.indexOfFirst { it.id == id }
        if (index <= 0 || queue.items[index].delivery != ComposerQueueDelivery.WAITING ||
            queue.items[index - 1].delivery != ComposerQueueDelivery.WAITING
        ) queue else queue.copy(items = queue.items.toMutableList().apply {
            val item = removeAt(index)
            add(index - 1, item)
        })
    }

    /** 在同一锁内读取与更新，避免队列写入、确认和认领互相覆盖。 */
    private suspend fun mutate(
        scope: ComposerQueueScope, draft: ComposerDraftRecord? = null, transform: (ComposerQueue) -> ComposerQueue,
    ): ComposerQueue =
        mutex.withLock {
            require(scope.sessionKey.isNotBlank())
            val key = composerProfileKey(scope.profileId, "queue:${scope.sessionKey}")
            val record = dao.load(key)
            val current = record?.let { json.decodeFromString(ComposerQueue.serializer(), it.payloadJson) }
                ?: ComposerQueue()
            val next = transform(current)
            if (next != current) {
                val entity = ComposerDraftEntity(key, (record?.revision ?: 0L) + 1, json.encodeToString(ComposerQueue.serializer(), next))
                if (draft == null) dao.save(entity) else {
                    // 移交只能删除同一身份的草稿；禁止用其他身份的记录作为事务输入。
                    require(draft.scopeKey.startsWith(composerProfileKey(scope.profileId, "")))
                    dao.handOffDraft(entity, draft.scopeKey, draft.revision)
                }
            }
            next
        }
}
