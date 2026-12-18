package com.nanobot.android.feature.chat.composer

import com.nanobot.android.feature.chat.media.ComposerAttachment
import android.net.Uri
import com.nanobot.android.core.persistence.ComposerDraftAttachment
import com.nanobot.android.core.persistence.ComposerDraftPayload
import com.nanobot.android.core.persistence.ComposerDraftStore
import com.nanobot.android.core.persistence.DirectDraftDelivery
import com.nanobot.android.core.persistence.composerProfileKey
import com.nanobot.android.core.persistence.ComposerRecentsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Composer 草稿所属的会话作用域；scope key 是 Room 中单草稿记录的稳定主键。 */
internal data class ComposerDraftScope(
    val key: String,
    val sessionKey: String?,
    val chatId: String?,
)

/**
 * Composer 的单一状态持有者。
 *
 * 本类维护输入状态，把每个会话的一条 Draft 和直发回合标识写入 Room。
 * 发送前同步保存 Draft；只有明确收到回执或规范历史确认后才按 revision 条件清空，
 * 因此明确失败、断网和锁屏进程死亡都只会留下可恢复正文，不会触发自动重发。
 */
internal class ComposerStateCoordinator(
    private val scope: CoroutineScope,
    private val recentsStore: ComposerRecentsStore,
    private val draftStore: ComposerDraftStore,
) {
    private val mutableState = MutableStateFlow(ComposerUiState())
    private val recents = mutableListOf<String>()
    private val recentsSaveMutex = Mutex()
    private val draftPersistenceMutex = Mutex()
    private var recentsRevision = 0L
    private var draftSaveJob: Job? = null
    var profileGeneration = 0L
        private set
    private var currentScope: ComposerDraftScope? = null
    private var applyingInternalState = false
    // 切会话可能捕获正被转移的旧快照；仅在同一把锁内记录和消费已提交 revision。
    private val pendingDirectRevisions = mutableMapOf<ComposerDraftScope, Long>()
    private var handedOffDraft: Pair<ComposerDraftScope, Long>? = null

    val state: StateFlow<ComposerUiState> = mutableState.asStateFlow()

    var value: ComposerUiState
        get() = mutableState.value
        set(next) {
            val previous = mutableState.value
            val payloadChanged =
                !applyingInternalState && previous.hasDifferentDraftPayload(next)
            val outboundChanged = previous.text != next.text || previous.attachments != next.attachments ||
                previous.quotedContext != next.quotedContext
            val normalized = when {
                // 光标移动不能改动待对账 revision；只有正文、引用或附件实际变化才创建新草稿。
                previous.deliveryUnconfirmed && !outboundChanged -> next
                payloadChanged -> next.copy(
                    revision = previous.revision + 1L,
                    deliveryUnconfirmed = false,
                )
                else -> next
            }
            mutableState.value = normalized
            if (normalized.revision != previous.revision) scheduleDraftPersistence(normalized)
        }

    var epoch: Long = 0L
        private set

    init {
        val hydrationRevision = recentsRevision
        scope.launch {
            val persisted = recentsStore.load()
            // 用户在磁盘读取完成前已经选择过命令时，内存中的新顺序优先，禁止旧快照回灌。
            if (recentsRevision == hydrationRevision) {
                recents.clear()
                recents.addAll(persisted)
                value = value.copy(recentCommands = recents.toList())
            }
        }
    }

    fun update(transform: (ComposerUiState) -> ComposerUiState) {
        value = transform(value)
    }

    /** 身份切换时淘汰旧 hydration 和待保存任务；新身份恢复前不回写已撤销的草稿。 */
    fun clearScope() {
        profileGeneration += 1L
        draftSaveJob?.cancel()
        epoch += 1L
        currentScope = null
        handedOffDraft = null
        pendingDirectRevisions.clear()
        setInternal(ComposerUiState(recentCommands = recents.toList()))
    }

    /** 等待已进入数据库的旧身份草稿写入完成，注销随后清除持久化数据。 */
    suspend fun awaitPendingWrites() = draftPersistenceMutex.withLock { Unit }

    /**
     * 切换会话时先尽力保存旧会话快照，再按调用语义恢复或清空目标会话的唯一 Draft。
     *
     * [restoreTargetDraft] 为 false 只用于用户明确点击“新建对话”的重新开始动作：目标 scope 的
     * 内存状态和 Room 记录都必须清空。普通会话切换及进程恢复仍传 true，避免误删尚未发送的草稿。
     * hydration 期间如果用户已经开始输入，revision 会从 0 增长；此时磁盘旧草稿不得覆盖新输入。
     * 旧会话保存使用切换前捕获的 scope，不会因为 currentScope 已更新而写入新会话。
     */
    fun switchScope(
        target: ComposerDraftScope,
        restoreTargetDraft: Boolean = true,
    ) {
        val expectedProfile = profileGeneration
        val previousScope = currentScope
        val previousSnapshot = mutableState.value
        draftSaveJob?.cancel()

        epoch += 1L
        currentScope = target
        val expectedEpoch = epoch
        setInternal(ComposerUiState(recentCommands = recents.toList(), hydrating = true))
        scope.launch {
            var promotedSnapshot: ComposerUiState? = null
            draftPersistenceMutex.withLock {
                if (profileGeneration != expectedProfile) return@withLock
                // 旧 scope 的最终快照、新 scope 的读取以及 hydration 状态提交必须处在同一串行边界。
                // 否则 Activity STOP 的 final flush 可能在“Room 已读完、revision 尚未提升”的缝隙里
                // 保存较小 revision，随后进程被杀时，用户刚输入的长文本仍会输给磁盘旧记录。
                if (
                    previousScope != null &&
                    !previousSnapshot.hydrating &&
                    (restoreTargetDraft || previousScope != target)
                ) {
                    // 从已有会话进入新主题时仍需保留旧会话自己的草稿；但连续点击“新建对话”时，
                    // previousScope 与 target 都是 new-topic，此时绝不能先把待丢弃正文重新写回 Room。
                    if (handedOffDraft != (previousScope to previousSnapshot.revision)) {
                        runCatching { persistSnapshotUnlocked(previousScope, previousSnapshot) }
                    } else {
                        handedOffDraft = null
                    }
                }
                if (profileGeneration != expectedProfile) return@withLock
                if (!restoreTargetDraft) {
                    // 明确新建对话必须删除目标 scope 的持久化草稿。只清内存会导致应用进程重建后
                    // 旧输入再次被 hydration 恢复，表现为同一个 Bug 隔一段时间重新出现。
                    runCatching { draftStore.delete(target.key) }
                    if (epoch == expectedEpoch && currentScope == target) {
                        setInternal(mutableState.value.copy(hydrating = false))
                    }
                    return@withLock
                }

                // 明确清空使用捕获的身份键，即使已经切到其他会话也必须完成；过期读取则直接跳过。
                if (epoch != expectedEpoch || currentScope != target) return@withLock
                val loaded = runCatching { draftStore.load(target.key) }.getOrNull()
                if (epoch != expectedEpoch || currentScope != target) return@withLock

                val current = mutableState.value
                if (current.revision != 0L) {
                    // 用户已在磁盘读取期间输入，内存正文必须优先。进程重建后磁盘 revision 可能比
                    // 新 ViewModel 从 0 开始递增的 revision 更大；若直接保存，Room 会把它识别为旧写入。
                    // 因此只提升 revision、不改 payload，并重新安排保存，让用户新输入最终覆盖旧磁盘草稿。
                    val promoted =
                        current.copy(
                            revision = maxOf(current.revision, (loaded?.revision ?: -1L) + 1L),
                            hydrating = false,
                        )
                    setInternal(promoted)
                    promotedSnapshot = promoted
                } else if (loaded != null) {
                    if (loaded.payload.directDelivery != null) pendingDirectRevisions[target] = loaded.revision
                    setInternal(
                        loaded.payload.toComposerState(
                            revision = loaded.revision,
                            recentCommands = recents.toList(),
                        )
                    )
                } else {
                    setInternal(current.copy(hydrating = false))
                }
            }
            // 调度 debounce 不能放在 Mutex 内，否则测试调度器或未来的立即执行实现可能反向等待
            // draftPersistenceMutex。这里只为 hydration 期间产生的新输入补一次最终保存。
            promotedSnapshot?.let(::scheduleDraftPersistence)
        }
    }

    fun isCurrent(expectedEpoch: Long): Boolean = epoch == expectedEpoch

    /** Activity STOP 前绕过 debounce，把最后一次输入同步提交给 Room。 */
    suspend fun persistCurrentDraftNow() {
        val target = currentScope ?: return
        draftSaveJob?.cancel()
        draftPersistenceMutex.withLock {
            // final flush 可能在会话 hydration 或快速切换期间等待 Mutex。必须在真正获得锁后
            // 重新读取 currentScope 与状态；使用调用前捕获的临时空快照会误删磁盘 Draft，使用
            // 新会话快照写入旧 scope 则会串话。hydration 提交也在同一锁内，因此此处拿到的一定
            // 是已经完成 revision 提升或磁盘恢复的最终状态。
            if (currentScope != target) return@withLock
            persistSnapshotUnlocked(target, mutableState.value)
        }
    }

    /**
     * 发送前的硬边界：只有当前会话和 revision 仍与点击时一致，才把完整 Draft 同步落盘。
     * 返回 null 表示用户已切换会话或状态已变化，调用方必须放弃本次网络发送。
     */
    suspend fun persistDraftForSend(expectedEpoch: Long, expectedRevision: Long): ComposerDraftScope? {
        val target = currentScope ?: return null
        val snapshot = mutableState.value
        if (epoch != expectedEpoch || snapshot.revision != expectedRevision) return null
        draftSaveJob?.cancel()
        return draftPersistenceMutex.withLock {
            // 等待磁盘锁期间会话可能已经切换；锁内再次校验。
            // 调用方必须在 Draft 已正确落盘后才能发起网络请求。
            if (
                epoch != expectedEpoch ||
                    currentScope != target ||
                    mutableState.value.revision != expectedRevision
            ) return@withLock null
            persistSnapshotUnlocked(target, snapshot)
            // 磁盘写入期间也可能切换会话或编辑，不能发送已失效的快照。
            target.takeIf { epoch == expectedEpoch && currentScope == target && mutableState.value.revision == expectedRevision }
        }
    }

    /** 写帧前保存回合标识，切换草稿时不能用同一 revision 的无标识快照覆盖它。 */
    suspend fun recordDirectDelivery(
        target: ComposerDraftScope, revision: Long, expectedProfile: Long, delivery: DirectDraftDelivery,
    ) {
        draftPersistenceMutex.withLock {
            check(profileGeneration == expectedProfile) { "session_changed" }
            val saved = checkNotNull(draftStore.load(target.key)) { "draft_changed" }
            check(saved.revision == revision && profileGeneration == expectedProfile) { "draft_changed" }
            draftStore.save(target.key, revision, saved.payload.copy(directDelivery = delivery))
            if (profileGeneration == expectedProfile) pendingDirectRevisions[target] = revision
        }
    }

    /** 只查询该草稿版本是否已有落盘投递标记，旧会话或旧版本的记录不影响当前发送。 */
    suspend fun hasRecordedDelivery(target: ComposerDraftScope, revision: Long): Boolean =
        draftPersistenceMutex.withLock { pendingDirectRevisions[target] == revision }

    /** 明确未接收时撤下落盘的对账标记，保留正文供用户手动重试。 */
    suspend fun releaseRejectedDelivery(target: ComposerDraftScope, revision: Long, expectedProfile: Long) {
        draftPersistenceMutex.withLock {
            if (profileGeneration != expectedProfile || pendingDirectRevisions[target] != revision) return@withLock
            val saved = draftStore.load(target.key) ?: return@withLock
            if (saved.revision == revision && profileGeneration == expectedProfile) {
                draftStore.save(target.key, revision, saved.payload.copy(directDelivery = null))
                pendingDirectRevisions.remove(target, revision)
            }
        }
    }

    /** 冷启动只查询规范历史确认，网络失败或不确定时原样保留正文。 */
    suspend fun reconcileDirectDelivery(
        target: ComposerDraftScope,
        accepted: suspend (String, String) -> Boolean,
    ) {
        val expectedProfile = profileGeneration
        val expectedEpoch = epoch
        val saved = draftPersistenceMutex.withLock { draftStore.load(target.key) } ?: return
        val delivery = saved.payload.directDelivery ?: return
        if (!accepted(delivery.sessionKey, delivery.turnId) || expectedProfile != profileGeneration) return
        clearAfterAcceptance(target, expectedEpoch, saved.revision, delivery)
    }

    /** 序列化草稿刷新、切会话和队列移交，不让迟到的 STOP 保存复活已转移正文。 */
    suspend fun <T> handOffDraft(
        expectedEpoch: Long,
        snapshot: ComposerUiState,
        commit: suspend (ComposerDraftScope) -> T,
    ): T {
        val target = requireNotNull(currentScope)
        draftSaveJob?.cancel()
        return draftPersistenceMutex.withLock {
            check(epoch == expectedEpoch && currentScope == target && value.revision == snapshot.revision)
            persistSnapshotUnlocked(target, snapshot)
            val result = commit(target)
            if (epoch == expectedEpoch) {
                // 队列事务已删除该 revision；只更新可见草稿，不再单独写磁盘。
                setInternal(value.copy(revision = snapshot.revision + 1, text = "", cursorPosition = 0,
                    attachments = emptyList(), attachmentRejections = emptyList(),
                    quotedContext = null, sending = false, error = null))
            } else {
                handedOffDraft = target to snapshot.revision
            }
            result
        }
    }

    /**
     * acceptance 后按点击时 revision 清理草稿。
     *
     * 发送期间文本框被禁用，正常路径 revision 不会变化；条件删除仍保留为最后一道竞态保护，
     * 防止会话切换或未来编辑行为变化时误删较新的草稿。服务端未 acceptance 时绝不能调用本方法。
     */
    suspend fun clearAfterAcceptance(
        target: ComposerDraftScope,
        expectedEpoch: Long,
        expectedRevision: Long,
        expectedDelivery: DirectDraftDelivery? = null,
    ) {
        val expectedProfile = profileGeneration
        if (epoch == expectedEpoch && currentScope == target && mutableState.value.revision == expectedRevision) {
            draftSaveJob?.cancel()
        }
        val cleared = draftPersistenceMutex.withLock {
            if (profileGeneration != expectedProfile) return@withLock false
            // 同版本的草稿可能已经被用户再次发送，旧历史回执只能清除原回合。
            if (expectedDelivery != null && draftStore.load(target.key)?.payload?.directDelivery != expectedDelivery) {
                return@withLock false
            }
            // 首轮发送可能已经创建并打开新会话，回执仍须按发送时的旧键清理。
            draftStore.delete(target.key, expectedRevision)
            if (profileGeneration != expectedProfile) return@withLock false
            pendingDirectRevisions.remove(target, expectedRevision)
            handedOffDraft = target to expectedRevision
            true
        }
        if (!cleared || epoch != expectedEpoch || currentScope != target || mutableState.value.revision != expectedRevision) return
        setInternal(
            mutableState.value.copy(
                revision = expectedRevision + 1L,
                text = "",
                cursorPosition = 0,
                attachments = emptyList(),
                attachmentRejections = emptyList(),
                quotedContext = null,
                sending = false,
                deliveryUnconfirmed = false,
                error = null,
            )
        )
    }

    fun recordRecentCommand(command: String) {
        recents.remove(command)
        recents.add(0, command)
        while (recents.size > MAX_RECENT_COMMANDS) recents.removeAt(recents.lastIndex)

        recentsRevision += 1L
        val revision = recentsRevision
        val snapshot = recents.toList()
        value = value.copy(recentCommands = snapshot)
        scope.launch {
            recentsSaveMutex.withLock {
                // 串行磁盘写入后仍需核对 revision，防止较慢的旧保存覆盖最新排序。
                if (revision == recentsRevision) recentsStore.save(snapshot)
            }
        }
    }

    private fun scheduleDraftPersistence(snapshot: ComposerUiState) {
        val target = currentScope ?: return
        draftSaveJob?.cancel()
        draftSaveJob =
            scope.launch {
                delay(DRAFT_SAVE_DEBOUNCE_MS)
                draftPersistenceMutex.withLock { persistSnapshotUnlocked(target, snapshot) }
            }
    }

    private suspend fun persistSnapshot(target: ComposerDraftScope, snapshot: ComposerUiState) {
        draftPersistenceMutex.withLock { persistSnapshotUnlocked(target, snapshot) }
    }

    private suspend fun persistSnapshotUnlocked(
        target: ComposerDraftScope,
        snapshot: ComposerUiState,
    ) {
        if (handedOffDraft == (target to snapshot.revision) || pendingDirectRevisions[target] == snapshot.revision) return
        pendingDirectRevisions.remove(target)
        if (snapshot.hasDraftContent()) {
            draftStore.save(target.key, snapshot.revision, snapshot.toDraftPayload(target))
        } else {
            // 用户把非空 Draft 清空时，内存 revision 已经比磁盘中的旧正文大 1；若按新 revision
            // 条件删除，旧记录永远匹配不到，进程重启后会把已经清空的文字重新恢复。所有草稿写入、
            // 会话切换保存和 hydration 都由 draftPersistenceMutex 串行化，因此这里按 scope 删除即可，
            // 不会越过较新的保存任务误删新输入。acceptance 清理仍使用严格 revision 条件。
            draftStore.delete(target.key)
        }
    }

    private fun setInternal(next: ComposerUiState) {
        applyingInternalState = true
        mutableState.value = next
        applyingInternalState = false
    }

    private companion object {
        const val MAX_RECENT_COMMANDS = 5
        const val DRAFT_SAVE_DEBOUNCE_MS = 250L
    }
}

internal fun existingComposerScope(profileId: String, sessionKey: String, chatId: String): ComposerDraftScope =
    ComposerDraftScope(composerProfileKey(profileId, "session:$sessionKey:$chatId"), sessionKey, chatId)

internal fun newTopicComposerScope(profileId: String): ComposerDraftScope =
    // 新主题在发送前允许切换 Workspace；只按登录身份分区，Workspace 在发送时捕获。
    ComposerDraftScope(composerProfileKey(profileId, "new-topic"), null, null)

private fun ComposerUiState.hasDifferentDraftPayload(other: ComposerUiState): Boolean =
    text != other.text ||
        cursorPosition != other.cursorPosition ||
        attachments != other.attachments ||
        quotedContext != other.quotedContext

private fun ComposerUiState.hasDraftContent(): Boolean =
    text.isNotBlank() || attachments.isNotEmpty() || !quotedContext.isNullOrBlank()

internal fun ComposerUiState.toDraftPayload(scope: ComposerDraftScope): ComposerDraftPayload =
    ComposerDraftPayload(
        text = text,
        cursorPosition = cursorPosition,
        quotedContext = quotedContext,
        attachments = attachments.map(ComposerAttachment::toDraftAttachment),
        sessionKey = scope.sessionKey,
        chatId = scope.chatId,
    )

private fun ComposerAttachment.toDraftAttachment(): ComposerDraftAttachment =
    ComposerDraftAttachment(
        uri = uri.toString(),
        name = name,
        mimeType = mimeType,
        bytes = bytes,
        outbound = outbound,
    )

private fun ComposerDraftAttachment.toComposerAttachment(): ComposerAttachment =
    ComposerAttachment(
        uri = Uri.parse(uri),
        name = name,
        mimeType = mimeType,
        bytes = bytes,
        outbound = outbound,
    )

private fun ComposerDraftPayload.toComposerState(
    revision: Long,
    recentCommands: List<String>,
): ComposerUiState =
    ComposerUiState(
        revision = revision,
        hydrating = false,
        text = text,
        cursorPosition = cursorPosition.coerceIn(0, text.length),
        attachments = attachments.map(ComposerDraftAttachment::toComposerAttachment),
        quotedContext = quotedContext,
        recentCommands = recentCommands,
        deliveryUnconfirmed = directDelivery != null,
    )
