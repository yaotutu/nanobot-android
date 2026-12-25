package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.composer.AttachmentRejection
import com.nanobot.android.feature.chat.composer.CapabilityMentionCandidate
import com.nanobot.android.feature.chat.composer.ChatQueueCoordinator
import com.nanobot.android.feature.chat.composer.ChatVoiceCoordinator
import com.nanobot.android.feature.chat.composer.Composer
import com.nanobot.android.feature.chat.composer.ComposerDraftScope
import com.nanobot.android.feature.chat.composer.ComposerStateCoordinator
import com.nanobot.android.feature.chat.composer.ComposerUiState
import com.nanobot.android.feature.chat.composer.SkillMentionCandidate
import com.nanobot.android.feature.chat.composer.activeCapabilityMentionPayloads
import com.nanobot.android.feature.chat.composer.capabilityMentionQuery
import com.nanobot.android.feature.chat.composer.existingComposerScope
import com.nanobot.android.feature.chat.composer.insertCapabilityMention
import com.nanobot.android.feature.chat.composer.insertSkillMention
import com.nanobot.android.feature.chat.composer.newTopicComposerScope
import com.nanobot.android.feature.chat.composer.normalizeQuotedContext
import com.nanobot.android.feature.chat.composer.skillMentionQuery
import com.nanobot.android.feature.chat.media.AttachmentEncoding
import com.nanobot.android.feature.chat.media.VoiceRecorder
import com.nanobot.android.feature.chat.media.ingressLimits
import com.nanobot.android.feature.chat.media.validateEncodedAttachment
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nanobot.android.core.model.GatewayProfileProvider
import com.nanobot.android.core.model.SessionAutomationJob
import com.nanobot.android.core.model.SlashCommand
import com.nanobot.android.core.model.UiCliAppAttachment
import com.nanobot.android.core.model.UiMcpPresetAttachment
import com.nanobot.android.core.model.WorkspaceScope
import com.nanobot.android.core.persistence.ComposerDraftStore
import com.nanobot.android.core.persistence.DirectDraftDelivery
import com.nanobot.android.core.persistence.ComposerRecentsStore
import com.nanobot.android.core.persistence.ComposerQueueStore
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

@HiltViewModel
class ChatViewModel
@Inject
constructor(
    private val repository: ChatRepository,
    private val attachmentEncoder: AttachmentEncoding,
    private val voiceRecorder: VoiceRecorder,
    private val composerRecentsStore: ComposerRecentsStore,
    private val composerDraftStore: ComposerDraftStore,
    private val profileProvider: GatewayProfileProvider,
    private val queueStore: ComposerQueueStore? = null,
) : ViewModel() {
    val state: StateFlow<ChatUiState> = repository.state

    // Composer 只保存一条可恢复 Draft；ViewModel 负责发送编排，Repository 负责服务端状态。
    private val composerCoordinator =
        ComposerStateCoordinator(viewModelScope, composerRecentsStore, composerDraftStore)
    // 同一输入框只需要等待最后一次送达未确认的发送；再次发送时旧核对不能清除新请求的草稿。
    private var lateDeliveryJob: Job? = null
    val composer: StateFlow<ComposerUiState> = composerCoordinator.state
    private val queueCoordinator =
        ChatQueueCoordinator(viewModelScope, repository, composerCoordinator, profileProvider, queueStore)
    internal val queue = queueCoordinator.queue

    /** Root 将生命周期和当前目的地转成可见状态，投递条件由协调器决定。 */
    fun setChatVisible(visible: Boolean) = queueCoordinator.setChatVisible(visible)

    /** Root 离开认证范围时同时丢弃 Composer、回执监听和当前队列投影。 */
    fun clearChatScope() {
        lateDeliveryJob?.cancel()
        deliveryRecoveryScopes.value = emptyList()
        composerProfileId = null
        openedComposerScope = null
        composerCoordinator.clearScope()
        queueCoordinator.clearScope()
    }

    suspend fun awaitChatScopeWrites() {
        composerCoordinator.awaitPendingWrites()
        queueCoordinator.awaitPendingWrites()
    }
    private val voiceCoordinator =
        ChatVoiceCoordinator(
            scope = viewModelScope,
            recorder = voiceRecorder,
            composer = composerCoordinator,
            transcriptionSettings = repository::currentTranscriptionSettings,
            transcribe = repository::transcribeAudio,
        )

    // 同名会话在不同 Gateway 或登录身份下有独立的草稿。
    private var openedComposerScope: ComposerDraftScope? = null
    private var composerProfileId: String? = null
    private val deliveryRecoveryScopes = MutableStateFlow<List<ComposerDraftScope>>(emptyList())

    init {
        viewModelScope.launch {
            combine(deliveryRecoveryScopes, repository.queueConnectionGeneration) { scopes, connection ->
                scopes.takeIf { connection != null }.orEmpty()
            }.collectLatest { scopes ->
                for (target in scopes) {
                    try {
                        composerCoordinator.reconcileDirectDelivery(target, repository::wasDirectDeliveryAccepted)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // 规范历史暂时不可用时保留草稿，下一次连接可重新核对。
                    }
                }
            }
        }
    }

    fun open(
        sessionKey: String,
        chatId: String,
        workspaceScope: WorkspaceScope? = null,
        modelPreset: String? = null,
    ) {
        // 预览内容属于当前会话，重新打开会话时先关闭，避免旧文件内容短暂残留。
        repository.clearFilePreview()
        val profileId = profileProvider.currentProfileId() ?: return
        bindComposerProfile(profileId)
        val target = existingComposerScope(profileId, sessionKey, chatId)
        if (openedComposerScope != target) {
            voiceCoordinator.reset()
            composerCoordinator.switchScope(target)
            openedComposerScope = target
        }
        repository.openSession(sessionKey, chatId, workspaceScope, modelPreset)
        deliveryRecoveryScopes.value = listOf(target, newTopicComposerScope(profileId))
    }

    /** 用户明确点击“新建对话”：旧的新主题草稿属于被放弃的输入，必须从内存和磁盘一起清空。 */
    fun startNewTopic(workspaceScope: WorkspaceScope? = null) =
        enterNewTopic(workspaceScope = workspaceScope, restoreComposerDraft = false)

    /**
     * Root 在启动恢复或删除最后一个会话后进入空选择态时使用。该路径不是用户主动新建，
     * 因此仍需恢复 new-topic 草稿，避免进程重建静默丢失尚未发送的输入。
     */
    fun restoreNewTopic() = enterNewTopic(restoreComposerDraft = true)

    private fun enterNewTopic(workspaceScope: WorkspaceScope? = null, restoreComposerDraft: Boolean) {
        val profileId = profileProvider.currentProfileId() ?: return
        bindComposerProfile(profileId)
        repository.clearFilePreview()
        voiceCoordinator.reset()
        // Composer 的草稿作用域与 Repository 的新主题 Workspace 必须使用同一个解析结果。
        // 否则从非默认会话新建默认主题时，正文可能写进旧 Workspace 的草稿 key，进程恢复后串稿。
        val resolvedScope = workspaceScope
            ?: state.value.workspaces?.defaultScope
            ?: state.value.workspaceScope
        composerCoordinator.switchScope(
            target = newTopicComposerScope(profileId),
            restoreTargetDraft = restoreComposerDraft,
        )
        openedComposerScope = null
        repository.startNewTopic(resolvedScope)
        deliveryRecoveryScopes.value = listOf(newTopicComposerScope(profileId))
    }

    private fun bindComposerProfile(profileId: String) {
        if (composerProfileId != profileId) {
            // 普通会话切换仍保存草稿，离开认证身份时则淘汰旧 scope，避免清理后被回写。
            composerCoordinator.clearScope()
            openedComposerScope = null
            composerProfileId = profileId
        }
        queueCoordinator.bindProfile(profileId)
    }

    fun setWorkspaceScope(workspaceScope: WorkspaceScope) {
        if (state.value.activeTurnId == null) repository.setWorkspaceScope(workspaceScope)
    }

    /**
     * 新主题专用的 Workspace 入口。
     *
     * 新主题尚未有 chatId 时，用户可以在首条消息发出前调整作用域；一旦发送流程已经开始，
     * 即使服务端还没有返回新会话 ID，也必须拒绝迟到的点击，确保本次请求使用的 Workspace
     * 与输入框显示的选择保持一致。已有会话仍走 [setWorkspaceScope]，不改变历史会话的访问设置。
     */
    fun setDraftWorkspaceScope(workspaceScope: WorkspaceScope) {
        val current = state.value
        if (
            current.sessionKey != null ||
                current.chatId != null ||
                current.activeTurnId != null ||
                composerCoordinator.value.sending
        ) {
            return
        }
        repository.setWorkspaceScope(workspaceScope)
        // 改选后撤下上一候选的拒绝提示，保留草稿以及其他无关错误。
        val composer = composerCoordinator.value
        if (composer.error?.contains("workspace_scope_rejected", ignoreCase = true) == true) {
            composerCoordinator.value = composer.copy(error = null)
        }
    }

    /** 浏览和解析沿用 Gateway 请求；在选择器取消时由调用协程取消。 */
    internal suspend fun browseWorkspaceDirectories(path: String, query: String) = repository.browseWorkspaceDirectories(path, query)

    internal suspend fun resolveWorkspaceDirectory(path: String) = repository.resolveWorkspaceDirectory(path)

    fun newChat(onCreated: (String) -> Unit = {}) =
        viewModelScope.launch {
            val requestEpoch = composerCoordinator.epoch
            runCatching { repository.newChat(state.value.workspaceScope) }
                .onSuccess { sessionKey ->
                    if (requestEpoch == composerCoordinator.epoch) onCreated(sessionKey)
                }
                .onFailure {
                    if (requestEpoch == composerCoordinator.epoch) {
                        composerCoordinator.value =
                            composerCoordinator.value.copy(error = it.message ?: "new_chat_failed")
                    }
                }
        }

    // 新打开的选择器以 Gateway 目录为准，用户在其他端更新预设后可直接重新打开查看。
    fun refreshModelCatalog() = repository.refreshModelCatalog()

    fun changeModelPreset(name: String) =
        viewModelScope.launch { runCatching { repository.changeModelPreset(name) } }

    // 按钮只提交当前提示携带的身份，失败和状态更新由 Repository 统一发布。
    internal fun resolveRecovery(id: String, resume: Boolean) =
        viewModelScope.launch { repository.resolveRecovery(id, resume) }

    internal fun dismissTurnFailure(failure: ChatTurnFailure) = repository.dismissTurnFailure(failure)

    fun refresh() = repository.refresh()

    fun loadOlder() = repository.loadOlder()

    fun setQuotedContext(content: String) {
        if (!canEditDraft()) return
        val normalized = normalizeQuotedContext(content)
        composerCoordinator.value =
            composerCoordinator.value.copy(
                quotedContext = normalized.takeIf(String::isNotEmpty),
                error = null,
            )
    }

    fun clearQuotedContext() {
        if (!canEditDraft()) return
        composerCoordinator.value = composerCoordinator.value.copy(quotedContext = null)
    }

    fun updateText(text: String, cursorPosition: Int = text.length) {
        if (!canEditDraft()) return
        composerCoordinator.value =
            composerCoordinator.value.copy(
                text = text,
                cursorPosition = cursorPosition.coerceIn(0, text.length),
                slashMenuDismissed = false,
                mentionMenuDismissed = false,
                error = null,
            )
    }

    fun selectSlashCommand(command: SlashCommand) {
        val turnActive = state.value.activeTurnId != null
        val stopActiveTurn = command.command == "/stop" || command.lifecycle == "stop_active_turn"
        if (turnActive && stopActiveTurn) {
            // Active turn 的唯一提交动作是 Stop；停止服务端 turn 不应清空用户正在编辑的 Draft。
            stop()
            return
        }
        if (!canEditDraft()) return

        composerCoordinator.recordRecentCommand(command.command)
        val nextText = if (command.acceptsArgs) "${command.command} " else command.command
        composerCoordinator.value =
            composerCoordinator.value.copy(
                text = nextText,
                cursorPosition = nextText.length,
                slashMenuDismissed = true,
                mentionMenuDismissed = false,
                error = null,
            )
    }

    fun selectSkillMention(candidate: SkillMentionCandidate) {
        if (!canEditDraft()) return
        val current = composerCoordinator.value
        val query = skillMentionQuery(current.text, current.cursorPosition) ?: return
        val next = insertSkillMention(current.text, query, candidate)
        composerCoordinator.recordRecentCommand(candidate.command)
        composerCoordinator.value =
            composerCoordinator.value.copy(
                text = next.value,
                cursorPosition = next.cursor,
                slashMenuDismissed = true,
                mentionMenuDismissed = false,
                error = null,
            )
    }

    fun selectCapabilityMention(candidate: CapabilityMentionCandidate) {
        if (!canEditDraft()) return
        val current = composerCoordinator.value
        val query = capabilityMentionQuery(current.text, current.cursorPosition) ?: return
        val next = insertCapabilityMention(current.text, query, candidate)
        composerCoordinator.value =
            current.copy(
                text = next.value,
                cursorPosition = next.cursor,
                slashMenuDismissed = false,
                mentionMenuDismissed = true,
                error = null,
            )
    }

    fun removeAttachment(index: Int) {
        if (!canEditDraft()) return
        val current = composerCoordinator.value
        if (index !in current.attachments.indices) return
        composerCoordinator.value =
            current.copy(attachments = current.attachments.filterIndexed { itemIndex, _ -> itemIndex != index })
    }

    internal fun dismissAttachmentRejections() {
        // 仅清当前已展示的拒绝项。随后完成的并发选择仍可报告该文件自己的结果。
        composerCoordinator.update { it.copy(attachmentRejections = emptyList()) }
    }

    fun addAttachments(uris: List<Uri>) {
        if (uris.isEmpty() || !canEditDraft()) return

        // 在启动协程前捕获 epoch，避免用户切换会话后协程才开始执行时，
        // 错把旧会话的附件任务绑定到新会话的 composer。
        val requestEpoch = composerCoordinator.epoch
        val limits = ingressLimits(state.value.limits)
        val current = composerCoordinator.value
        // encodingCount 代表已经占用的附件名额；并发选择附件时必须把它计入
        // available，否则多批任务可能共同超过服务端的附件数量上限。
        val available =
            (limits.maxCount - current.attachments.size - current.encodingCount).coerceAtLeast(0)
        val selected = uris.take(available)
        composerCoordinator.value = current.copy(encodingCount = current.encodingCount + selected.size)

        viewModelScope.launch {
            // 在释放本批编码名额前报告未入选的文件，防止发送清空草稿后才出现上一批的提示。
            val skipped = uris.drop(selected.size).map { uri ->
                if (!composerCoordinator.isCurrent(requestEpoch)) return@launch
                AttachmentRejection(attachmentEncoder.displayName(uri), "too_many_attachments")
            }
            if (!composerCoordinator.isCurrent(requestEpoch)) return@launch
            val draft = composerCoordinator.value
            if (skipped.isNotEmpty() && !draft.sending && (draft.encodingCount > 0 || draft.attachments.isNotEmpty())) {
                composerCoordinator.update { it.copy(attachmentRejections = it.attachmentRejections + skipped) }
            }
            selected.forEach { uri ->
                try {
                    val attachment = attachmentEncoder.encode(
                        uri,
                        limits.maxFileBytes,
                        allowGenericBinary = true,
                    )
                    if (requestEpoch != composerCoordinator.epoch) return@launch
                    val error =
                        validateEncodedAttachment(
                            current = composerCoordinator.value.attachments,
                            candidate = attachment,
                            limits = limits,
                        )
                    composerCoordinator.update { draft ->
                        if (error == null) draft.copy(attachments = draft.attachments + attachment)
                        else draft.copy(attachmentRejections = draft.attachmentRejections + AttachmentRejection(attachment.name, error))
                    }
                } catch (error: CancellationException) {
                    // ViewModel 被销毁或任务被取消时必须保留协程取消语义，不能把取消
                    // 当作普通附件错误吞掉，否则上层生命周期无法正确结束编码任务。
                    throw error
                } catch (error: Exception) {
                    if (composerCoordinator.isCurrent(requestEpoch)) {
                        val name = attachmentEncoder.displayName(uri)
                        if (!composerCoordinator.isCurrent(requestEpoch)) return@launch
                        // 重新读取名称可能跨越会话切换。提交前核对代次，旧结果不能进入新草稿。
                        val reason = when (error.message) {
                            "too_large", "unsupported_type", "empty_file" -> error.message.orEmpty()
                            else -> "io"
                        }
                        composerCoordinator.update {
                            it.copy(attachmentRejections = it.attachmentRejections + AttachmentRejection(name, reason))
                        }
                    }
                } finally {
                    if (requestEpoch == composerCoordinator.epoch) {
                        composerCoordinator.value =
                            composerCoordinator.value.copy(
                                encodingCount =
                                    (composerCoordinator.value.encodingCount - 1).coerceAtLeast(0)
                            )
                    }
                }
            }
        }
    }

    internal fun enqueueDraft() = queueCoordinator.enqueueDraft()
    internal fun editQueued(id: String, text: String) = queueCoordinator.editQueued(id, text)
    internal fun removeQueued(id: String) = queueCoordinator.removeQueued(id)
    internal fun moveQueuedUp(id: String) = queueCoordinator.moveQueuedUp(id)
    internal fun sendQueuedHead(id: String, guide: Boolean = false) = queueCoordinator.sendQueuedHead(id, guide)

    fun send() {
        // 即使旧界面的点击在账号切换后到达，也不能发送上一登录范围的正文。
        if (composerProfileId == null || composerProfileId != profileProvider.currentProfileId()) return
        val current = composerCoordinator.value
        // 产品取舍：服务端仍有 active turn 时，主按钮和业务入口都只允许 Stop。
        // 这里的业务 guard 不能只依赖 UI，否则 IME Send、无障碍动作或迟到点击仍可能绕过按钮。
        if (
            state.value.activeTurnId != null ||
                queue.value.busy ||
                current.sending || current.deliveryUnconfirmed ||
                // hydration 完成前磁盘可能持有更大的 revision。此时允许编辑但禁止发送，避免
                // 较小 revision 的同步保存被 Room 拒绝后仍调用网络，导致 acceptance 后旧草稿复活。
                current.hydrating ||
                current.encodingCount > 0 ||
                (current.text.isBlank() &&
                    current.attachments.isEmpty() &&
                    current.quotedContext.isNullOrBlank())
        ) return

        val capabilityPayloads =
            activeCapabilityMentionPayloads(
                value = current.text,
                cliApps = state.value.cliApps,
                mcpPresets = state.value.mcpPresets,
            )
        // 用户主动开启下一轮回复后，恢复该会话的自动出队。
        queueCoordinator.resumeAfterManualSend()
        val requestEpoch = composerCoordinator.epoch
        val requestProfile = composerCoordinator.profileGeneration
        val snapshotRevision = current.revision
        val text = current.text
        val attachments = current.attachments
        val quotedContext = current.quotedContext
        val options =
            ChatSendOptions(
                retainFailureInTimeline = false,
                cliApps = capabilityPayloads.cliApps,
                mcpPresets = capabilityPayloads.mcpPresets,
                capabilityPayloadsResolved = true,
                workspaceScope = state.value.workspaceScope,
                sessionGuard =
                    ChatSessionGuard(
                        sessionKey = state.value.sessionKey,
                        chatId = state.value.chatId,
                    ),
            )

        // acceptance 返回前保持正文、引用和附件可见，但文本框进入只读，避免同一 revision
        // 同时代表“正在发送的内容”和“下一份草稿”而重新引入双状态同步问题。
        lateDeliveryJob?.cancel()
        composerCoordinator.value = current.copy(sending = true, error = null)
        viewModelScope.launch {
            var persistedScope: ComposerDraftScope? = null
            try {
                // Room 是网络发送的前置条件。若本地保存失败，绝不调用 Repository，Composer 原样保留。
                val sentDraft = composerCoordinator.persistDraftForSend(requestEpoch, snapshotRevision) ?: return@launch

                persistedScope = sentDraft

                when (
                    val outcome =
                        repository.send(
                            text = text,
                            media = attachments.map { it.outbound },
                            quotedContext = quotedContext,
                            options = options.copy(recordDirectDelivery = { sessionKey, turnId ->
                                composerCoordinator.recordDirectDelivery(
                                    sentDraft, snapshotRevision, requestProfile, DirectDraftDelivery(sessionKey, turnId),
                                )
                            }),
                        )
                ) {
                    ChatSendOutcome.Accepted -> {
                        // 只有明确 acceptance 才清空；条件 revision 防止迟到结果误删其他会话或新输入。
                        composerCoordinator.clearAfterAcceptance(sentDraft, requestEpoch, snapshotRevision)
                    }
                    is ChatSendOutcome.DeliveryUnconfirmed -> {
                        finishSendFailure(requestEpoch, "socket_delivery_unknown", deliveryUnconfirmed = true)
                        // 迟到 ACK 与后续历史都可确认原回合，但编辑或切换后的草稿不能被清空。
                        lateDeliveryJob = viewModelScope.launch {
                            val confirmed = withTimeoutOrNull(120_000) {
                                combine(repository.confirmedDeliveryTurns, composer) { turns, draft ->
                                    when {
                                        composerCoordinator.epoch != requestEpoch || draft.revision != snapshotRevision -> false
                                        outcome.turnId in turns -> true
                                        else -> null
                                    }
                                }.first { it != null }
                            }
                            if (confirmed == true) composerCoordinator.clearAfterAcceptance(sentDraft, requestEpoch, snapshotRevision)
                        }
                    }
                    is ChatSendOutcome.NotAccepted -> {
                        composerCoordinator.releaseRejectedDelivery(sentDraft, snapshotRevision, requestProfile)
                        finishSendFailure(requestEpoch, outcome.reason)
                    }
                    is ChatSendOutcome.FailedRetained -> {
                        composerCoordinator.releaseRejectedDelivery(sentDraft, snapshotRevision, requestProfile)
                        finishSendFailure(requestEpoch, outcome.reason)
                    }
                }
            } catch (error: CancellationException) {
                // 取消可能发生在 WebSocket 已写出之后。磁盘 Draft 保持原样，恢复后由用户决定是否重发。
                throw error
            } catch (error: Exception) {
                // 未分类异常保留原有投递标记时，按待确认处理，避免误开放同一份草稿。
                val unconfirmed = persistedScope?.let {
                    composerCoordinator.hasRecordedDelivery(it, snapshotRevision)
                } == true
                finishSendFailure(requestEpoch, error.message ?: "message_send_failed", unconfirmed)
            }
        }
    }

    /**
     * 发送 acceptance 等待期禁止修改 payload。
     *
     * UI 会同步禁用文本、附件和引用入口，这里的业务 guard 负责兜住 IME、无障碍动作、迟到
     * callback 与测试直接调用，避免发送快照和可见 Draft 再次分裂成两份状态。Active turn 不在
     * 此限制中：用户仍可编辑下一条，只是主操作固定为 Stop。
     */
    private fun canEditDraft(): Boolean = !composerCoordinator.value.sending

    /** 发送失败只解除只读并展示错误；正文、引用、附件和磁盘 Draft 都保持不变。 */
    private fun finishSendFailure(
        requestEpoch: Long,
        reason: String,
        deliveryUnconfirmed: Boolean = false,
    ) {
        if (requestEpoch != composerCoordinator.epoch) return
        composerCoordinator.value =
            composerCoordinator.value.copy(
                sending = false,
                deliveryUnconfirmed = deliveryUnconfirmed,
                error = reason,
            )
    }

    fun retry(messageId: String) {
        if (state.value.activeTurnId != null || composerCoordinator.value.retryingMessageId != null)
            return
        composerCoordinator.value =
            composerCoordinator.value.copy(retryingMessageId = messageId, error = null)
        viewModelScope.launch {
            val requestEpoch = composerCoordinator.epoch
            runCatching { repository.retry(messageId) }
                .onSuccess { outcome ->
                    // 重试再次被服务端拒绝时 Repository 会保留新的 FAILED 气泡；Composer 不再
                    // 额外显示同一错误，避免用户同时看到气泡状态和底部错误两份反馈。
                    if (requestEpoch == composerCoordinator.epoch) {
                        // 重试帧已发出而确认丢失时，同样提示先核对历史。
                        val error = "socket_delivery_unknown".takeIf { outcome is ChatSendOutcome.DeliveryUnconfirmed }
                        composerCoordinator.value = composerCoordinator.value.copy(error = error)
                    }
                }
                .onFailure { error ->
                    if (requestEpoch == composerCoordinator.epoch) {
                        composerCoordinator.value =
                            composerCoordinator.value.copy(
                                error = error.message ?: "message_send_failed"
                            )
                    }
                }
            if (requestEpoch == composerCoordinator.epoch) {
                composerCoordinator.value = composerCoordinator.value.copy(retryingMessageId = null)
            }
        }
    }

    fun fork(messageId: String, beforeUserIndex: Int, title: String) {
        if (composerCoordinator.value.forkingMessageId != null) return
        composerCoordinator.value =
            composerCoordinator.value.copy(forkingMessageId = messageId, error = null)
        // 在启动 coroutine 之前捕获 epoch，避免切换会话发生在调度前时误把旧结果
        // 应用到新会话的 Composer 状态。
        val requestEpoch = composerCoordinator.epoch
        viewModelScope.launch {
            runCatching { repository.fork(beforeUserIndex, title) }
                .onSuccess {
                    if (requestEpoch == composerCoordinator.epoch) {
                        composerCoordinator.value = ComposerUiState()
                    }
                }
                .onFailure { error ->
                    if (requestEpoch == composerCoordinator.epoch) {
                        composerCoordinator.value =
                            composerCoordinator.value.copy(error = error.message ?: "fork_failed")
                    }
                }
            if (requestEpoch == composerCoordinator.epoch) {
                composerCoordinator.value = composerCoordinator.value.copy(forkingMessageId = null)
            }
        }
    }

    fun startVoiceRecording(permissionGranted: Boolean) {
        if (canEditDraft()) voiceCoordinator.start(permissionGranted)
    }

    fun stopVoiceRecording(cancelled: Boolean = false, maxReached: Boolean = false) =
        voiceCoordinator.stop(cancelled, maxReached)

    /** 锁屏、HOME 或切到其他应用时停止录音，并绕过 debounce 尽力保存最后一次输入。 */
    fun onAppBackgrounded() {
        voiceCoordinator.stop(cancelled = true)
        viewModelScope.launch {
            // 发送中的 payload 已在网络调用前同步保存；这里主要覆盖尚未点击发送的最后几百毫秒输入。
            runCatching { composerCoordinator.persistCurrentDraftNow() }
        }
    }

    fun stop() = queueCoordinator.stop()

    fun clearError() = repository.clearError()

    /** 请求当前会话的文件预览；仓储层负责校验会话并隔离迟到响应。 */
    suspend fun loadSubagentActivity(turnId: String) = repository.loadSubagentActivity(turnId)

    fun previewFile(path: String) = repository.loadFilePreview(path)

    fun closeFilePreview() = repository.clearFilePreview()

    /** Compose 只获得无凭据的绝对媒体地址，不直接依赖凭据提供者或网络客户端。 */
    fun resolveMediaUrl(url: String): String = repository.resolveMediaUrl(url)

    val loadSessionAutomations: suspend (String) -> List<SessionAutomationJob> =
        repository::loadSessionAutomations

    override fun onCleared() {
        voiceCoordinator.close()
        super.onCleared()
    }

}
