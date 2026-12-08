package com.nanobot.android.feature.chat

import com.nanobot.android.core.model.GatewayProfileProvider
import com.nanobot.android.core.model.GatewayRuntimeSnapshotProvider
import com.nanobot.android.core.model.CliAppInfo
import com.nanobot.android.core.model.FilePreviewPayload
import com.nanobot.android.core.model.InboundEvent
import com.nanobot.android.core.model.IngressLimitsProvider
import com.nanobot.android.core.model.McpPresetInfo
import com.nanobot.android.core.model.ModelPresetInfo
import com.nanobot.android.core.model.OutboundMedia
import com.nanobot.android.core.model.SessionAutomationJob
import com.nanobot.android.core.model.SettingsPayload
import com.nanobot.android.core.model.SkillSummary
import com.nanobot.android.core.model.SlashCommand
import com.nanobot.android.core.model.UiCliAppAttachment
import com.nanobot.android.core.model.UiMediaAttachment
import com.nanobot.android.core.model.UiMcpPresetAttachment
import com.nanobot.android.core.model.UiMessage
import com.nanobot.android.core.model.WebUiIngressLimits
import com.nanobot.android.core.model.WebUiThreadPayload
import com.nanobot.android.core.model.WorkspaceScope
import com.nanobot.android.core.model.WorkspaceDirectories
import com.nanobot.android.core.model.WorkspaceDirectory
import com.nanobot.android.core.model.WorkspacesPayload
import com.nanobot.android.core.model.normalized
import com.nanobot.android.core.network.GatewayRead
import com.nanobot.android.core.network.GatewayMutation
import com.nanobot.android.core.network.GatewayApiClient
import com.nanobot.android.core.persistence.StartupCacheStore
import com.nanobot.android.core.transport.MessageDeliveryUnknownException
import com.nanobot.android.core.transport.MessageSendResult
import com.nanobot.android.core.transport.NanobotTransport
import com.nanobot.android.core.transport.TransportError
import com.nanobot.android.core.transport.TransportState
import com.nanobot.android.core.transport.TransportStatus
import com.nanobot.android.core.workspace.WorkspaceAccessProvider
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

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
    suspend fun changeModelPreset(name: String)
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

data class ChatUiState(
    val sessionKey: String? = null,
    val chatId: String? = null,
    val messages: List<UiMessage> = emptyList(),
    /** 只保存当前会话内客户端确认发送失败的本地消息 ID，不伪造服务端历史字段。 */
    val failedMessageIds: Set<String> = emptySet(),
    val loading: Boolean = false,
    val loadingOlder: Boolean = false,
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
    val filePreview: FilePreviewPayload? = null,
    val filePreviewLoading: Boolean = false,
    val filePreviewError: String? = null,
)

@Singleton
class DefaultChatRepository @Inject constructor(
    private val api: GatewayApiClient,
    private val transport: NanobotTransport,
    private val limitsProvider: IngressLimitsProvider,
    private val runtimeSnapshotProvider: GatewayRuntimeSnapshotProvider,
    private val workspaceAccessProvider: WorkspaceAccessProvider,
    private val startupCacheStore: StartupCacheStore,
    private val profileProvider: GatewayProfileProvider,
) : ChatRepository {
    /** 旧有纯 Repository 单元测试不关心启动缓存，使用明确的内存空实现保持测试边界聚焦。 */
    internal constructor(
        api: GatewayApiClient,
        transport: NanobotTransport,
        limitsProvider: IngressLimitsProvider,
        runtimeSnapshotProvider: GatewayRuntimeSnapshotProvider,
        workspaceAccessProvider: WorkspaceAccessProvider,
    ) : this(
        api,
        transport,
        limitsProvider,
        runtimeSnapshotProvider,
        workspaceAccessProvider,
        NoOpStartupCacheStore,
        NoProfileProvider,
    ) {
        // 旧 Repository 单元测试从创建后就直接验证 HTTP/Transport 行为；该测试专用构造器显式模拟
        // 已完成 Bootstrap 的历史前置条件。生产 Hilt 构造器仍从未认证状态开始，冷启动不会提前联网。
        networkReady = true
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableState = MutableStateFlow(ChatUiState())
    /**
     * canonical、optimistic、stream fold 与其 StateFlow 投影必须作为一个事务串行修改。
     *
     * Repository 同时接收主线程操作、HTTP 回调和 WebSocket 事件；只依赖 session guard 不能阻止
     * 同一会话内的 read-copy-write 交错。使用一把窄范围 JVM 锁即可建立单写入者，不引入 Actor 框架，
     * 且普通 runBlocking 单元测试不需要安装 Dispatchers.Main。
     */
    private val timelineWriterLock = Any()
    private val canonical = mutableListOf<UiMessage>()
    /** 服务端明确确认已完成的 turn；只有这些 turn 才能安全淘汰同 turn 的流式快照。 */
    private val canonicalCompletedTurnIds = mutableSetOf<String>()
    /**
     * 同一 session/chat 内每次 latest 快照提交都会推进时间线代次。
     * loadOlder 必须携带发起时的代次，避免旧 cursor 响应插入一次较新的 canonical reset。
     */
    private var canonicalLineageGeneration = 0L
    private val deliveredTurns = MutableStateFlow<Set<String>>(emptySet())
    override val confirmedDeliveryTurns: StateFlow<Set<String>> = deliveredTurns.asStateFlow()

    /** 调用者持有时间线锁，保留有限数量的确认，且会话切换时清空。 */
    private fun recordDeliveredTurnsLocked(turns: Collection<String>) {
        if (turns.isNotEmpty()) deliveredTurns.value = (deliveredTurns.value + turns).toList().takeLast(256).toSet()
    }

    private val optimistic = linkedMapOf<String, LocalOutgoingMessage>()
    private val sideChannelTurnIds = mutableSetOf<String>()
    /**
     * WebSocket 同一条拒绝会同时进入 acceptance Deferred、events 和 errors 三条异步链路。
     * 记录已经由 [awaitAcceptance] 转成 FAILED 气泡的 turnId，避免较晚到达的旁路事件再次
     * 写入全局错误，或在用户已经点击重试后用旧状态覆盖新的时间轴。
     */
    private val locallyHandledAcceptanceFailures = linkedSetOf<String>()
    private val streamFold = ChatStreamFold()
    private var modelSettings: SettingsPayload? = null
    private var localModelSelection: LocalModelSelection? = null
    private var activeSessionModelPreset: String? = null
    private var runtimeModelName: String? = null
    private var turnModelName: String? = null
    override val state: StateFlow<ChatUiState> = mutableState.asStateFlow()
    /**
     * 认证生命周期只保护 Composer 目录请求，不取代聊天会话自身的 sessionKey/chatId guard。
     *
     * AppViewModel、logout 清理和 IO 回调可能位于不同线程，因此这里用锁协调 Job 引用与加载结果，
     * 再用原子代次阻止已经无法及时取消的 HTTP 响应写回新账号状态。
     */
    private val authenticatedLifecycleLock = Any()
    private val composerCatalogGeneration = AtomicLong(0L)
    @Volatile
    private var authenticatedSessionEpoch: Long? = null
    private var composerCatalogLoaded = false
    private var composerCatalogJob: Job? = null
    /** 具体 HTTP 协议下沉到 feature 内部数据源，Repository 只保留认证与 UI 写回边界。 */
    private val composerCatalogLoader = ComposerCatalogLoader(api)
    private val sessionLoader = ChatSessionLoader(api)
    private val filePreviewLoader = ChatFilePreviewLoader(api)
    /** 多个 TurnEnd、手动刷新和恢复 dirty 信号可能同时到达；HTTP latest 请求统一串行化。 */
    private val canonicalRefreshMutex = Mutex()
    /**
     * 协调“打开会话”和“认证完成”两个可能来自不同协程的边界。
     *
     * 冷启动时 openSession 会先恢复 Room，onAuthenticated 随后开放网络；若两边各自只读取
     * networkReady 再启动刷新，就可能同时发出两次相同的 latest 请求。两条路径必须在同一把锁下
     * 完成“发布当前会话/开放网络 + 决定由谁刷新”，保证交错顺序无论如何都只有一方负责首轮 HTTP。
     */
    private val networkActivationLock = Any()
    /** Bootstrap 完成前只允许读取本地快照；网络与 Transport 副作用在 onAuthenticated 后才开放。 */
    @Volatile private var networkReady = false
    /** 仅在 timelineWriterLock 内读写，用于跳过与本地 settled 快照相同的远端对象替换。 */
    private var visibleSettledSnapshot: WebUiThreadPayload? = null
    /** 每次切换/清空时间线递增；阻止上一轮 Room 读取在同名会话重新打开后迟到提交。 */
    private var cacheRestoreGeneration = 0L
    /** 当前会话若已有远端 canonical 结果，该代次的迟到 Room 快照不得再覆盖它。 */
    private var remoteCanonicalGeneration: Long? = null

    init {
        scope.launch {
            workspaceAccessProvider.workspaces.collectLatest { payload ->
                // Workspace 数据可能与 openSession、HTTP 回包和 WebSocket 事件并发到达。
                // 必须用原子 update 基于提交时的最新状态计算，禁止旧的 ChatUiState 快照覆盖刚打开的会话。
                mutableState.update { current ->
                    current.copy(
                        workspaces = payload,
                        workspaceScope = if (current.chatId == null) {
                            current.workspaceScope ?: payload?.defaultScope?.normalized()
                        } else {
                            current.workspaceScope
                        },
                    )
                }
            }
        }
        scope.launch { transport.events.collect(::handleEvent) }
        scope.launch { transport.errors.collect(::handleTransportError) }
        scope.launch {
            // Model 的 enabled 状态仍需跟随连接状态更新，但不能把 canonical HTTP 请求放在这个
            // 高频流中；每个 delta 都会更新 lastActivityAt，collectLatest 会因此反复取消请求。
            transport.state.map { it.status }.distinctUntilChanged().collect { publishModelSelection() }
        }
        scope.launch {
            transport.state
                .map(TransportState::toCanonicalRefreshTrigger)
                .distinctUntilChanged()
                .collectLatest { trigger ->
                    // Transport 会在同一进程 logout 后保留 dirty 代次；仅看网络与前台状态会让
                    // 新 profile 在 Bootstrap 前借用旧 dirty 信号发出 HTTP。networkReady 是认证
                    // 生命周期的最终闸门，冷启动本地阶段和 reset 后都必须直接忽略恢复请求。
                    if (!networkReady || !trigger.canRefresh || mutableState.value.sessionKey == null) {
                        return@collectLatest
                    }

                    // active turn 在断线窗口内可能继续运行，而 reconnect attach 不会补发 TurnEnd。
                    // 因此 active 快照只能暂时收敛 UI，不能确认 dirty；保持低频重试直到服务端明确
                    // 返回 settled 快照。相关状态变化会取消本循环，但 lastActivityAt 不再会取消它。
                    while (isCurrentCanonicalRefreshTrigger(trigger)) {
                        val result = refreshCanonical()
                        if (result.applied && result.settled) {
                            transport.acknowledgeCanonicalRefresh(trigger.generation)
                            break
                        }
                        delay(CANONICAL_RECOVERY_RETRY_MS)
                    }
                }
        }
    }

    override fun onAuthenticated(sessionEpoch: Long) {
        val sessionAtActivation = synchronized(networkActivationLock) {
            networkReady = true
            mutableState.value.takeIf { it.sessionKey != null }
        }
        sessionAtActivation?.chatId?.let(transport::attach)
        if (sessionAtActivation != null) scope.launch { refreshCanonical() }
        val generation: Long
        val job: Job
        synchronized(authenticatedLifecycleLock) {
            val sameSession = authenticatedSessionEpoch == sessionEpoch
            if (sameSession && (composerCatalogLoaded || composerCatalogJob?.isActive == true)) return

            // 新账号登录或上一轮目录加载失败时，提升代次并取消旧 Job。即使 OkHttp 仍返回旧响应，
            // refreshComposerCatalogs 内的双重代次检查也会阻止其写入当前 StateFlow。
            authenticatedSessionEpoch = sessionEpoch
            composerCatalogLoaded = false
            composerCatalogJob?.cancel()
            generation = composerCatalogGeneration.incrementAndGet()
            job = scope.launch(start = CoroutineStart.LAZY) {
                var completed = false
                try {
                    completed = refreshComposerCatalogs(sessionEpoch, generation)
                } finally {
                    synchronized(authenticatedLifecycleLock) {
                        if (isCurrentAuthenticatedSession(sessionEpoch, generation)) {
                            composerCatalogLoaded = completed
                            composerCatalogJob = null
                        }
                    }
                }
            }
            composerCatalogJob = job
        }

        // Workspace 自身已经使用 session/refresh 双代次保护写回；这里只负责把首次认证刷新
        // 从 Repository 构造阶段迁移到明确的 Ready 边界，避免无 Token 请求。
        scope.launch { workspaceAccessProvider.refresh() }
        job.start()
    }

    override fun reset() {
        // 退出登录时必须同时清理服务端会话标识、规范化消息和所有乐观消息，
        // 同时淘汰所有在途文件预览响应，避免旧账号内容回写到新登录会话。
        filePreviewLoader.invalidate()
        // 与 openSession/onAuthenticated 使用同一同步边界，保证 reset 一旦关闭网络门禁，
        // 并发中的会话打开不会基于旧的 true 决定启动远端刷新。
        synchronized(networkActivationLock) {
            networkReady = false
        }
        synchronized(authenticatedLifecycleLock) {
            authenticatedSessionEpoch = null
            composerCatalogLoaded = false
            composerCatalogGeneration.incrementAndGet()
            composerCatalogJob?.cancel()
            composerCatalogJob = null
        }
        // 否则下一次登录可能短暂复用上一个账号的聊天内容。
        activeSessionModelPreset = null
        localModelSelection = null
        runtimeModelName = null
        turnModelName = null
        modelSettings = null
        synchronized(timelineWriterLock) {
            clearTimelineLocked()
            mutableState.value = ChatUiState()
        }
    }

    override fun startNewTopic(workspaceScope: WorkspaceScope?) {
        filePreviewLoader.invalidate()
        val catalogs = mutableState.value
        activeSessionModelPreset = null
        turnModelName = null
        synchronized(timelineWriterLock) {
            clearTimelineLocked()
            mutableState.value = ChatUiState(
                limits = limitsProvider.currentIngressLimits(),
                slashCommands = catalogs.slashCommands,
                skills = catalogs.skills,
                cliApps = catalogs.cliApps,
                mcpPresets = catalogs.mcpPresets,
                workspaces = catalogs.workspaces,
                workspaceScope = (workspaceScope ?: catalogs.workspaces?.defaultScope)?.normalized(),
                model = buildModelSelection(scopeKey = NEW_TOPIC_MODEL_SCOPE),
            )
        }
    }

    override fun openSession(sessionKey: String, chatId: String, workspaceScope: WorkspaceScope?, modelPreset: String?) {
        openSessionIfCurrent(sessionKey, chatId, workspaceScope, modelPreset)
    }

    private fun openSessionIfCurrent(
        sessionKey: String,
        chatId: String,
        workspaceScope: WorkspaceScope?,
        modelPreset: String?,
        expectedGeneration: Long? = null,
    ): Boolean {
        val expectedCacheRestoreGeneration: Long
        val shouldRefreshAfterRestore: Boolean
        synchronized(networkActivationLock) {
            synchronized(timelineWriterLock) {
                // 在发布选择的同一把锁内检查打开代次，避免 A → B → A 接受了 A 的迟到回执。
                if (expectedGeneration != null && cacheRestoreGeneration != expectedGeneration) return false
                filePreviewLoader.invalidate()
                val current = mutableState.value
                activeSessionModelPreset = modelPreset
                if (current.matchesSession(sessionKey, chatId)) {
                    current.syncReopenedWorkspaceScope(workspaceScope).let { updated ->
                        if (updated !== current) mutableState.value = updated
                    }
                    publishModelSelection()
                    return true
                }
                turnModelName = null
                clearTimelineLocked()
                expectedCacheRestoreGeneration = cacheRestoreGeneration
                mutableState.value = ChatUiState(
                    sessionKey = sessionKey,
                    chatId = chatId,
                    loading = true,
                    limits = limitsProvider.currentIngressLimits(),
                    slashCommands = current.slashCommands,
                    skills = current.skills,
                    cliApps = current.cliApps,
                    mcpPresets = current.mcpPresets,
                    workspaces = current.workspaces,
                    workspaceScope = workspaceScope?.normalized() ?: current.workspaces?.defaultScope?.normalized(),
                    model = buildModelSelection(scopeKey = sessionKey),
                )
            }
            // 若认证先完成，openSession 负责在 Room 恢复后刷新；若认证后完成，则由
            // onAuthenticated 负责。该决定与会话发布共享 networkActivationLock，禁止双请求或漏请求。
            shouldRefreshAfterRestore = networkReady
        }
        if (shouldRefreshAfterRestore) transport.attach(chatId)
        scope.launch {
            restoreCachedThread(sessionKey, chatId, expectedCacheRestoreGeneration)
            if (shouldRefreshAfterRestore && mutableState.value.matchesSession(sessionKey, chatId)) {
                refreshCanonical(expectedChatId = chatId, expectedGeneration = expectedCacheRestoreGeneration)
            }
        }
        return true
    }

    /** 本地 settled 快照只负责首屏时间线，不恢复发送中、停止中或 WebSocket 临时 fold。 */
    private suspend fun restoreCachedThread(
        sessionKey: String,
        chatId: String,
        expectedCacheRestoreGeneration: Long,
    ) {
        val profileId = profileProvider.currentProfileId() ?: return
        val stored = runCatching { startupCacheStore.loadChatThread(profileId, sessionKey) }.getOrNull() ?: return
        if (stored.chatId != chatId || profileProvider.currentProfileId() != profileId) return
        synchronized(timelineWriterLock) {
            // profile 也必须在时间线写锁内再次核对。旧账号与新账号可能恰好复用同一个
            // sessionKey/chatId，仅检查会话标识会把旧 Room 正文写进新账号的空时间线。
            if (
                !mutableState.value.matchesSession(sessionKey, chatId) ||
                profileProvider.currentProfileId() != profileId ||
                cacheRestoreGeneration != expectedCacheRestoreGeneration ||
                remoteCanonicalGeneration == expectedCacheRestoreGeneration ||
                canonical.isNotEmpty()
            ) return
            val payload = normalizeSettledThread(stored.payload)
            visibleSettledSnapshot = payload
            canonicalLineageGeneration += 1L
            canonical.clear()
            canonical.addAll(payload.messages)
            canonicalCompletedTurnIds.clear()
            canonicalCompletedTurnIds.addAll(payload.completedTurnIds.orEmpty())
            publishLocked(
                loading = false,
                loadingOlder = false,
                hasMore = payload.page?.hasMoreBefore == true,
                before = payload.page?.beforeCursor,
                activeTurnId = null,
                userMessageOffset = payload.page?.userMessageOffset ?: 0,
            )
        }
    }

    override suspend fun newChat(workspaceScope: WorkspaceScope?): String {
        val (generation, normalizedScope) = synchronized(timelineWriterLock) {
            cacheRestoreGeneration to (workspaceScope ?: mutableState.value.workspaceScope)?.normalized()
        }
        val chatId = transport.newChat(normalizedScope)
        val key = "websocket:$chatId"
        // 即使当前又回到同一个会话键，新打开的一代也不能被迟到的创建结果切走。
        check(openSessionIfCurrent(key, chatId, normalizedScope, modelPreset = null, expectedGeneration = generation)) {
            "session_changed"
        }
        return key
    }

    override suspend fun browseWorkspaceDirectories(path: String, query: String): WorkspaceDirectories =
        // 目录由 Gateway 枚举，客户端不解释服务器文件系统。
        api.read(GatewayRead.WORKSPACE_DIRECTORIES, mapOf("path" to path, "q" to query.takeIf(String::isNotBlank)))

    override suspend fun resolveWorkspaceDirectory(path: String): WorkspaceDirectory {
        // 解析操作可能记入服务端最近工作区，沿用有请求 ID 且断线不重放的 WebUI 命令。
        val result = api.mutate<kotlinx.serialization.json.JsonElement>(
            GatewayMutation.WORKSPACE_RESOLVE_PROJECT,
            mapOf("path" to path),
        ).jsonObject
        return WorkspaceDirectory(
            path = result.getValue("path").jsonPrimitive.content,
            name = result.getValue("name").jsonPrimitive.content,
        )
    }

    override fun setWorkspaceScope(workspaceScope: WorkspaceScope) {
        val current = mutableState.value
        if (current.activeTurnId != null) return
        val normalizedScope = workspaceScope.normalized()
        val chatId = current.chatId
        if (chatId == null) {
            mutableState.value = current.copy(workspaceScope = normalizedScope, error = null)
        } else {
            transport.setWorkspaceScope(chatId, normalizedScope)
        }
    }

    override suspend fun changeModelPreset(name: String) {
        val preset = name.trim()
        if (preset.isEmpty() || preset == mutableState.value.model.activePreset) return
        val previous = localModelSelection
        val scopeKey = mutableState.value.sessionKey ?: NEW_TOPIC_MODEL_SCOPE
        localModelSelection = LocalModelSelection(scopeKey, preset)
        publishModelSelection(pendingPreset = preset, error = null)
        try {
            mutableState.value.chatId?.let { chatId ->
                transport.sendSystemCommand(chatId, "/model $preset", timeoutMs = 5_000)
            }
            publishModelSelection(pendingPreset = null, error = null)
        } catch (error: CancellationException) {
            localModelSelection = previous
            publishModelSelection(pendingPreset = null, error = null)
            throw error
        } catch (error: Exception) {
            localModelSelection = previous
            publishModelSelection(
                pendingPreset = null,
                error = error.message ?: "model_preset_change_failed",
            )
            throw error
        }
    }
    override fun refresh() {
        // 手动刷新也绑定用户点击时的打开代次，排队期间切会话后不再发起旧请求。
        val generation = synchronized(timelineWriterLock) { cacheRestoreGeneration }
        scope.launch { refreshCanonical(expectedGeneration = generation) }
    }

    override fun loadOlder() {
        val request = synchronized(timelineWriterLock) {
            val current = mutableState.value
            val sessionKey = current.sessionKey ?: return@synchronized null
            val beforeCursor = current.beforeCursor
            if (current.loadingOlder || !current.hasMoreBefore || beforeCursor == null) return@synchronized null

            // loadingOlder 与 lineage 必须在同一把时间线锁内捕获。否则 latest refresh 可能在
            // “读 cursor”和“标记加载中”之间提交新快照，使请求从一开始就属于错误边界。
            mutableState.value = current.copy(loadingOlder = true)
            OlderPageRequest(
                sessionKey = sessionKey,
                chatId = current.chatId,
                beforeCursor = beforeCursor,
                lineageGeneration = canonicalLineageGeneration,
            )
        } ?: return
        scope.launch {
            try {
                val page = sessionLoader.loadThread(request.sessionKey, before = request.beforeCursor, latest = false)
                if (page == null) {
                    synchronized(timelineWriterLock) {
                        if (isCurrentOlderPageRequestLocked(request)) {
                            mutableState.value = mutableState.value.copy(loadingOlder = false)
                        }
                    }
                    return@launch
                }
                synchronized(timelineWriterLock) {
                    // 除完整会话身份外还必须核对 latest lineage。同一会话在锁屏恢复后可能已经
                    // 提交了新窗口，旧 cursor 响应此时只能丢弃，不能污染新窗口的分页边界。
                    if (!isCurrentOlderPageRequestLocked(request)) return@synchronized
                    val merged = prependOlderMessages(canonical, page.messages)
                    canonical.clear()
                    canonical.addAll(merged)
                    val completedTurns = page.completedTurnIds.orEmpty().toSet()
                    canonicalCompletedTurnIds.addAll(completedTurns)
                    streamFold.markCompletedTurns(completedTurns)
                    publishLocked(
                        loadingOlder = false,
                        hasMore = page.page?.hasMoreBefore == true,
                        before = page.page?.beforeCursor,
                        userMessageOffset = page.page?.userMessageOffset ?: 0,
                    )
                }
            } catch (error: CancellationException) {
                synchronized(timelineWriterLock) {
                    if (isCurrentOlderPageRequestLocked(request)) {
                        mutableState.value = mutableState.value.copy(loadingOlder = false)
                    }
                }
                throw error
            } catch (error: Exception) {
                synchronized(timelineWriterLock) {
                    if (isCurrentOlderPageRequestLocked(request)) {
                        mutableState.value = mutableState.value.copy(
                            loadingOlder = false,
                            error = error.message ?: "thread_load_older_failed",
                        )
                    }
                }
            }
        }
    }

    override suspend fun send(
        text: String,
        media: List<OutboundMedia>,
        quotedContext: String?,
        options: ChatSendOptions,
    ): ChatSendOutcome {
        val guard = options.sessionGuard
        if (guard != null) {
            if (guard.chatId == null) {
                // 新主题尚未创建远程 chat 时，切换到任何已有会话都应使原 prompt 失效。
                check(mutableState.value.sessionKey == null && mutableState.value.chatId == null) {
                    "session_changed"
                }
                val createdKey = newChat(options.workspaceScope)
                check(mutableState.value.sessionKey == createdKey) { "session_changed" }
            } else {
                check(
                    mutableState.value.sessionKey == guard.sessionKey &&
                        mutableState.value.chatId == guard.chatId,
                ) { "session_changed" }
            }
        } else if (mutableState.value.chatId == null) {
            newChat(options.workspaceScope)
        }
        val pending = try {
            enqueueMessage(text, media, quotedContext, options) ?: error("message_empty")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (options.persistedTurnId != null) {
                // 入队前失败，包括上传、活动回合复核与连接守卫，都没有写出聊天帧。
                return ChatSendOutcome.NotAccepted(error.message ?: "message_send_failed")
            }
            throw error
        }
        return awaitAcceptance(pending)
    }

    override suspend fun retry(messageId: String): ChatSendOutcome {
        check(mutableState.value.activeTurnId == null) { "turn_active" }
        val failedEntry = synchronized(timelineWriterLock) {
            val entry = optimistic.entries.firstOrNull { (_, outgoing) ->
                outgoing.message.id == messageId && outgoing.deliveryState == LocalDeliveryState.FAILED
            } ?: error("message_not_found")
            check(
                entry.value.sessionKey == mutableState.value.sessionKey &&
                    entry.value.chatId == mutableState.value.chatId,
            ) { "session_changed" }
            // transport 会为重试生成新的 turnId。先移除旧 FAILED 气泡，新的 optimistic 消息立即接管；
            // 若连 sendMessage 都未能创建请求，则恢复旧记录，避免用户失去唯一可重试副本。
            optimistic.remove(entry.key)
            entry.key to entry.value
        }
        val failed = failedEntry.second
        val pending =
            try {
                enqueueMessage(
                    rawText = failed.rawText,
                    media = failed.media,
                    quotedContext = failed.quotedContext,
                    options =
                        failed.options.copy(
                            retainFailureInTimeline = true,
                            sessionGuard =
                                ChatSessionGuard(
                                    sessionKey = mutableState.value.sessionKey,
                                    chatId = mutableState.value.chatId,
                                ),
                        ),
                ) ?: error("message_empty")
            } catch (error: CancellationException) {
                // 调用方取消不代表服务端拒绝。恢复原 FAILED 记录并继续传播取消，避免把协程
                // 生命周期事件误报成新的发送失败，也不吞掉结构化并发的取消信号。
                synchronized(timelineWriterLock) {
                    optimistic[failedEntry.first] = failed
                    publishLocked()
                }
                throw error
            } catch (error: Exception) {
                synchronized(timelineWriterLock) {
                    optimistic[failedEntry.first] = failed
                    publishLocked()
                }
                throw error
            }
        return awaitAcceptance(pending)
    }

    override suspend fun fork(beforeUserIndex: Int, title: String?): String {
        val source = mutableState.value
        val chatId = source.chatId ?: error("chat_not_connected")
        val forkedChatId = transport.forkChat(chatId, beforeUserIndex, title)
        val key = "websocket:$forkedChatId"
        if (mutableState.value.sessionKey == source.sessionKey && mutableState.value.chatId == chatId) {
            openSession(key, forkedChatId, source.workspaceScope)
        }
        return key
    }

    private suspend fun enqueueMessage(
        rawText: String,
        media: List<OutboundMedia>,
        quotedContext: String?,
        options: ChatSendOptions = ChatSendOptions(),
    ): PendingLocalSend? {
        val normalizedQuote = normalizeQuotedContext(quotedContext)
        val value = formatQuotedUserMessage(rawText, normalizedQuote)
        if (value.isEmpty() && media.isEmpty()) return null
        // 上传期间允许 HTTP 挂起，但上传前后必须仍是同一会话代次。
        val (originalGeneration, sessionKey) = synchronized(timelineWriterLock) {
            val current = mutableState.value
            options.sessionGuard?.takeIf { it.chatId != null }?.let {
                check(current.matchesSession(it.sessionKey, it.chatId)) { "session_changed" }
            }
            cacheRestoreGeneration to current.sessionKey
        }
        val uploaded = transport.uploadMedia(media)
        val directTurnId = options.recordDirectDelivery?.let { record ->
            UUID.randomUUID().toString().also { id -> record(requireNotNull(sessionKey), id) }
        }
        return synchronized(timelineWriterLock) {
            val current = mutableState.value
            val chatId = current.chatId ?: return@synchronized null
            check(cacheRestoreGeneration == originalGeneration) { "session_changed" }
            // 使用与时间线相同的锁复核目标及前台连接，防止认领落盘后切会话或进入后台。
            if (options.persistedTurnId != null) {
                val connection = transport.state.value
                check(options.sessionGuard == ChatSessionGuard(current.sessionKey, chatId)) { "session_changed" }
                check(connection.appForeground && connection.status == TransportStatus.OPEN) { "queue_not_connected" }
                // 普通队首要求空闲；补充消息必须仍对应上传开始时的那个活动回合。
                check(current.activeTurnId == options.expectedActiveTurnId &&
                    options.continueActiveTurn == (options.expectedActiveTurnId != null)) { "queue_turn_changed" }
            }
            val limits = limitsProvider.currentIngressLimits()
            limits?.message?.maxTextBytes?.let {
                require(value.toByteArray(Charsets.UTF_8).size <= it) { "message_text_too_large" }
            }
            limits?.attachments?.let {
                require(media.size <= it.maxCount) { "attachment_count_exceeded" }
            }
            val explicitPayloads = options.capabilityPayloadsResolved
            val capabilityPayloads = if (explicitPayloads) {
                CapabilityMentionPayloads(options.cliApps, options.mcpPresets)
            } else {
                activeCapabilityMentionPayloads(
                    value = rawText,
                    cliApps = current.cliApps,
                    mcpPresets = current.mcpPresets,
                )
            }
            // sendMessage 只构造并排队 WebSocket 帧，不执行阻塞 I/O；放在写锁内可以保证
            // 捕获的会话身份、本地 optimistic 记录和 transport 请求属于同一个原子入口。
            val result = transport.sendMessage(
                chatId = chatId,
                content = value,
                media = uploaded,
                cliApps = capabilityPayloads.cliApps,
                mcpPresets = capabilityPayloads.mcpPresets,
                quotedContext = normalizedQuote.takeIf(String::isNotEmpty),
                workspaceScope = (options.workspaceScope ?: current.workspaceScope)?.normalized(),
                startsNewRun = !options.sideChannel && !options.continueActiveTurn,
                persistedTurnId = options.persistedTurnId,
                directTurnId = directTurnId,
            )
            val local = UiMessage(
            id = "local:${result.turnId}",
            role = "user",
            content = value,
            createdAt = System.currentTimeMillis(),
            turnId = result.turnId,
            turnPhase = "user",
            media =
                media.map { outbound ->
                    UiMediaAttachment(
                        kind =
                            inferTimelineMediaKind(
                                url = outbound.dataUrl,
                                name = outbound.name,
                            ),
                        url = outbound.dataUrl,
                        name = outbound.name,
                    )
                }.ifEmpty { null },
        )
            optimistic[result.turnId] =
                LocalOutgoingMessage(
                sessionKey = current.sessionKey,
                chatId = chatId,
                message = local,
                rawText = rawText,
                media = media,
                quotedContext = normalizedQuote.takeIf(String::isNotEmpty),
                options = options,
                )
            if (options.sideChannel) sideChannelTurnIds += result.turnId
            mutableState.value = current.copy(
            sendingTurnIds = current.sendingTurnIds + result.turnId,
            activeTurnId = if (options.sideChannel || options.continueActiveTurn) {
                current.activeTurnId
            } else {
                result.turnId
            },
            error = null,
            )
            publishLocked()
            PendingLocalSend(
                result = result,
                chatId = chatId,
                generation = cacheRestoreGeneration,
                queued = options.persistedTurnId != null,
            )
        }
    }

    /**
     * acceptance 是“服务端已经接管该消息”的边界。只有越过该边界才把本地消息视为正常发送；
     * acceptance 失败时是否保留 FAILED 气泡由调用方决定；Composer 直发关闭气泡并保留原 Draft。
     */
    private suspend fun awaitAcceptance(pending: PendingLocalSend): ChatSendOutcome {
        val result = pending.result
        return try {
            result.accepted.await()
            mutableState.update { current ->
                current.copy(sendingTurnIds = current.sendingTurnIds - result.turnId)
            }
            ChatSendOutcome.Accepted
        } catch (error: CancellationException) {
            // 等待者被取消时，WebSocket 请求可能仍在服务端处理中。这里不能擅自把消息标记为
            // FAILED；后续 acceptance/turn 事件仍由 Repository 的事件收集器继续归并。
            throw error
        } catch (error: MessageDeliveryUnknownException) {
            // 队列的持久化认领有独立的恢复核对。直发先等连接恢复并查询原 turn，期间不重新发帧。
            val confirmed = !pending.queued && withTimeoutOrNull(8_000) {
                transport.state.first { it.status == TransportStatus.OPEN }
                val refresh = refreshCanonical(expectedChatId = pending.chatId, expectedGeneration = pending.generation)
                synchronized(timelineWriterLock) {
                    cacheRestoreGeneration == pending.generation &&
                        (result.turnId in deliveredTurns.value ||
                            (refresh == CanonicalRefreshResult.AppliedActive && mutableState.value.activeTurnId == result.turnId) ||
                            result.turnId in canonicalCompletedTurnIds ||
                            canonical.any { it.role == "user" && it.turnId == result.turnId })
                }
            } == true
            synchronized(timelineWriterLock) {
                if (cacheRestoreGeneration == pending.generation) {
                    optimistic.remove(result.turnId)
                    sideChannelTurnIds.remove(result.turnId)
                    val current = mutableState.value
                    mutableState.value = current.copy(
                        sendingTurnIds = current.sendingTurnIds - result.turnId,
                        // 没有规范确认时，释放本地预占的回合，后续真实事件仍可恢复它。
                        activeTurnId = current.activeTurnId.takeUnless {
                            !confirmed && it == result.turnId
                        },
                    )
                    publishLocked()
                }
            }
            if (confirmed) ChatSendOutcome.Accepted else ChatSendOutcome.DeliveryUnconfirmed(result.turnId)
        } catch (error: Exception) {
            val reason = error.message ?: "message_send_failed"
            val failedMessageId = synchronized(timelineWriterLock) {
                if (cacheRestoreGeneration != pending.generation) return@synchronized null
                val outgoing = optimistic[result.turnId]
                rememberHandledAcceptanceFailureLocked(result.turnId)
                val retainFailure = outgoing?.options?.retainFailureInTimeline == true
                if (outgoing != null && retainFailure) {
                    optimistic[result.turnId] = outgoing.copy(deliveryState = LocalDeliveryState.FAILED)
                } else {
                    optimistic.remove(result.turnId)
                }
                sideChannelTurnIds.remove(result.turnId)
                val current = mutableState.value
                mutableState.value = current.copy(
                    sendingTurnIds = current.sendingTurnIds - result.turnId,
                    activeTurnId = current.activeTurnId.takeUnless { it == result.turnId },
                    // 队列用自己的失败提示；写入时间线错误会禁用「立即发送」并阻塞手工重试。
                    error = when {
                        pending.queued -> current.error
                        retainFailure -> null
                        else -> reason
                    },
                )
                publishLocked()
                outgoing?.message?.id?.takeIf { retainFailure }
            }
            when {
                pending.queued -> ChatSendOutcome.NotAccepted(reason)
                failedMessageId != null -> ChatSendOutcome.FailedRetained(failedMessageId, reason)
                else -> throw error
            }
        }
    }
    override fun captureStopRequest(): StopTurnRequest? = synchronized(timelineWriterLock) {
        val current = mutableState.value
        StopTurnRequest(
            sessionKey = current.sessionKey,
            chatId = current.chatId ?: return null,
            turnId = current.activeTurnId ?: return null,
            connectionGeneration = transport.openConnectionGeneration() ?: return null,
            sessionGeneration = cacheRestoreGeneration,
        )
    }

    override fun stop(request: StopTurnRequest): Boolean {
        synchronized(timelineWriterLock) {
            val current = mutableState.value
            if (cacheRestoreGeneration != request.sessionGeneration ||
                !current.matchesSession(request.sessionKey, request.chatId) ||
                current.activeTurnId != request.turnId ||
                transport.openConnectionGeneration() != request.connectionGeneration ||
                current.stoppingTurnId == request.turnId
            ) return false
            // 立即折叠流式状态，服务端终态确认前仍保留原活动回合。
            mutableState.value = current.copy(stoppingTurnId = request.turnId, error = null)
            streamFold.finishTurnLocally(request.turnId)
            publishLocked()
        }
        scope.launch {
            try {
                // 调度后原回合可能已结束；当前选择与回合均需仍匹配才发送停止请求。
                val stillActive = synchronized(timelineWriterLock) {
                    cacheRestoreGeneration == request.sessionGeneration && mutableState.value.activeTurnId == request.turnId
                }
                if (!stillActive) {
                    clearStoppingRequest(request)
                    return@launch
                }
                transport.stopTurn(request.chatId, request.connectionGeneration)
                // 命令被 Gateway 接受不代表原 turn 已经结束。pending 保持到对应 turn_end 或
                // canonical 快照确认 activeTurnId 消失，避免确认窗口内再次点击产生重复取消消息。
            } catch (error: CancellationException) {
                clearStoppingRequest(request)
                throw error
            } catch (error: Exception) {
                // 存在请求已执行但回包丢失的窗口。只读核对原会话，不能重新发送 /stop。
                if (transport.state.value.status == TransportStatus.OPEN) {
                    refreshCanonical(request.chatId, request.sessionGeneration, afterRealtimeEvent = true)
                }
                synchronized(timelineWriterLock) {
                    val current = mutableState.value
                    if (cacheRestoreGeneration == request.sessionGeneration &&
                        current.sessionKey == request.sessionKey &&
                        current.chatId == request.chatId &&
                        current.stoppingTurnId == request.turnId
                    ) {
                        mutableState.value = current.copy(
                            stoppingTurnId = null,
                            error = if (current.activeTurnId == request.turnId) error.message ?: "stop_turn_failed" else null,
                        )
                        // Stop 发送失败后 activeTurnId 仍是服务端活动事实。清掉 stopping 并重新发布，
                        // Mapper 会据此恢复 loading；不能让一次失败的本地视觉收尾永久冻结运行态。
                        publishLocked()
                    }
                }
            }
        }
        return true
    }

    /** 仅允许原停止请求清理自己的 pending，避免切换会话后迟到失败回调覆盖新会话状态。 */
    private fun clearStoppingRequest(request: StopTurnRequest) {
        synchronized(timelineWriterLock) {
            val current = mutableState.value
            if (cacheRestoreGeneration == request.sessionGeneration &&
                current.matchesSession(request.sessionKey, request.chatId) &&
                current.stoppingTurnId == request.turnId
            ) {
                mutableState.value = current.copy(stoppingTurnId = null)
                publishLocked()
            }
        }
    }

    override fun currentTranscriptionSettings() = modelSettings?.transcription

    override suspend fun transcribeAudio(dataUrl: String, durationMs: Long): String =
        transport.transcribeAudio(dataUrl, durationMs)

    override suspend fun loadSessionAutomations(sessionKey: String): List<SessionAutomationJob> =
        sessionLoader.loadAutomations(sessionKey)

    override fun loadFilePreview(path: String) {
        val requestSessionKey = mutableState.value.sessionKey
        if (requestSessionKey.isNullOrBlank()) {
            mutableState.value = mutableState.value.copy(
                filePreview = null,
                filePreviewLoading = false,
                filePreviewError = "chat_session_required",
            )
            return
        }

        // 捕获请求发起时的完整身份和代次。用户切换会话、重新打开同一会话，
        // 或在同一会话中点击另一个文件后，迟到的旧响应都不能回写当前预览。
        val requestGeneration = filePreviewLoader.beginRequest()
        mutableState.update { current ->
            current.copy(
                filePreview = null,
                filePreviewLoading = true,
                filePreviewError = null,
            )
        }
        scope.launch {
            try {
                val preview = filePreviewLoader.load(requestSessionKey, path)
                if (filePreviewLoader.isCurrent(requestGeneration) && mutableState.value.sessionKey == requestSessionKey) {
                    mutableState.update { current ->
                        current.copy(
                            filePreview = preview,
                            filePreviewLoading = false,
                            filePreviewError = null,
                        )
                    }
                }
            } catch (error: CancellationException) {
                // Repository scope 被取消时必须传播取消，不能把它伪装成文件预览失败。
                throw error
            } catch (error: Exception) {
                if (filePreviewLoader.isCurrent(requestGeneration) && mutableState.value.sessionKey == requestSessionKey) {
                    mutableState.update { current ->
                        current.copy(
                            filePreview = null,
                            filePreviewLoading = false,
                            filePreviewError = error.message ?: "file_preview_failed",
                        )
                    }
                }
            }
        }
    }

    override fun clearFilePreview() {
        filePreviewLoader.invalidate()
        // 清理预览只负责三个预览字段，使用原子更新避免与会话加载结果互相覆盖。
        mutableState.update { current ->
            current.copy(
                filePreview = null,
                filePreviewLoading = false,
                filePreviewError = null,
            )
        }
    }

    /** 媒体 URL 解析委托给共享网络客户端，确保与当前登录会话实际 baseUrl 保持一致。 */
    override fun resolveMediaUrl(url: String): String = api.resolveUrl(url)

    override fun clearError() {
        mutableState.value = mutableState.value.copy(
            error = null,
            model = mutableState.value.model.copy(error = null),
        )
    }

    private fun buildModelSelection(
        scopeKey: String = mutableState.value.sessionKey ?: NEW_TOPIC_MODEL_SCOPE,
        pendingPreset: String? = mutableState.value.model.pendingPreset,
        error: String? = mutableState.value.model.error,
    ): ChatModelSelection {
        val settings = modelSettings
        val presets = orderedModelPresets(
            presets = settings?.modelPresets.orEmpty(),
            callOrder = settings?.modelCallOrder.orEmpty(),
        )
        val activePreset = resolveActiveModelPreset(
            scopeKey = scopeKey,
            localSelection = localModelSelection,
            sessionModelPreset = activeSessionModelPreset,
            settingsModelPreset = settings?.agent?.modelPreset,
        )
        return ChatModelSelection(
            activePreset = activePreset,
            displayLabel = resolveModelDisplayLabel(
                activePreset = activePreset,
                presets = presets,
                turnModelName = turnModelName,
                runtimeModelName = runtimeModelName,
                bootstrapModelName = runtimeSnapshotProvider.currentRuntimeSnapshot()?.modelName,
            ),
            presets = presets,
            pendingPreset = pendingPreset,
            error = error,
            enabled = transport.state.value.status == TransportStatus.OPEN,
        )
    }

    private fun publishModelSelection(
        pendingPreset: String? = mutableState.value.model.pendingPreset,
        error: String? = mutableState.value.model.error,
    ) {
        // Transport 状态由后台线程持续发布；模型投影计算期间 openSession 可能已经替换整个会话状态。
        // MutableStateFlow.update 会在 CAS 冲突时基于最新会话重算，只更新 model 字段，不回灌旧 sessionKey/chatId。
        mutableState.update { current ->
            current.copy(
                model = buildModelSelection(
                    scopeKey = current.sessionKey ?: NEW_TOPIC_MODEL_SCOPE,
                    pendingPreset = pendingPreset,
                    error = error,
                ),
            )
        }
    }

    override val queueConnectionGeneration: Flow<Long?> =
        transport.state.map { connection ->
            connection.canonicalRefreshGeneration.takeIf {
                connection.appForeground && connection.status == TransportStatus.OPEN
            }
        }.distinctUntilChanged()

    override suspend fun wasDirectDeliveryAccepted(sessionKey: String, turnId: String): Boolean {
        if (!networkReady) return false
        // 读取回执绑定的会话，首轮发送的旧草稿可能仍保存在新主题键。
        val thread = sessionLoader.loadThread(sessionKey, before = null, latest = true) ?: return false
        return thread.completedTurnIds.orEmpty().contains(turnId) ||
            thread.messages.any { it.role == "user" && it.turnId == turnId }
    }

    /** 只信任本轮成功读取的远端历史，禁止缓存或断线后的本地 idle 触发出队。 */
    override suspend fun inspectQueue(guard: ChatSessionGuard, id: String): QueueInspection {
        val connection = transport.state.value
        if (connection.status != TransportStatus.OPEN || !connection.appForeground) return QueueInspection.Unavailable
        val generation = synchronized(timelineWriterLock) {
            if (!mutableState.value.matchesSession(guard.sessionKey, guard.chatId)) {
                return QueueInspection.Unavailable
            }
            cacheRestoreGeneration
        }
        val result = refreshCanonical(expectedChatId = guard.chatId, expectedGeneration = generation)
        return synchronized(timelineWriterLock) {
            val current = mutableState.value
            val latest = transport.state.value
            if (cacheRestoreGeneration != generation ||
                current.sessionKey != guard.sessionKey || current.chatId != guard.chatId ||
                latest.status != TransportStatus.OPEN || !latest.appForeground ||
                latest.canonicalRefreshGeneration != connection.canonicalRefreshGeneration ||
                (result != CanonicalRefreshResult.AppliedSettled && result != CanonicalRefreshResult.AppliedActive)
            ) QueueInspection.Unavailable
            else if (id in canonicalCompletedTurnIds || canonical.any { it.role == "user" && it.turnId == id }) QueueInspection.Accepted
            else if (result == CanonicalRefreshResult.AppliedActive || current.activeTurnId != null) QueueInspection.Active
            else if (visibleSettledSnapshot != null && current.sendingTurnIds.isEmpty()) QueueInspection.Idle
            else QueueInspection.Unavailable
        }
    }

    private data class InFlightRefresh(
        val generation: Long,
        val connectionGeneration: Long,
        val result: Deferred<CanonicalRefreshResult>,
    )

    // 同会话的同时刷新共用网络请求。任务归 Repository 所有，某个等候者取消不影响其他等候者。
    private var inFlightRefresh: InFlightRefresh? = null

    private suspend fun refreshCanonical(
        expectedChatId: String? = null,
        expectedGeneration: Long? = null,
        afterRealtimeEvent: Boolean = false,
    ): CanonicalRefreshResult {
        val result = synchronized(timelineWriterLock) {
            val current = mutableState.value
            if (current.sessionKey == null ||
                (expectedChatId != null && current.chatId != expectedChatId) ||
                (expectedGeneration != null && cacheRestoreGeneration != expectedGeneration)
            ) return CanonicalRefreshResult.Ignored
            val generation = cacheRestoreGeneration
            val connectionGeneration = transport.state.value.canonicalRefreshGeneration
            // 终态/元数据事件到达前发出的请求可能只有旧快照，不能被该事件的补读复用。
            inFlightRefresh?.takeIf {
                !afterRealtimeEvent && it.generation == generation &&
                    it.connectionGeneration == connectionGeneration && !it.result.isCompleted
            }?.result
                ?: scope.async(start = CoroutineStart.LAZY) {
                    fetchCanonical(current.chatId, generation)
                }.also { task ->
                    inFlightRefresh = InFlightRefresh(generation, connectionGeneration, task)
                    task.invokeOnCompletion {
                        synchronized(timelineWriterLock) {
                            if (inFlightRefresh?.result === task) inFlightRefresh = null
                        }
                    }
                }
        }
        return result.await()
    }

    private suspend fun fetchCanonical(
        expectedChatId: String?,
        expectedGeneration: Long,
    ): CanonicalRefreshResult = canonicalRefreshMutex.withLock {
        // 请求身份和打开代次必须在同一时间线锁内采集；A → B → A 后标识可能完全相同。
        val request = synchronized(timelineWriterLock) {
            val current = mutableState.value
            val key = current.sessionKey ?: return@withLock CanonicalRefreshResult.Ignored
            if ((expectedChatId != null && current.chatId != expectedChatId) ||
                cacheRestoreGeneration != expectedGeneration
            ) return@withLock CanonicalRefreshResult.Ignored
            CanonicalRequest(key, current.chatId, profileProvider.currentProfileId(), cacheRestoreGeneration)
        }
        val (session, chatId, requestProfileId, requestCacheRestoreGeneration) = request
        try {
            val payload = sessionLoader.loadThread(session, before = null, latest = true, generation = requestCacheRestoreGeneration)
            // 会话在请求期间切换时，旧响应既不能写回，也不能被恢复协调器当成成功确认。
            if (!isCurrentCanonicalRequest(request)) {
                return@withLock CanonicalRefreshResult.Ignored
            }
            if (payload == null) {
                var applied = false
                synchronized(timelineWriterLock) {
                    if (isCurrentCanonicalRequest(request)) {
                        remoteCanonicalGeneration = requestCacheRestoreGeneration
                        canonicalLineageGeneration += 1L
                        canonical.clear()
                        canonicalCompletedTurnIds.clear()
                        visibleSettledSnapshot = null
                        publishLocked(
                            loading = false,
                            loadingOlder = false,
                            hasMore = false,
                            before = null,
                            activeTurnId = null,
                            userMessageOffset = 0,
                        )
                        applied = true
                    }
                }
                if (
                    applied &&
                    requestProfileId != null &&
                    profileProvider.currentProfileId() == requestProfileId &&
                    isCurrentCanonicalRequest(request)
                ) {
                    runCatching { startupCacheStore.deleteChatThread(requestProfileId, session) }
                    // 删除缓存失败不影响“远端明确不存在”的当前 UI；下次联网仍会再次收敛。
                }
                return@withLock if (applied) {
                    CanonicalRefreshResult.AppliedSettled
                } else {
                    CanonicalRefreshResult.Ignored
                }
            }

            val settledSnapshot = payload
                .takeIf(::isSettledThread)
                ?.let(::normalizeSettledThread)
            // activeTurnId 是服务端对“当前是否仍在运行”的规范结论。部分历史数据即使已经
            // settled，单条消息仍可能残留 isStreaming/reasoningStreaming=true；若继续把原始
            // payload 投影到 UI，不仅会显示幽灵流式状态，也会因为拒绝缓存而让离线冷启动
            // 永久停在骨架屏。settled 线程统一使用去瞬态后的同一份对象渲染、比较和落盘。
            val canonicalPayload = settledSnapshot ?: payload
            var applied = false
            var settledSnapshotChanged = false
            synchronized(timelineWriterLock) {
                if (isCurrentCanonicalRequest(request)) {
                    remoteCanonicalGeneration = requestCacheRestoreGeneration
                    if (settledSnapshot != null && visibleSettledSnapshot == settledSnapshot) {
                        // 内容未变化时只结束加载态，保留原列表对象与滚动锚点，也不重复改写 Room
                        // 的 savedAt/LRU，确保“云端没更新”真正维持当前对象与本地版本。
                        publishLocked(loading = false)
                        applied = true
                        return@synchronized
                    }
                    // latest 是新的权威窗口。先推进 lineage，让任何使用旧 cursor 的分页响应失效，
                    // 再一次性提交规范消息、完成 turn 集合和分页元数据。
                    canonicalLineageGeneration += 1L
                    val reconciled = mergeLatestMessages(canonical, canonicalPayload.messages)
                    canonical.clear()
                    canonical.addAll(reconciled)

                    val canonicalTurns = canonicalPayload.messages.mapNotNullTo(mutableSetOf(), UiMessage::turnId)
                    val completedTurns = canonicalPayload.completedTurnIds.orEmpty().toSet()
                    canonicalCompletedTurnIds.addAll(completedTurns)
                    recordDeliveredTurnsLocked(canonicalPayload.messages.filter { it.role == "user" }.mapNotNull(UiMessage::turnId) +
                        completedTurns + listOfNotNull(canonicalPayload.activeTurnId))
                    (canonicalTurns + completedTurns).forEach(optimistic::remove)

                    // active/incomplete canonical 可能落后于已接收的 WebSocket delta，不能仅因 canonical
                    // 中出现同 turn assistant 就丢弃 transient。只有服务端明确完成的 turn 才能淘汰。
                    streamFold.markCompletedTurns(completedTurns)
                    canonicalPayload.workspaceScope?.let { canonicalScope ->
                        mutableState.update { current ->
                            current.copy(workspaceScope = canonicalScope.normalized())
                        }
                    }

                    publishLocked(
                        loading = false,
                        loadingOlder = false,
                        hasMore = canonicalPayload.page?.hasMoreBefore == true,
                        before = canonicalPayload.page?.beforeCursor,
                        activeTurnId = canonicalPayload.activeTurnId,
                        userMessageOffset = canonicalPayload.page?.userMessageOffset ?: 0,
                    )
                    // active 快照已经改变可见时间线，不能继续声称 UI 等于旧 settled 快照；否则
                    // 后续服务端回到同一个 settled 内容时会错误跳过从 active 状态收敛。
                    visibleSettledSnapshot = settledSnapshot
                    settledSnapshotChanged = settledSnapshot != null
                    applied = true
                }
            }
            if (!applied) return@withLock CanonicalRefreshResult.Ignored
            if (settledSnapshotChanged && settledSnapshot != null) {
                if (
                    requestProfileId != null &&
                    profileProvider.currentProfileId() == requestProfileId &&
                    isCurrentCanonicalRequest(request)
                ) {
                    runCatching {
                        startupCacheStore.saveChatThread(
                            profileId = requestProfileId,
                            sessionKey = session,
                            chatId = chatId ?: return@runCatching,
                            payload = settledSnapshot,
                            contentHash = settledSnapshot.hashCode().toString(),
                        )
                    }
                    // 缓存容量或数据库故障不能覆盖已经成功提交到 UI 的远端结果。
                }
            }

            // activeTurnId 非空表示快照只是运行中截面。断线恢复协调器必须保留 dirty 并重试，
            // 直到 HTTP 明确返回 settled；普通手动/TurnEnd 刷新则可以忽略此返回值。
            if (payload.activeTurnId == null) {
                CanonicalRefreshResult.AppliedSettled
            } else {
                CanonicalRefreshResult.AppliedActive
            }
        } catch (error: CancellationException) {
            synchronized(timelineWriterLock) {
                if (isCurrentCanonicalRequest(request)) {
                    mutableState.update { it.copy(loading = false, loadingOlder = false) }
                }
            }
            throw error
        } catch (error: Exception) {
            synchronized(timelineWriterLock) {
                if (isCurrentCanonicalRequest(request)) {
                    mutableState.update {
                        it.copy(loading = false, loadingOlder = false, error = error.message ?: "thread_load_failed")
                    }
                }
            }
            CanonicalRefreshResult.Failed
        }
    }

    private data class CanonicalRequest(
        val sessionKey: String,
        val chatId: String?,
        val profileId: String?,
        val generation: Long,
    )

    /** 同名会话重开后旧响应不得提交；写入方还须持有时间线锁。 */
    private fun isCurrentCanonicalRequest(request: CanonicalRequest): Boolean =
        synchronized(timelineWriterLock) {
            cacheRestoreGeneration == request.generation &&
                mutableState.value.matchesSession(request.sessionKey, request.chatId) &&
                profileProvider.currentProfileId() == request.profileId
        }

    private suspend fun refreshComposerCatalogs(sessionEpoch: Long, generation: Long): Boolean {
        val result = composerCatalogLoader.load()
        if (!isCurrentAuthenticatedSession(sessionEpoch, generation)) return false

        // 目录允许部分成功：失败分区保留上一轮可用值，避免一个非关键接口抖动清空整个 Composer。
        mutableState.update { current ->
            current.copy(
                slashCommands = result.slashCommands ?: current.slashCommands,
                skills = result.skills ?: current.skills,
                cliApps = result.cliApps ?: current.cliApps,
                mcpPresets = result.mcpPresets ?: current.mcpPresets,
            )
        }
        result.settings?.let { settings ->
            modelSettings = settings
            publishModelSelection()
        }
        return result.complete && isCurrentAuthenticatedSession(sessionEpoch, generation)
    }

    private suspend fun refreshModelSettings(sessionEpoch: Long, generation: Long): Boolean {
        val payload = composerCatalogLoader.loadModelSettings() ?: return false
        if (!isCurrentAuthenticatedSession(sessionEpoch, generation)) return false
        modelSettings = payload
        publishModelSelection()
        return true
    }

    /**
     * 同时核对认证 epoch 与请求代次：epoch 防止账号间串写，generation 防止同一账号的
     * 失败重试或显式 reset 后旧响应覆盖更新的一轮目录结果。
     */
    private fun isCurrentAuthenticatedSession(sessionEpoch: Long, generation: Long): Boolean =
        authenticatedSessionEpoch == sessionEpoch && composerCatalogGeneration.get() == generation

    /** Runtime 模型变化后只允许在当前认证代次内重读 Settings，未登录时不发起请求。 */
    private fun refreshModelSettingsForCurrentSession() {
        val session = synchronized(authenticatedLifecycleLock) {
            authenticatedSessionEpoch?.let { epoch -> epoch to composerCatalogGeneration.get() }
        } ?: return
        scope.launch { refreshModelSettings(session.first, session.second) }
    }

    private fun handleEvent(event: InboundEvent) {
        when (event) {
            is InboundEvent.RuntimeModelUpdated -> {
                runtimeModelName = event.modelName.trim().takeIf(String::isNotEmpty)
                publishModelSelection()
                refreshModelSettingsForCurrentSession()
                return
            }
            is InboundEvent.TurnModelUpdated -> {
                synchronized(timelineWriterLock) {
                    // 模型通知同样属于指定会话，切换后不能覆盖新会话的运行模型。
                    if (event.chatId == mutableState.value.chatId) {
                        turnModelName = event.modelName.trim().takeIf(String::isNotEmpty)
                        publishModelSelection()
                    }
                }
                return
            }
            else -> Unit
        }
        // 会话过滤和时间线写入使用同一锁，禁止切换会话插入校验与 fold 之间。
        synchronized(timelineWriterLock) {
            val eventChat = event.chatIdOrNull() ?: return
            if (eventChat != mutableState.value.chatId) return
            if (event is InboundEvent.MessageAccepted) recordDeliveredTurnsLocked(listOf(event.turnId))
            handleCurrentChatEvent(event, eventChat, cacheRestoreGeneration)
        }
    }

    /** 调用者持有时间线锁；延迟刷新也必须保留本次打开代次。 */
    private fun handleCurrentChatEvent(event: InboundEvent, eventChat: String, generation: Long) {
        val sideChannelTurnId = event.turnIdOrNull()?.takeIf { it in sideChannelTurnIds }
        if (sideChannelTurnId != null) {
            handleSideChannelEvent(event, sideChannelTurnId, eventChat, generation)
            return
        }

        when (event) {
            is InboundEvent.Delta,
            is InboundEvent.ReasoningDelta,
            is InboundEvent.ReasoningEnd,
            is InboundEvent.FileEdit,
            is InboundEvent.Message,
            is InboundEvent.StreamEnd,
            -> {
                streamFold.fold(event)
                publishLocked()
            }

            is InboundEvent.TurnEnd -> {
                streamFold.fold(event)
                event.turnId?.let(optimistic::remove)
                val current = mutableState.value
                mutableState.value = current.copy(
                    activeTurnId = current.activeTurnId.takeUnless { activeTurnId ->
                        event.turnId == null || activeTurnId == event.turnId
                    },
                    stoppingTurnId = current.stoppingTurnId.takeUnless { stoppingTurnId ->
                        event.turnId == null || stoppingTurnId == event.turnId
                    },
                    sendingTurnIds = event.turnId?.let { current.sendingTurnIds - it }
                        ?: current.sendingTurnIds,
                )
                publishLocked()
                scope.launch {
                    delay(250)
                    refreshCanonical(expectedChatId = eventChat, expectedGeneration = generation, afterRealtimeEvent = true)
                }
            }

            is InboundEvent.GoalStatus -> {
                if (!event.status.equals("idle", ignoreCase = true)) return
                val current = mutableState.value
                // 当前协议允许 goal_status 不携带 turnId；这种事件表示当前 chat 的唯一活动目标
                // 已回到 idle。无论是否还会收到 turn_end，都必须在同一写锁内先关闭临时流式
                // 状态、再清理 active/stopping 并发布，避免按钮已恢复但工具卡仍持续转圈。
                streamFold.finishTurnLocally(event.turnId)
                mutableState.value = current.copy(
                    activeTurnId = current.activeTurnId.takeUnless { activeTurnId ->
                        event.turnId == null || activeTurnId == event.turnId
                    },
                    stoppingTurnId = current.stoppingTurnId.takeUnless { stoppingTurnId ->
                        event.turnId == null || stoppingTurnId == event.turnId
                    },
                    sendingTurnIds = event.turnId?.let { current.sendingTurnIds - it }
                        ?: current.sendingTurnIds,
                )
                publishLocked()
                // idle 只负责结束本地运行态，最终消息仍以规范 HTTP 快照为准；延迟一点等待服务端
                // 完成落盘，并与 turn_end 路径共用串行 refresh，避免并发快照互相覆盖。
                scope.launch {
                    delay(250)
                    refreshCanonical(expectedChatId = eventChat, expectedGeneration = generation, afterRealtimeEvent = true)
                }
            }

            is InboundEvent.Error -> {
                val turnId = event.turnId
                val displayError =
                    listOfNotNull(event.detail, event.reason)
                        .joinToString(": ")
                        .ifBlank { "turn_rejected" }
                mutableState.update { current ->
                    val handledByLocalFailure =
                        turnId != null &&
                            (turnId in current.sendingTurnIds || isHandledAcceptanceFailure(turnId))
                    if (handledByLocalFailure) current else current.copy(error = displayError)
                }
                // acceptance 阶段的错误由 awaitAcceptance 转成 FAILED 或重新排队。events 的收集
                // 可能晚于用户点击重试，因此必须按 turnId 识别旧错误，并使用原子 update 避免
                // 较晚的协程把旧 failedMessageIds/messages 快照重新写回当前时间轴。
            }

            is InboundEvent.SessionUpdated -> {
                // Gateway 在持久化回复后广播 thread 更新；即使没有收到流式帧或 turn_end，
                // 当前会话也应收敛到规范历史。metadata 通知不触发聊天内容请求。
                if (event.scope == "thread") {
                    scope.launch { refreshCanonical(expectedChatId = eventChat, expectedGeneration = generation, afterRealtimeEvent = true) }
                }
                event.workspaceScope?.let { canonicalScope ->
                    // SessionUpdated 与会话切换可能在不同线程交错，只允许修改最新状态的 workspace 字段。
                    mutableState.update { current ->
                        current.copy(workspaceScope = canonicalScope.normalized())
                    }
                }
            }

            else -> Unit
        }
    }

    private fun handleSideChannelEvent(event: InboundEvent, turnId: String, eventChat: String, generation: Long) {
        when (event) {
            is InboundEvent.Message -> {
                streamFold.fold(event)
                sideChannelTurnIds.remove(turnId)
                mutableState.update { current ->
                    current.copy(sendingTurnIds = current.sendingTurnIds - turnId)
                }
                publishLocked()
                scope.launch {
                    delay(250)
                    refreshCanonical(expectedChatId = eventChat, expectedGeneration = generation, afterRealtimeEvent = true)
                }
            }

            is InboundEvent.TurnEnd -> {
                sideChannelTurnIds.remove(turnId)
                optimistic.remove(turnId)
                mutableState.update { current ->
                    current.copy(sendingTurnIds = current.sendingTurnIds - turnId)
                }
                publishLocked()
                scope.launch {
                    delay(250)
                    refreshCanonical(expectedChatId = eventChat, expectedGeneration = generation, afterRealtimeEvent = true)
                }
            }

            is InboundEvent.Error -> {
                sideChannelTurnIds.remove(turnId)
                val current = mutableState.value
                val isAwaitingAcceptance = turnId in current.sendingTurnIds
                mutableState.value = current.copy(
                    // optimistic 必须保留到 awaitAcceptance 决定 FAILED 或删除；先删除会让普通
                    // side-channel 失败丢失可重试气泡，也会破坏 acceptance 失败的统一回滚路径。
                    error =
                        if (isAwaitingAcceptance) {
                            current.error
                        } else {
                            listOfNotNull(event.detail, event.reason)
                                .joinToString(": ")
                                .ifBlank { "turn_rejected" }
                        },
                )
                publishLocked()
            }

            else -> Unit
        }
    }

    private fun publish(
        loading: Boolean = mutableState.value.loading,
        loadingOlder: Boolean = mutableState.value.loadingOlder,
        hasMore: Boolean = mutableState.value.hasMoreBefore,
        before: String? = mutableState.value.beforeCursor,
        activeTurnId: String? = mutableState.value.activeTurnId,
        userMessageOffset: Int = mutableState.value.userMessageOffset,
    ) = synchronized(timelineWriterLock) {
        publishLocked(loading, loadingOlder, hasMore, before, activeTurnId, userMessageOffset)
    }

    /** 调用方必须持有 [timelineWriterLock]，保证集合快照与 StateFlow 写入不可被另一事件插队。 */
    private fun publishLocked(
        loading: Boolean = mutableState.value.loading,
        loadingOlder: Boolean = mutableState.value.loadingOlder,
        hasMore: Boolean = mutableState.value.hasMoreBefore,
        before: String? = mutableState.value.beforeCursor,
        activeTurnId: String? = mutableState.value.activeTurnId,
        userMessageOffset: Int = mutableState.value.userMessageOffset,
    ) {
        val projection = projectChatTimeline(
            ChatTimelineInput(
                canonical = canonical.toList(),
                optimistic = optimistic.values.map(LocalOutgoingMessage::message),
                failedMessageIds = optimistic.values
                    .filter { outgoing -> outgoing.deliveryState == LocalDeliveryState.FAILED }
                    .mapTo(mutableSetOf()) { outgoing -> outgoing.message.id },
                transient = streamFold.snapshot(),
                canonicalCompletedTurnIds = canonicalCompletedTurnIds.toSet(),
            ),
        )
        mutableState.update { current ->
            reduceChatTimeline(
                current = current,
                projection = projection,
                metadata = ChatTimelineMetadata(
                    loading = loading,
                    loadingOlder = loadingOlder,
                    hasMoreBefore = hasMore,
                    beforeCursor = before,
                    activeTurnId = activeTurnId,
                    userMessageOffset = userMessageOffset,
                ),
                limits = limitsProvider.currentIngressLimits(),
            )
        }
    }

    private fun handleTransportError(error: TransportError) {
        val activeChat = mutableState.value.chatId
        val relevant = when (error) {
            is TransportError.DeliveryUnknown -> error.chatId == activeChat
            is TransportError.MessageTooBig -> error.chatId == null || error.chatId == activeChat
            is TransportError.TurnRejected -> error.chatId == activeChat
            is TransportError.WorkspaceScopeRejected -> error.chatId == null || error.chatId == activeChat
        }
        if (!relevant) return

        when (error) {
            // 送达结果由 awaitAcceptance 对账后反馈，避免核对期间弹出误导性的失败信息。
            is TransportError.DeliveryUnknown -> Unit
            is TransportError.MessageTooBig -> publishTransportError(error.turnId, error.toString())
            is TransportError.TurnRejected -> {
                // 相同拒绝还会作为 InboundEvent.Error 到达；UI 错误只由事件链路决定，避免
                // errors/events 两个收集协程互相覆盖状态。acceptance 失败则由 FAILED 气泡反馈。
            }
            is TransportError.WorkspaceScopeRejected -> {
                // Workspace 拒绝仍需刷新权限快照，但错误展示交给 InboundEvent.Error；否则
                // acceptance 失败会同时出现 FAILED 气泡和全局 Snackbar。
                scope.launch { workspaceAccessProvider.refresh() }
            }
        }
    }

    /**
     * Transport 旁路错误可能在 acceptance 已失败、甚至用户已开始重试后才到达。原子更新只
     * 修改 error 字段，并跳过已被 FAILED 气泡接管的 turn，避免旧 ChatUiState 快照回灌。
     */
    private fun publishTransportError(turnId: String?, message: String) {
        mutableState.update { current ->
            val handledByLocalFailure =
                turnId != null &&
                    (turnId in current.sendingTurnIds || isHandledAcceptanceFailure(turnId))
            if (handledByLocalFailure) current else current.copy(error = message)
        }
    }

    /**
     * 集合只承担跨异步链路的短期去重，不是消息历史。限制为最近 64 个失败 turn，防止长时间
     * 运行时无界增长；会话切换、退出登录和新主题都会整体清空。
     */
    private fun rememberHandledAcceptanceFailureLocked(turnId: String) {
        locallyHandledAcceptanceFailures += turnId
        while (locallyHandledAcceptanceFailures.size > MAX_HANDLED_ACCEPTANCE_FAILURES) {
            val oldest = locallyHandledAcceptanceFailures.iterator()
            if (oldest.hasNext()) {
                oldest.next()
                oldest.remove()
            }
        }
    }

    private fun isHandledAcceptanceFailure(turnId: String): Boolean =
        synchronized(timelineWriterLock) {
            turnId in locallyHandledAcceptanceFailures
        }

    /** 调用方持有时间线写锁；会话切换必须一次性清空所有可变时间线结构。 */
    private fun clearTimelineLocked() {
        cacheRestoreGeneration += 1L
        inFlightRefresh?.result?.cancel()
        inFlightRefresh = null
        remoteCanonicalGeneration = null
        // 会话切换后可见时间线不再对应上一个 settled 快照；若不清除该标记，B 会话的
        // 远端内容恰好与 A 会话相等时可能错误跳过提交。
        visibleSettledSnapshot = null
        // 会话切换/退出同样属于 lineage reset；在途分页即使 sessionKey 恰好复用，也不能写入。
        canonicalLineageGeneration += 1L
        canonical.clear()
        canonicalCompletedTurnIds.clear()
        deliveredTurns.value = emptySet()
        optimistic.clear()
        sideChannelTurnIds.clear()
        locallyHandledAcceptanceFailures.clear()
        streamFold.reset()
    }

    /** 调用方持有 [timelineWriterLock]，用于分页响应提交前的最终身份与 lineage 核验。 */
    private fun isCurrentOlderPageRequestLocked(request: OlderPageRequest): Boolean =
        mutableState.value.matchesSession(request.sessionKey, request.chatId) &&
            canonicalLineageGeneration == request.lineageGeneration

    /** 只比较会影响恢复请求有效性的状态，过滤每个入站事件产生的 lastActivityAt 高频更新。 */
    private fun isCurrentCanonicalRefreshTrigger(trigger: CanonicalRefreshTrigger): Boolean {
        val current = transport.state.value.toCanonicalRefreshTrigger()
        return networkReady && current == trigger && trigger.canRefresh && mutableState.value.sessionKey != null
    }
}

private data class OlderPageRequest(
    val sessionKey: String,
    val chatId: String?,
    val beforeCursor: String,
    val lineageGeneration: Long,
)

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

private data class CanonicalRefreshResult(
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

/**
 * 同一会话重开时只同步明确提供的 workspace 范围；缺省参数必须保留当前值。
 */
internal fun ChatUiState.syncReopenedWorkspaceScope(workspaceScope: WorkspaceScope?): ChatUiState =
    workspaceScope
        ?.normalized()
        ?.takeIf { normalizedScope -> normalizedScope != this.workspaceScope }
        ?.let { normalizedScope -> copy(workspaceScope = normalizedScope) }
        ?: this

/**
 * 网络响应只能写回发起请求时对应的完整会话身份；sessionKey 相同但 chatId 不同
 * 仍然代表两个独立的远程聊天，不能让旧响应覆盖当前会话。
 */
internal fun ChatUiState.matchesSession(sessionKey: String?, chatId: String?): Boolean =
    this.sessionKey == sessionKey && this.chatId == chatId


/**
 * 失败消息必须保留重新发送所需的原始载荷，不能只依赖 [UiMessage.content]：后者已经拼入引用文本，
 * 并且不包含 capability、workspace 和原始附件信息。
 */
private data class LocalOutgoingMessage(
    val sessionKey: String?,
    val chatId: String,
    val message: UiMessage,
    val rawText: String,
    val media: List<OutboundMedia>,
    val quotedContext: String?,
    val options: ChatSendOptions,
    val deliveryState: LocalDeliveryState = LocalDeliveryState.SENDING,
)

private enum class LocalDeliveryState {
    SENDING,
    FAILED,
}

private data class PendingLocalSend(
    val result: MessageSendResult,
    val chatId: String,
    val generation: Long,
    val queued: Boolean,
)

/** 停止请求携带完整会话身份，用于隔离切换会话、reset 与迟到失败回调。 */
class StopTurnRequest internal constructor(
    val sessionKey: String?,
    val chatId: String,
    val turnId: String,
    val connectionGeneration: Long,
    val sessionGeneration: Long,
)

private const val MAX_HANDLED_ACCEPTANCE_FAILURES = 64
/** active 恢复期间的低频 HTTP 补偿间隔，避免 busy loop，同时不依赖缺失的 reconnect TurnEnd。 */
private const val CANONICAL_RECOVERY_RETRY_MS = 2_000L
private fun InboundEvent.chatIdOrNull(): String? = when (this) {
    is InboundEvent.Ready -> chatId
    is InboundEvent.Attached -> chatId
    is InboundEvent.MessageAccepted -> chatId
    is InboundEvent.Message -> chatId
    is InboundEvent.FileEdit -> chatId
    is InboundEvent.Delta -> chatId
    is InboundEvent.ReasoningDelta -> chatId
    is InboundEvent.ReasoningEnd -> chatId
    is InboundEvent.StreamEnd -> chatId
    is InboundEvent.TurnEnd -> chatId
    is InboundEvent.GoalStatus -> chatId
    is InboundEvent.SessionUpdated -> chatId
    is InboundEvent.TurnModelUpdated -> chatId
    is InboundEvent.GoalState -> chatId
    is InboundEvent.Error -> chatId
    else -> null
}
private fun InboundEvent.turnIdOrNull(): String? = when (this) {
    is InboundEvent.MessageAccepted -> turnId
    is InboundEvent.Message -> turnId
    is InboundEvent.FileEdit -> turnId
    is InboundEvent.Delta -> turnId
    is InboundEvent.ReasoningDelta -> turnId
    is InboundEvent.ReasoningEnd -> turnId
    is InboundEvent.StreamEnd -> turnId
    is InboundEvent.TurnEnd -> turnId
    is InboundEvent.GoalStatus -> turnId
    is InboundEvent.TurnModelUpdated -> null
    is InboundEvent.Error -> turnId
    else -> null
}


/** 只有完全 settled 的规范线程才允许落盘，避免把半个 assistant turn 当成冷启动真相。 */
private fun isSettledThread(payload: WebUiThreadPayload): Boolean =
    payload.activeTurnId == null && payload.hasPendingToolCalls != true

/**
 * 把服务端已确认 settled 的线程转换为可稳定比较和离线恢复的快照。
 *
 * savedAt 只是服务端写盘时间，不代表可见内容变化。单条消息的 streaming 标记则是运行期瞬态；
 * 某些已结束的历史线程会残留 true，但 activeTurnId=null 已明确说明当前没有活动 turn。这里统一
 * 清空这些标记，避免离线恢复幽灵 spinner，也避免同一内容因 null/false/残留 true 反复改写 Room。
 */
private fun normalizeSettledThread(payload: WebUiThreadPayload): WebUiThreadPayload = payload.copy(
    savedAt = null,
    activeTurnId = null,
    messages = payload.messages.takeLast(160).map { message ->
        message.copy(isStreaming = null, reasoningStreaming = null)
    },
    completedTurnIds = payload.completedTurnIds.orEmpty().distinct().sorted(),
)


private object NoProfileProvider : GatewayProfileProvider {
    override fun currentProfileId(): String? = null
}

private object NoOpStartupCacheStore : StartupCacheStore {
    override suspend fun loadSidebar(profileId: String) = null
    override suspend fun saveSidebar(profileId: String, snapshot: com.nanobot.android.core.persistence.SidebarStartupSnapshot, contentHash: String) = Unit
    override suspend fun loadSelection(profileId: String): String? = null
    override suspend fun saveSelection(profileId: String, selectedSessionKey: String?) = Unit
    override suspend fun loadChatThread(profileId: String, sessionKey: String) = null
    override suspend fun saveChatThread(profileId: String, sessionKey: String, chatId: String, payload: WebUiThreadPayload, contentHash: String) = Unit
    override suspend fun deleteChatThread(profileId: String, sessionKey: String) = Unit
    override suspend fun deleteProfile(profileId: String) = Unit
}
