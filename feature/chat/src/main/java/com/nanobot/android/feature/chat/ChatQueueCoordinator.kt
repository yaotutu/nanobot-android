package com.nanobot.android.feature.chat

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

    private fun changeQueue(operation: suspend (ComposerQueueStore) -> ComposerQueue) {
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
                    mutableQueue.value = before.copy(queue = result, failed = false)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (mutableQueue.value === pending) mutableQueue.value = before.copy(failed = true)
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
        if (queueStore == null || mutableQueue.value.busy || mutableQueue.value.sessionKey != key || draft.sending || draft.hydrating || draft.encodingCount > 0 ||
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
            composerCoordinator.value.sending || (automatic && head.delivery == ComposerQueueDelivery.WAITING &&
                (!head.autoSend || stoppedQueueSession == key || chat.activeTurnId != null))
        ) return
        changeQueue { store ->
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
                (guide && (chat.activeTurnId == null || latest.activeTurnId != chat.activeTurnId)) ||
                (!guide && latest.activeTurnId != null) || latest.stoppingTurnId != null ||
                (automatic && (stoppedQueueSession == key || !visible.value))
            ) return@changeQueue store.releaseUnsent(owner, id)
            val payload = item.payload
            try {
                when (repository.send(
                    text = payload.text,
                    media = payload.attachments.map { it.outbound },
                    quotedContext = payload.quotedContext,
                    options = ChatSendOptions(
                        continueActiveTurn = guide, retainFailureInTimeline = false,
                        sessionGuard = guard, persistedTurnId = id,
                    ),
                )) {
                    ChatSendOutcome.Accepted -> store.acknowledge(owner, id)
                    is ChatSendOutcome.FailedRetained -> store.markUnknown(owner, id)
                }
            } catch (error: CancellationException) {
                // 磁盘仍为发送中，冷启动将其变为待核对而不会重复发出。
                throw error
            } catch (_: Exception) {
                store.markUnknown(owner, id)
            }
        }
    }

    fun stop() {
        // Stop 只停止当前服务端 turn，绝不修改用户正在编辑的下一份 Draft。
        val key = state.value.sessionKey
        stoppedQueueSession = key
        val owner = mutableQueue.value.scope?.takeIf {
            it.sessionKey == key && it.profileId == profileProvider.currentProfileId()
        }
        val store = queueStore
        if (owner == null || store == null) {
            repository.stop()
            return
        }
        val chatId = state.value.chatId
        val turnId = state.value.activeTurnId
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
            // 本地队列读取失败时仍应停止原回合，切换会话或回合后则放弃迟到的停止动作。
            if (profileProvider.currentProfileId() == owner.profileId && state.value.sessionKey == key &&
                state.value.chatId == chatId && state.value.activeTurnId == turnId) {
                repository.stop()
            }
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
                if (!head.autoSend || chatState.activeTurnId != null) null
                else QueueDispatchTrigger(owner, head.id, head.delivery, generation)
            }
        }
    }.distinctUntilChanged()
