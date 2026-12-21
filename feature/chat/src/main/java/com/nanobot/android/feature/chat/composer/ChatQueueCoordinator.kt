package com.nanobot.android.feature.chat.composer

import com.nanobot.android.feature.chat.ChatRepository
import com.nanobot.android.feature.chat.ChatSendOptions
import com.nanobot.android.feature.chat.ChatSendOutcome
import com.nanobot.android.feature.chat.ChatSessionGuard
import com.nanobot.android.feature.chat.ChatUiState
import com.nanobot.android.feature.chat.QueueInspection
import com.nanobot.android.feature.chat.matchesSession
import com.nanobot.android.core.model.GatewayProfileProvider
import com.nanobot.android.core.persistence.ComposerDraftRecord
import com.nanobot.android.core.persistence.ComposerQueue
import com.nanobot.android.core.persistence.ComposerQueueDelivery
import com.nanobot.android.core.persistence.ComposerQueueScope
import com.nanobot.android.core.persistence.ComposerQueueStore
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 管理当前会话的队列落盘、确认与自动投递；页面仅提供可见性和用户动作。 */
internal class ChatQueueCoordinator(
    private val scope: CoroutineScope,
    private val repository: ChatRepository,
    private val composerCoordinator: ComposerStateCoordinator,
    private val profileProvider: GatewayProfileProvider,
    private val queueStore: ComposerQueueStore?,
) {
    private val state = repository.state
    private val mutableQueue = MutableStateFlow(ChatQueueState())
    internal val queue = mutableQueue.asStateFlow()
    private val queueJobs = mutableMapOf<ComposerQueueScope, Job>()

    private val profile = MutableStateFlow<String?>(null)
    private val visible = MutableStateFlow(false)
    private var stoppedQueueSession: String? = null

    init {
        scope.launch {
            // 首条消息由 Repository 建立会话，可先于 Sidebar 更新，不依赖界面是否已重组。
            combine(profile, state.map { it.sessionKey }.distinctUntilChanged()) { profileId, sessionKey ->
                if (profileId == null || sessionKey == null) null else ComposerQueueScope(profileId, sessionKey)
            }.collect { loadQueue(it) }
        }
        scope.launch {
            queueDispatchTriggers(state, composerCoordinator.state, queue, visible, repository.queueConnectionGeneration)
                .collectLatest { trigger ->
                    if (trigger == null) return@collectLatest
                    // 等待已有磁盘操作释放 busy；离开页面、断线或切换队首时取消等待。
                    val ready = queue.first { it.scope != trigger.scope || !it.busy }
                    if (ready.scope == trigger.scope) dispatchQueueHead(trigger.id, automatic = true)
                }
        }
    }

    fun setChatVisible(value: Boolean) {
        visible.value = value
    }

    fun bindProfile(profileId: String) {
        if (profile.value == profileId) return
        clearScope()
        profile.value = profileId
    }

    /** 离开认证范围时清空可见快照、禁止新任务，并取消旧身份的在途操作。 */
    fun clearScope() {
        profile.value = null
        mutableQueue.value = ChatQueueState()
        stoppedQueueSession = null
        queueJobs.values.toList().forEach { it.cancel() }
    }

    /** 清理前等候已取消的认领和持久化工作结束，防止晚到写入复活旧队列。 */
    suspend fun awaitPendingWrites() {
        queueJobs.values.toList().forEach { it.join() }
    }

    fun resumeAfterManualSend() {
        stoppedQueueSession = null
    }

    /** 只恢复当前会话；迟到结果不能使另一个会话显示旧队列。 */
    private fun loadQueue(target: ComposerQueueScope?) {
        // 身份切换时 combine 可能仍携带上一份快照；只接受当前身份的队列键。
        if (target != null && target.profileId != profile.value) return
        if (mutableQueue.value.scope == target) return
        mutableQueue.value = ChatQueueState(scope = target)
        if (target != null) {
            // 返回原会话时先等待该会话活跃的发送或落盘结束，避免把活跃发送当成崩溃遗留。
            val previous = queueJobs[target]
            changeQueue {
                previous?.join()
                it.recover(target)
            }
        }
    }

    private fun changeQueue(
        failed: () -> Boolean = { false },
        operation: suspend (ComposerQueueStore) -> ComposerQueue,
    ) {
        val store = queueStore ?: return
        val before = mutableQueue.value
        val key = before.scope ?: return
        if (before.busy || profileProvider.currentProfileId() != key.profileId) return
        val pending = before.copy(busy = true, failed = false)
        mutableQueue.value = pending
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = operation(store)
                if (mutableQueue.value === pending && profileProvider.currentProfileId() == key.profileId) {
                    mutableQueue.value = before.copy(queue = result, failed = failed())
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // 失败可能发生在数据库提交之后，按磁盘恢复队首，不能把已认领的条目恢复为自动发送。
                val recovered = try {
                    store.recover(key)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    val paused = before.queue.recover()
                    paused.copy(items = paused.items.map { it.copy(autoSend = false) })
                }
                if (mutableQueue.value === pending) mutableQueue.value = before.copy(queue = recovered, failed = true)
            } finally {
                // 快速切回时，等待中的恢复任务已经接管该会话的登记。
                if (queueJobs[key] === coroutineContext[Job]) queueJobs.remove(key)
            }
        }
        queueJobs[key] = job
        job.start()
    }

    internal fun enqueueDraft() {
        val chat = state.value
        val key = chat.sessionKey ?: return
        val chatId = chat.chatId ?: return
        val draft = composerCoordinator.value
        if (queueStore == null || mutableQueue.value.busy || mutableQueue.value.sessionKey != key || draft.sending || draft.deliveryUnconfirmed || draft.hydrating || draft.encodingCount > 0 ||
            (draft.text.isBlank() && draft.attachments.isEmpty() && draft.quotedContext.isNullOrBlank())
        ) return
        val epoch = composerCoordinator.epoch
        val owner = mutableQueue.value.scope ?: return
        if (profileProvider.currentProfileId() != owner.profileId) return
        val scope = existingComposerScope(owner.profileId, key, chatId)
        val payload = draft.toDraftPayload(scope)
        composerCoordinator.value = draft.copy(sending = true)
        changeQueue { store ->
            try {
                // 先锁定草稿快照，再在同一 Room 事务中转移所有权；断电也不会留下两份可发正文。
                composerCoordinator.handOffDraft(epoch, draft) { target ->
                    // 首轮由 Repository 建立会话，Sidebar 尚未发现它时 Composer 可能仍绑定新主题键。
                    // 只接受同一身份的新主题或当前会话草稿；队列载荷仍写入已建立的会话键。
                    check(state.value.matchesSession(key, chatId) && profile.value == owner.profileId)
                    check(target == scope || target == newTopicComposerScope(owner.profileId))
                    store.enqueue(owner, UUID.randomUUID().toString(), payload,
                        ComposerDraftRecord(target.key, draft.revision, draft.toDraftPayload(target)),
                        autoSend = chat.activeTurnId != null,
                    )
                }
            } finally {
                if (composerCoordinator.epoch == epoch && composerCoordinator.value.sending) {
                    composerCoordinator.value = composerCoordinator.value.copy(sending = false)
                }
            }
        }
    }

    internal fun editQueued(id: String, text: String) {
        val key = mutableQueue.value.scope ?: return
        changeQueue { it.edit(key, id, text) }
    }

    internal fun removeQueued(id: String) {
        val key = mutableQueue.value.scope ?: return
        changeQueue { it.remove(key, id) }
    }

    internal fun moveQueuedUp(id: String) {
        val key = mutableQueue.value.scope ?: return
        changeQueue { it.moveUp(key, id) }
    }

    internal fun sendQueuedHead(id: String, guide: Boolean = false) = dispatchQueueHead(id, guide = guide)

    private fun dispatchQueueHead(id: String, automatic: Boolean = false, guide: Boolean = false) {
        val chat = state.value
        val key = chat.sessionKey ?: return
        val chatId = chat.chatId ?: return
        val guard = ChatSessionGuard(key, chatId)
        val queueState = mutableQueue.value
        val owner = queueState.scope ?: return
        if (owner.profileId != profileProvider.currentProfileId() || (automatic && !visible.value)) return
        val head = queueState.queue.items.firstOrNull()?.takeIf { it.id == id } ?: return
        if (queueState.sessionKey != key || chat.loading || chat.sendingTurnIds.isNotEmpty() ||
            (head.delivery == ComposerQueueDelivery.WAITING && chat.blocksQueuedSend) ||
            composerCoordinator.value.sending || (automatic && head.delivery == ComposerQueueDelivery.WAITING &&
                (!head.autoSend || stoppedQueueSession == key || chat.activeTurnId != null))
        ) return
        var sendFailed = false
        changeQueue(failed = { sendFailed }) { store ->
            val inspected = repository.inspectQueue(guard, id)
            if (mutableQueue.value.scope != owner || state.value.sessionKey != key ||
                profileProvider.currentProfileId() != owner.profileId) return@changeQueue queueState.queue
            if (head.delivery == ComposerQueueDelivery.UNKNOWN) {
                return@changeQueue if (inspected == QueueInspection.Accepted) store.acknowledge(owner, id) else queueState.queue
            }
            if (inspected != (if (guide) QueueInspection.Active else QueueInspection.Idle) ||
                (automatic && (stoppedQueueSession == key || !visible.value))
            ) return@changeQueue queueState.queue
            val item = store.claimHead(owner, id)?.items?.firstOrNull() ?: return@changeQueue queueState.queue
            val latest = state.value
            if (latest.sessionKey != key || latest.chatId != chatId || profileProvider.currentProfileId() != owner.profileId ||
                latest.blocksQueuedSend ||
                (guide && (chat.activeTurnId == null || latest.activeTurnId != chat.activeTurnId)) ||
                (!guide && latest.activeTurnId != null) || latest.stoppingTurnId != null ||
                (automatic && (stoppedQueueSession == key || !visible.value))
            ) return@changeQueue store.releaseUnsent(owner, id)
            val payload = item.payload
            val outcome = try {
                repository.send(
                    text = payload.text,
                    media = payload.attachments.map { it.outbound },
                    quotedContext = payload.quotedContext,
                    options = ChatSendOptions(
                        continueActiveTurn = guide, retainFailureInTimeline = false,
                        sessionGuard = guard, persistedTurnId = id,
                        expectedActiveTurnId = chat.activeTurnId.takeIf { guide },
                        expectedQueueConnection = chat.recoveryConnectionGeneration.takeIf { automatic },
                    ),
                )
            } catch (error: CancellationException) {
                // 取消时不推断帧是否写出，恢复时仍从 Gateway 历史核对原队首。
                throw error
            } catch (_: Exception) {
                // 未被发送契约分类的异常保守保留原队首；只有明确的 NotAccepted 才归还。
                sendFailed = true
                return@changeQueue store.markUnknown(owner, id)
            }

            // 持久化操作与发送异常分开，acknowledge 落盘失败也不能把已送达帧当成未发出。
            when (outcome) {
                ChatSendOutcome.Accepted -> store.acknowledge(owner, id)
                is ChatSendOutcome.DeliveryUnconfirmed -> store.markUnknown(owner, id)
                is ChatSendOutcome.NotAccepted -> {
                    if (outcome.reason == "queue_recovery_pending") {
                        // 校验发生在发送之前，没有写出帧，归还原队首并等待恢复结束。
                        store.releaseUnsent(owner, id)
                    } else {
                        sendFailed = true
                        store.releaseUnsent(owner, id, requireManualRetry = true)
                    }
                }
                is ChatSendOutcome.FailedRetained -> {
                    sendFailed = true
                    store.releaseUnsent(owner, id, requireManualRetry = true)
                }
            }

        }
    }

    fun stop() {
        // Stop 只停止当前服务端 turn，绝不修改用户正在编辑的下一份 Draft。
        // 在点击时捕获 Socket 和会话回合。等待磁盘期间不得重新采样为新连接。
        val request = repository.captureStopRequest()
        val key = state.value.sessionKey
        stoppedQueueSession = key
        val owner = mutableQueue.value.scope?.takeIf {
            it.sessionKey == key && it.profileId == profileProvider.currentProfileId()
        }
        val store = queueStore
        if (owner == null || store == null) {
            request?.let(repository::stop)
            return
        }
        scope.launch {
            try {
                // 先落盘暂停意图，再发 Stop。即使回执前进程被杀，恢复后也不会自动出队。
                val paused = store.pauseAutomatic(owner)
                val ui = mutableQueue.value
                if (ui.scope == owner && !ui.busy) mutableQueue.value = ui.copy(queue = paused)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                val ui = mutableQueue.value
                // 保留进行中操作的状态实例，避免其完成时无法释放 busy。
                if (ui.scope == owner && !ui.busy) mutableQueue.value = ui.copy(failed = true)
            }
            // 磁盘失败时仍可尝试停止；Repository 负责核对点击时的全部身份。
            if (profileProvider.currentProfileId() == owner.profileId) request?.let(repository::stop)

        }
    }

}

/** 队列 UI 快照与所属会话绑定，避免切换页面时误操作上一条会话。 */
internal data class ChatQueueState(
    val scope: ComposerQueueScope? = null,
    val queue: ComposerQueue = ComposerQueue(),
    val busy: Boolean = false,
    val failed: Boolean = false,
) {
    val sessionKey: String? get() = scope?.sessionKey
}

internal data class QueueDispatchTrigger(
    val scope: ComposerQueueScope,
    val id: String,
    val delivery: ComposerQueueDelivery,
    val connectionGeneration: Long,
    val activeTurnId: String? = null,
)

/** 只发送有意义的条件变化，避免 busy 切换让不可用的 Gateway 进入无休止重试。 */
internal fun queueDispatchTriggers(
    chat: Flow<ChatUiState>,
    composer: Flow<ComposerUiState>,
    queue: Flow<ChatQueueState>,
    visible: Flow<Boolean>,
    connection: Flow<Long?>,
): Flow<QueueDispatchTrigger?> =
    combine(chat, composer, queue, visible, connection) { chatState, draft, queueState, chatVisible, generation ->
        val owner = queueState.scope
        val head = queueState.queue.items.firstOrNull()
        if (!chatVisible || generation == null || owner == null || owner.sessionKey != chatState.sessionKey ||
            chatState.loading || chatState.sendingTurnIds.isNotEmpty() || draft.sending || head == null
        ) {
            null
        } else when (head.delivery) {
            ComposerQueueDelivery.IN_FLIGHT -> null
            // 运行中查询不到确认时，回合结束后还应按新历史再核对一次。
            ComposerQueueDelivery.UNKNOWN ->
                QueueDispatchTrigger(owner, head.id, head.delivery, generation, chatState.activeTurnId)
            ComposerQueueDelivery.WAITING -> {
                // 重连后先等当前会话的 attach 状态；结果未知的队首仍走上面的只读核对。
                if (!head.autoSend || chatState.activeTurnId != null || chatState.blocksQueuedSend ||
                    chatState.recoveryConnectionGeneration != generation
                ) null
                else QueueDispatchTrigger(owner, head.id, head.delivery, generation)
            }
        }
    }.distinctUntilChanged()
