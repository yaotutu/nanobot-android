package com.nanobot.android.feature.chat

import com.nanobot.android.core.model.ChatRecoveryState
import com.nanobot.android.core.model.CliAppInfo
import com.nanobot.android.core.model.InboundEvent
import com.nanobot.android.core.model.FilePreviewPayload
import com.nanobot.android.core.model.McpPresetInfo
import com.nanobot.android.core.model.OutboundMedia
import com.nanobot.android.core.model.SessionAutomationJob
import com.nanobot.android.core.model.SkillSummary
import com.nanobot.android.core.model.SlashCommand
import com.nanobot.android.core.model.UiCliAppAttachment
import com.nanobot.android.core.model.UiMcpPresetAttachment
import com.nanobot.android.core.model.UiMessage
import com.nanobot.android.core.model.SubagentActivityStatus
import com.nanobot.android.core.model.WebUiIngressLimits
import com.nanobot.android.core.model.WorkspaceDirectories
import com.nanobot.android.core.model.WorkspaceDirectory
import com.nanobot.android.core.model.WorkspaceScope
import com.nanobot.android.core.model.WorkspacesPayload
import com.nanobot.android.feature.chat.model.ChatModelSelection
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

interface ChatRepository {
    val state: StateFlow<ChatUiState>
    /** 只提供服务端确认过的回合，供仍持有原草稿版本的发送方补收迟到确认。 */
    val confirmedDeliveryTurns: Flow<Set<String>> get() = flowOf(emptySet())
    suspend fun wasDirectDeliveryAccepted(sessionKey: String, turnId: String): Boolean = false
    /**
     * 通知 Repository 一个认证会话已经建立。
     *
     * Composer 目录和 Workspace 都依赖认证 Token，不能在 Singleton 构造阶段抢跑。
     * [sessionEpoch] 由认证层生成，同一登录会话内的 Token 续期不会重复加载已经成功的目录；
     * 目录加载失败时，后续 Ready 通知仍可触发重试。
     */
    fun onAuthenticated(sessionEpoch: Long) = Unit
    /**
     * 清理当前登录会话留下的聊天状态，避免退出登录后旧会话内容继续显示。
     */
    fun reset()
    fun startNewTopic(workspaceScope: WorkspaceScope? = null)
    fun openSession(sessionKey: String, chatId: String, workspaceScope: WorkspaceScope? = null, modelPreset: String? = null)
    suspend fun newChat(workspaceScope: WorkspaceScope? = null): String
    // 默认实现供不涉及工作区浏览的 Repository 测试替身使用。
    suspend fun browseWorkspaceDirectories(path: String, query: String): WorkspaceDirectories = error("workspace_browser_unavailable")
    suspend fun resolveWorkspaceDirectory(path: String): WorkspaceDirectory = error("workspace_resolver_unavailable")
    fun setWorkspaceScope(workspaceScope: WorkspaceScope)
    /** 打开选择器时只刷新当前 Gateway 的预设目录，避免重载对话历史。 */
    fun refreshModelCatalog()
    suspend fun changeModelPreset(name: String)
    /** 恢复操作仅提交提示中的服务端 id，由 Gateway 校验并推进。 */
    suspend fun resolveRecovery(id: String, resume: Boolean) = Unit
    fun dismissTurnFailure(failure: ChatTurnFailure) = Unit
    fun refresh()
    fun loadOlder()
    /** 前台连接世代变化时允许队列重新核对，断开时不依赖缓存自动发送。 */
    val queueConnectionGeneration: Flow<Long?> get() = flowOf(null)
    suspend fun inspectQueue(guard: ChatSessionGuard, id: String): QueueInspection = QueueInspection.Unavailable
    suspend fun send(
        text: String,
        media: List<OutboundMedia> = emptyList(),
        quotedContext: String? = null,
        options: ChatSendOptions = ChatSendOptions(),
    ): ChatSendOutcome
    suspend fun retry(messageId: String): ChatSendOutcome
    suspend fun fork(beforeUserIndex: Int, title: String? = null): String
    fun captureStopRequest(): StopTurnRequest?
    fun stop(request: StopTurnRequest): Boolean
    fun stop(): Boolean = captureStopRequest()?.let(::stop) ?: false
    fun currentTranscriptionSettings(): com.nanobot.android.core.model.TranscriptionSettings? = null
    suspend fun transcribeAudio(dataUrl: String, durationMs: Long): String
    suspend fun loadSessionAutomations(sessionKey: String): List<SessionAutomationJob>
    /** 异步加载当前会话中某次文件编辑对应的文件内容。 */
    suspend fun loadSubagentActivity(turnId: String) = Unit

    fun loadFilePreview(path: String)
    /** 关闭预览并清理可能已经过期的加载错误。 */
    fun clearFilePreview()
    /**
     * 把历史消息中的相对媒体路径解析为可加载地址。默认实现原样返回，测试 Fake 无需感知网络；
     * 生产 Repository 会补齐当前 Gateway origin，但不会把 Token 拼入 URL。
     */
    fun resolveMediaUrl(url: String): String = url
    fun clearError()
}

enum class QueueInspection { Unavailable, Idle, Active, Accepted }

data class ChatSendOptions(
    val sideChannel: Boolean = false,
    val continueActiveTurn: Boolean = false,
    val cliApps: List<UiCliAppAttachment> = emptyList(),
    val mcpPresets: List<UiMcpPresetAttachment> = emptyList(),
    val capabilityPayloadsResolved: Boolean = false,
    val workspaceScope: WorkspaceScope? = null,
    /**
     * 普通调用默认在时间轴保留 FAILED 气泡。Composer 直发会关闭该选项，因为失败时完整 Draft
     * 仍留在输入框中；同一正文若再生成失败气泡，会形成两份可重试入口并增加重复发送风险。
     */
    val retainFailureInTimeline: Boolean = true,
    /**
     * 发送开始时捕获的会话身份。切换会话后，旧 prompt 必须失败而不是发到新会话。
     */
    val sessionGuard: ChatSessionGuard? = null,
    // 队列身份同时用于传输和冷启动后从规范历史核对，不用来重放请求。
    val persistedTurnId: String? = null,
    // 队列补充消息绑定具体回合，附件上传期间活动回合可能已经切换。
    val expectedActiveTurnId: String? = null,
    /** 自动出队只允许在已确认恢复状态的原连接发送，上传期间重连后保留队首。 */
    val expectedQueueConnection: Long? = null,
    /** 会话建立后、帧发送前，用实际目标及已分配的回合标识更新原草稿。 */
    val recordDirectDelivery: (suspend (sessionKey: String, turnId: String) -> Unit)? = null,
)

sealed interface ChatSendOutcome {
    data object Accepted : ChatSendOutcome

    /** 帧已交给 Socket，但尚未从回执或规范历史确认送达。 */
    data class DeliveryUnconfirmed(val turnId: String) : ChatSendOutcome

    /** 队首尚未写出聊天帧或已被 Gateway 明确拒绝，可安全归还为待手动发送。 */
    data class NotAccepted(val reason: String) : ChatSendOutcome

    /** acceptance 失败；messageId 供保留 FAILED 气泡的调用方定位消息，Composer 直发只使用 reason。 */
    data class FailedRetained(
        val messageId: String,
        val reason: String,
    ) : ChatSendOutcome
}

data class ChatSessionGuard(
    val sessionKey: String?,
    val chatId: String?,
)

enum class ChatCreation { NEW, FORK }

/** 回合运行失败与发送拒绝、历史加载、模型切换错误分别保存。 */
data class ChatTurnFailure(
    val kind: String?,
    val errorKind: String?,
    val turnId: String? = null,
    val attempts: Int? = null,
)

data class ChatModelRetry(
    val event: InboundEvent.RetryStatus,
    val retryAtElapsedMs: Long? = null,
)

data class ChatUiState(
    val sessionKey: String? = null,
    /** 仅 Gateway 创建或分叉成功时发布；普通打开已有会话不会产生创建事件。 */
    val createdSession: ChatCreation? = null,
    val chatId: String? = null,
    val messages: List<UiMessage> = emptyList(),
    /** 只保存当前会话内客户端确认发送失败的本地消息 ID，不伪造服务端历史字段。 */
    val failedMessageIds: Set<String> = emptySet(),
    val loading: Boolean = false,
    val loadingOlder: Boolean = false,
    /** 较早消息的分页失败只在时间轴顶部提示，已加载会话仍可继续读写。 */
    val olderPageFailed: Boolean = false,
    val sendingTurnIds: Set<String> = emptySet(),
    val activeTurnId: String? = null,
    /** 正在向服务端提交停止请求的 turn；非空时 UI 必须禁用停止按钮，防止重复 `/stop`。 */
    val stoppingTurnId: String? = null,
    val hasMoreBefore: Boolean = false,
    val beforeCursor: String? = null,
    val userMessageOffset: Int = 0,
    val error: String? = null,
    val limits: WebUiIngressLimits? = null,
    val slashCommands: List<SlashCommand> = emptyList(),
    val skills: List<SkillSummary> = emptyList(),
    val cliApps: List<CliAppInfo> = emptyList(),
    val mcpPresets: List<McpPresetInfo> = emptyList(),
    val workspaces: WorkspacesPayload? = null,
    val workspaceScope: WorkspaceScope? = null,
    val model: ChatModelSelection = ChatModelSelection(),
    val modelRetry: ChatModelRetry? = null,
    val turnFailure: ChatTurnFailure? = null,
    val recovery: ChatRecoveryState? = null,
    /** 模型失败结束帧先于恢复决策。即使用户立即关闭提示，也要等 Gateway 确定是否能继续。 */
    val awaitingRecovery: Boolean = false,
    val recoveryActionPending: Boolean = false,
    val recoveryActionFailed: Boolean = false,
    /** 当前会话的恢复状态已经由哪一代连接确认。旧连接的结果不能用于自动出队。 */
    val recoveryConnectionGeneration: Long? = null,
    val filePreview: FilePreviewPayload? = null,
    val filePreviewLoading: Boolean = false,
    val filePreviewError: String? = null,
    /** 子代理独立于父工具调用结束，按任务 ID 保存当前会话最新状态。 */
    val subagentActivity: Map<String, SubagentActivityStatus> = emptyMap(),
) {
    /** turn_end 与 recovery_state 先后到达，在两者之间也保留队首。 */
    val blocksQueuedSend: Boolean
        get() = awaitingRecovery || recoveryActionPending || recovery?.needsDecision == true || recovery?.status == "resuming" ||
            turnFailure?.kind == "model"
}

/** 停止请求携带完整会话身份，用于隔离切换会话、reset 与迟到失败回调。 */
class StopTurnRequest internal constructor(
    val sessionKey: String?,
    val chatId: String,
    val turnId: String,
    val connectionGeneration: Long,
    val sessionGeneration: Long,
)

/** active 恢复期间的低频 HTTP 补偿间隔，避免 busy loop，同时不依赖缺失的 reconnect TurnEnd。 */


/** Gateway 为外部渠道历史分配 channel. 别名，这类会话继承服务端权限，不接受 WebUI 权限写入。 */
internal val ChatUiState.isChannelHistory: Boolean
    get() = chatId?.startsWith("channel.") == true

/**
 * 网络响应只能写回发起请求时对应的完整会话身份；sessionKey 相同但 chatId 不同
 * 仍然代表两个独立的远程聊天，不能让旧响应覆盖当前会话。
 */
internal fun ChatUiState.matchesSession(sessionKey: String?, chatId: String?): Boolean =
    this.sessionKey == sessionKey && this.chatId == chatId
