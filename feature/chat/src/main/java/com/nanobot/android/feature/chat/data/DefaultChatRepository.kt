package com.nanobot.android.feature.chat.data

import com.nanobot.android.feature.chat.ChatCreation
import com.nanobot.android.feature.chat.ChatModelRetry
import com.nanobot.android.feature.chat.ChatTurnFailure
import com.nanobot.android.feature.chat.ChatRepository
import com.nanobot.android.feature.chat.ChatSendOptions
import com.nanobot.android.feature.chat.ChatSendOutcome
import com.nanobot.android.feature.chat.ChatSessionGuard
import com.nanobot.android.feature.chat.ChatUiState
import com.nanobot.android.feature.chat.QueueInspection
import com.nanobot.android.feature.chat.StopTurnRequest
import com.nanobot.android.feature.chat.isChannelHistory
import com.nanobot.android.feature.chat.matchesSession
import com.nanobot.android.feature.chat.composer.Composer
import com.nanobot.android.feature.chat.media.ChatFilePreviewLoader
import com.nanobot.android.feature.chat.model.ChatModelSelection
import com.nanobot.android.feature.chat.model.LocalModelSelection
import com.nanobot.android.feature.chat.model.NEW_TOPIC_MODEL_SCOPE
import com.nanobot.android.feature.chat.model.ModelCatalogStatus
import com.nanobot.android.feature.chat.model.orderedModelPresets
import com.nanobot.android.feature.chat.model.selectableModelPresets
import com.nanobot.android.feature.chat.model.resolveActiveModelPreset
import com.nanobot.android.feature.chat.model.resolveModelDisplayLabel
import com.nanobot.android.feature.chat.timeline.ChatSessionLoader
import com.nanobot.android.feature.chat.timeline.ChatTimelineState
import com.nanobot.android.feature.chat.timeline.ThreadRefreshCoordinator
import com.nanobot.android.feature.chat.timeline.CanonicalRefreshResult
import com.nanobot.android.feature.chat.timeline.LocalOutgoingMessage
import com.nanobot.android.feature.chat.timeline.LocalDeliveryState
import com.nanobot.android.feature.chat.timeline.ChatTimelineMetadata
import com.nanobot.android.feature.chat.timeline.reduceChatTimeline
import com.nanobot.android.core.model.GatewayProfileProvider
import com.nanobot.android.core.model.GatewayRuntimeSnapshotProvider
import com.nanobot.android.core.model.CliAppInfo
import com.nanobot.android.core.model.ChatRecoveryState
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
import com.nanobot.android.core.network.GatewayException
import com.nanobot.android.core.persistence.StartupCacheStore
import com.nanobot.android.core.transport.MessageDeliveryUnknownException
import com.nanobot.android.core.transport.MessageSendResult
import com.nanobot.android.core.transport.NanobotTransport
import com.nanobot.android.core.transport.TransportError
import com.nanobot.android.core.transport.TransportState
import com.nanobot.android.core.transport.TransportStatus
import com.nanobot.android.core.workspace.WorkspaceAccessProvider
import java.util.UUID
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
import kotlinx.coroutines.withTimeoutOrNull

private const val MAX_HANDLED_ACCEPTANCE_FAILURES = 64

/** 聊天数据入口负责把 Gateway、缓存和实时事件写入当前会话；上层只依赖 ChatRepository。 */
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
     * 规范历史、乐观消息、实时片段与其 StateFlow 投影必须串行修改；认证目录的提交与清理也共享此锁。
     *
     * Repository 同时接收主线程操作、HTTP 回调和 WebSocket 事件；只依赖 session guard 不能阻止
     * 同一会话内的 read-copy-write 交错。使用一把窄范围 JVM 锁即可建立单写入者，不引入 Actor 框架，
     * 且普通 runBlocking 单元测试不需要安装 Dispatchers.Main。
     */
    private val timelineWriterLock = Any()
    private val timeline = ChatTimelineState()
    private val deliveredTurns = MutableStateFlow<Set<String>>(emptySet())
    override val confirmedDeliveryTurns: StateFlow<Set<String>> = deliveredTurns.asStateFlow()

    /** 调用者持有时间线锁，保留有限数量的确认，且会话切换时清空。 */
    private fun recordDeliveredTurnsLocked(turns: Collection<String>) {
        if (turns.isNotEmpty()) deliveredTurns.value = (deliveredTurns.value + turns).toList().takeLast(256).toSet()
    }

    private val sideChannelTurnIds = mutableSetOf<String>()
    // HTTP 开始后若本机收到了更新的运行归属，就不能再用旧的历史截面覆盖它。
    private var runObservationVersion = 0L
    // 本地预占只用于即时反馈；停止命令需要 Gateway 的运行事件或 HTTP 归属确认。
    private var provisionalRunTurnId: String? = null
    /**
     * WebSocket 同一条拒绝会同时进入 acceptance Deferred、events 和 errors 三条异步链路。
     * 记录已经由 [awaitAcceptance] 转成 FAILED 气泡的 turnId，避免较晚到达的旁路事件再次
     * 写入全局错误，或在用户已经点击重试后用旧状态覆盖新的时间轴。
     */
    private val locallyHandledAcceptanceFailures = linkedSetOf<String>()
    // 单独刷新模型目录时，只共享认证代次；对话切换不会取消这份全局目录请求。
    private var modelCatalogJob: Job? = null
    private var modelCatalogStatus = ModelCatalogStatus.Loading
    private var modelSettings: SettingsPayload? = null
    private var localModelSelection: LocalModelSelection? = null
    private var activeSessionModelPreset: String? = null
    private var runtimeModelName: String? = null
    private var turnModelName: String? = null
    override val state: StateFlow<ChatUiState> = mutableState.asStateFlow()
    /**
     * Composer 目录的代次、Job 和加载结果由 timelineWriterLock 一并保护。先在锁外执行 HTTP，
     * 再在持锁时核对代次并提交，避免退出登录刚清空状态就被旧响应写回。
     */
    private var composerCatalogGeneration = 0L
    private var authenticatedSessionEpoch: Long? = null
    private var composerCatalogLoaded = false
    private var composerCatalogJob: Job? = null
    /** 具体 HTTP 协议下沉到 feature 内部数据源，Repository 只保留认证与 UI 写回边界。 */
    private val composerCatalogLoader = ComposerCatalogLoader(api)
    private val sessionLoader = ChatSessionLoader(api)
    private val filePreviewLoader = ChatFilePreviewLoader(api, scope, timelineWriterLock, mutableState)
    /** 多个 TurnEnd、手动刷新和恢复 dirty 信号可能同时到达；HTTP latest 请求统一串行化。 */
    private val historyRefresh = ThreadRefreshCoordinator(scope, timelineWriterLock)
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
    @Volatile private var cacheRestoreGeneration = 0L
    /** 当前会话若已有远端规范历史，该代次的迟到 Room 快照不得再覆盖它。 */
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
            transport.state.map { it.status }.distinctUntilChanged().collect { status ->
                if (status != TransportStatus.OPEN) synchronized(timelineWriterLock) {
                    // 重试倒计时属于旧连接；恢复状态由下一次 attach 重新确认。
                    if (mutableState.value.modelRetry != null) {
                        mutableState.value = mutableState.value.copy(modelRetry = null)
                    }
                }
                publishModelSelection()
            }
        }
        scope.launch {
            historyRefresh.recover(
                transport = transport,
                canRead = { networkReady && mutableState.value.sessionKey != null },
                refresh = { refreshCanonical() },
            )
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
        synchronized(timelineWriterLock) {
            val sameSession = authenticatedSessionEpoch == sessionEpoch
            if (sameSession && (composerCatalogLoaded || composerCatalogJob?.isActive == true)) return

            // 新账号登录或上一轮目录加载失败时，提升代次并取消旧 Job。即使 OkHttp 仍返回旧响应，
            // refreshComposerCatalogs 内的双重代次检查也会阻止其写入当前 StateFlow。
            authenticatedSessionEpoch = sessionEpoch
            composerCatalogLoaded = false
            composerCatalogJob?.cancel()
            modelCatalogJob?.cancel()
            modelCatalogJob = null
            modelCatalogStatus = ModelCatalogStatus.Loading
            generation = ++composerCatalogGeneration
            job = scope.launch(start = CoroutineStart.LAZY) {
                var completed = false
                try {
                    completed = refreshComposerCatalogs(sessionEpoch, generation)
                } finally {
                    synchronized(timelineWriterLock) {
                        if (isCurrentAuthenticatedSessionLocked(sessionEpoch, generation)) {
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
        synchronized(timelineWriterLock) {
            // 提升认证代次和清空界面状态必须一起完成，旧目录只能在 reset 之前发布或在之后被拒绝。
            authenticatedSessionEpoch = null
            composerCatalogLoaded = false
            composerCatalogGeneration++
            composerCatalogJob?.cancel()
            composerCatalogJob = null
            activeSessionModelPreset = null
            localModelSelection = null
            runtimeModelName = null
            turnModelName = null
            modelCatalogJob?.cancel()
            modelCatalogJob = null
            modelCatalogStatus = ModelCatalogStatus.Loading
            modelSettings = null
            clearTimelineLocked()
            mutableState.value = ChatUiState()
        }
    }

    override fun startNewTopic(workspaceScope: WorkspaceScope?) {
        filePreviewLoader.invalidate()
        synchronized(timelineWriterLock) {
            // 切换新主题时沿用锁内最新的目录，避免刚加载成功的命令被旧会话快照覆盖。
            val catalogs = mutableState.value
            activeSessionModelPreset = null
            turnModelName = null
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
        creation: ChatCreation? = null,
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
                // 首发前刚确认的预设需等目录广播补齐。先按该会话键保留回执，目录首帧不会把它改回默认值。
                if (creation == ChatCreation.NEW && modelPreset != null) {
                    localModelSelection = LocalModelSelection(sessionKey, modelPreset)
                }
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
                    createdSession = creation,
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
                timeline.hasHistory
            ) return
            val payload = normalizeSettledThread(stored.payload)
            visibleSettledSnapshot = payload
            timeline.replaceHistory(payload.messages, payload.completedTurnIds.orEmpty())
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
        val (generation, normalizedScope, draftPreset) = synchronized(timelineWriterLock) {
            val current = mutableState.value
            val preset = localModelSelection?.takeIf {
                current.chatId == null && it.scopeKey == NEW_TOPIC_MODEL_SCOPE
            }?.preset
            Triple(cacheRestoreGeneration, (workspaceScope ?: current.workspaceScope)?.normalized(), preset)
        }
        val chatId = transport.newChat(normalizedScope)
        // 先确认用户选中的预设再打开新会话。没有选中预设时使用服务端默认值，不额外发命令。
        // 命令失败时仍停留在新会话草稿，首条消息不会意外用另一个模型发出。
        val confirmedPreset = draftPreset?.let {
            check(cacheRestoreGeneration == generation) { "session_changed" }
            switchGatewayModelPreset(chatId, it)
        }
        val key = "websocket:$chatId"
        // 即使当前又回到同一个会话键，新打开的一代也不能被迟到的创建结果切走。
        check(openSessionIfCurrent(key, chatId, normalizedScope, modelPreset = confirmedPreset,
            expectedGeneration = generation, creation = ChatCreation.NEW)) {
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
        synchronized(timelineWriterLock) {
            val current = mutableState.value
            // 读取当前会话和运行状态后再发命令，防止切换会话时旧快照回写。
            if (current.activeTurnId != null || current.isChannelHistory) return
            val normalizedScope = workspaceScope.normalized()
            val chatId = current.chatId
            if (chatId == null) {
                mutableState.value = current.copy(workspaceScope = normalizedScope, error = null)
            } else {
                transport.setWorkspaceScope(chatId, normalizedScope)
            }
        }
    }

    override suspend fun changeModelPreset(name: String) {
        val preset = name.trim()
        val (chatId, generation) = synchronized(timelineWriterLock) {
            val current = mutableState.value
            // 每次打开的会话只允许一笔模型切换。没有远端会话时，只更新新话题的本地选择。
            if (preset.isEmpty() || preset == current.model.activePreset || current.model.pendingPreset != null ||
                current.isChannelHistory || current.activeTurnId != null
            ) return
            val target = current.chatId
            if (target == null) {
                localModelSelection = LocalModelSelection(NEW_TOPIC_MODEL_SCOPE, preset)
                publishModelSelection { it.copy(pendingPreset = null, error = null) }
                return
            }

            // 先捕获目标与打开代次，再发布 pending。状态订阅者即使立即切会话也不能改写命令去向。
            val requestGeneration = cacheRestoreGeneration
            publishModelSelection { it.copy(pendingPreset = preset, error = null) }
            target to requestGeneration
        }
        try {
            val confirmedPreset = switchGatewayModelPreset(chatId, preset)
            synchronized(timelineWriterLock) {
                // 即使 A → B → A 后 ID 相同，回执仍属于旧的一次打开，交由会话目录更新元数据。
                if (cacheRestoreGeneration != generation) return
                val scopeKey = mutableState.value.sessionKey ?: NEW_TOPIC_MODEL_SCOPE
                localModelSelection = LocalModelSelection(scopeKey, confirmedPreset)
                publishModelSelection { it.copy(pendingPreset = null, error = null) }
            }
        } catch (error: Exception) {
            synchronized(timelineWriterLock) {
                if (cacheRestoreGeneration == generation) {
                    // 确认前沿用原模型，所以失败只结束本次等待。协程取消不产生界面错误。
                    val message = if (error is CancellationException) null
                    else error.message ?: "model_preset_change_failed"
                    publishModelSelection { it.copy(pendingPreset = null, error = message) }
                }
            }
            throw error
        }
    }

    /** Gateway 也会以普通消息报告错误，只有结构化的切换回执才能更新当前模型。 */
    private suspend fun switchGatewayModelPreset(chatId: String, preset: String): String {
        val result = try {
            transport.sendSystemCommand(chatId, "/model $preset", timeoutMs = 5_000)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw IllegalStateException("model_preset_change_failed", error)
        }
        return result?.switchedPreset?.trim()?.takeIf { it.isNotEmpty() && result.command == "/model" }
            ?: error("model_preset_change_failed")
    }

    override fun dismissTurnFailure(failure: ChatTurnFailure) {
        synchronized(timelineWriterLock) {
            val current = mutableState.value
            // 点击时会话可能已切换或已有另一轮失败，只关闭用户刚看到的那条提示。
            if (current.turnFailure === failure) mutableState.value = current.copy(turnFailure = null)
        }
    }

    override suspend fun resolveRecovery(id: String, resume: Boolean) {
        val connection: Long
        val (chatId, generation, recovery) = synchronized(timelineWriterLock) {
            val current = mutableState.value
            val recovery = current.recovery?.takeIf { it.id == id && it.needsDecision } ?: return
            val chatId = current.chatId ?: return
            connection = transport.openConnectionGeneration() ?: return
            if (current.recoveryActionPending || current.recoveryConnectionGeneration != connection ||
                current.activeTurnId != null || current.model.pendingPreset != null ||
                current.sendingTurnIds.isNotEmpty() ||
                (resume && recovery.canContinue == false)
            ) return
            mutableState.value = current.copy(recoveryActionPending = true, recoveryActionFailed = false)
            Triple(chatId, cacheRestoreGeneration, recovery)
        }
        var failed = false
        var reconcile = false
        try {
            val result = api.mutate(
                if (resume) GatewayMutation.RECOVERY_CONTINUE else GatewayMutation.RECOVERY_DISMISS,
                ChatRecoveryState.serializer(),
                mapOf("chat_id" to chatId, "recovery_id" to id),
                // 发送层在 Socket 锁内检查，防止点击后断线重连，把旧决策提交到下一条连接。
                stillCurrent = { cacheRestoreGeneration == generation && transport.openConnectionGeneration() == connection },
            )
            synchronized(timelineWriterLock) {
                val current = mutableState.value
                // 可能先收到广播甚至已经跑完；回执不能把较新的状态退回 resuming。
                if (cacheRestoreGeneration == generation && current.recoveryConnectionGeneration == connection &&
                    current.recovery == recovery && result.id == id
                ) {
                    applyRecoveryLocked(result)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failed = true
            reconcile = error is GatewayException.MutationDeliveryUnknown || (error is GatewayException.Http && error.status == 409)
        } finally {
            synchronized(timelineWriterLock) {
                if (cacheRestoreGeneration == generation) {
                    val current = mutableState.value
                    val unchanged = current.recovery == recovery && current.recoveryConnectionGeneration == connection
                    mutableState.value = current.copy(
                        recoveryActionPending = false,
                        recoveryActionFailed = failed && unchanged,
                        recoveryConnectionGeneration = current.recoveryConnectionGeneration.takeUnless { reconcile && unchanged },
                    )
                    // 请求可能已执行或另一端已处理。重新挂接只读取状态，避免把请求再发送一次。
                    if (reconcile && unchanged) transport.attach(chatId)
                }
            }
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
            mutableState.value = current.copy(loadingOlder = true, olderPageFailed = false)
            OlderPageRequest(
                sessionKey = sessionKey,
                chatId = current.chatId,
                beforeCursor = beforeCursor,
                lineageGeneration = timeline.canonicalLineageGeneration,
            )
        } ?: return
        scope.launch {
            try {
                val page = sessionLoader.loadThread(request.sessionKey, before = request.beforeCursor, latest = false)
                synchronized(timelineWriterLock) {
                    // 除完整会话身份外还必须核对 latest lineage。同一会话在锁屏恢复后可能已经
                    // 提交了新窗口，旧 cursor 响应此时只能丢弃，不能污染新窗口的分页边界。
                    if (!isCurrentOlderPageRequestLocked(request)) return@synchronized
                    if (page == null) {
                        // 当前快照仍有较早游标。没有读到这一页时保留原游标，让用户原地重试。
                        mutableState.value = mutableState.value.copy(loadingOlder = false, olderPageFailed = true)
                        return@synchronized
                    }
                    timeline.prependHistory(page)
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
            } catch (_: Exception) {
                synchronized(timelineWriterLock) {
                    if (isCurrentOlderPageRequestLocked(request)) {
                        mutableState.value = mutableState.value.copy(
                            loadingOlder = false,
                            // 已加载的会话仍然有效，分页失败不能占用阻止队列发送的会话错误字段。
                            olderPageFailed = true,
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
            if (options.persistedTurnId != null || options.recordDirectDelivery != null) {
                // 入队前失败没有写出帧，直发方也需要明确结论来解除落盘的对账标记。
                return ChatSendOutcome.NotAccepted(error.message ?: "message_send_failed")
            }
            throw error
        }
        return awaitAcceptance(pending)
    }

    override suspend fun retry(messageId: String): ChatSendOutcome {
        check(mutableState.value.activeTurnId == null) { "turn_active" }
        val failedEntry = synchronized(timelineWriterLock) {
            val entry = timeline.optimistic.entries.firstOrNull { (_, outgoing) ->
                outgoing.message.id == messageId && outgoing.deliveryState == LocalDeliveryState.FAILED
            } ?: error("message_not_found")
            check(
                entry.value.sessionKey == mutableState.value.sessionKey &&
                    entry.value.chatId == mutableState.value.chatId,
            ) { "session_changed" }
            // transport 会为重试生成新的 turnId。先移除旧 FAILED 气泡，新的 optimistic 消息立即接管；
            // 若连 sendMessage 都未能创建请求，则恢复旧记录，避免用户失去唯一可重试副本。
            timeline.optimistic.remove(entry.key)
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
                    timeline.optimistic[failedEntry.first] = failed
                    publishLocked()
                }
                throw error
            } catch (error: Exception) {
                synchronized(timelineWriterLock) {
                    timeline.optimistic[failedEntry.first] = failed
                    publishLocked()
                }
                throw error
            }
        return awaitAcceptance(pending)
    }

    override suspend fun fork(beforeUserIndex: Int, title: String?): String {
        val (source, generation) = synchronized(timelineWriterLock) {
            mutableState.value to cacheRestoreGeneration
        }
        val chatId = source.chatId ?: error("chat_not_connected")
        val forkedChatId = transport.forkChat(chatId, beforeUserIndex, title)
        val key = "websocket:$forkedChatId"
        // 同一会话切走再切回也属于新代次。迟到的分叉结果可以存在于目录，但不能抢走选择。
        openSessionIfCurrent(key, forkedChatId, source.workspaceScope, null, generation, ChatCreation.FORK)
        return key
    }

    private suspend fun enqueueMessage(
        rawText: String,
        media: List<OutboundMedia>,
        quotedContext: String?,
        options: ChatSendOptions = ChatSendOptions(),
    ): PendingLocalSend? {
        val outgoing = OutgoingChatMessage(rawText, media, quotedContext, options)
        if (outgoing.isEmpty) return null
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
                check(!current.blocksQueuedSend && (options.expectedQueueConnection == null ||
                    connection.appForeground && connection.status == TransportStatus.OPEN &&
                    options.expectedQueueConnection == connection.canonicalRefreshGeneration &&
                    current.recoveryConnectionGeneration == options.expectedQueueConnection)
                ) { "queue_recovery_pending" }
                check(connection.appForeground && connection.status == TransportStatus.OPEN) { "queue_not_connected" }
                // 普通队首要求空闲；补充消息必须仍对应上传开始时的那个活动回合。
                check(current.activeTurnId == options.expectedActiveTurnId &&
                    options.continueActiveTurn == (options.expectedActiveTurnId != null)) { "queue_turn_changed" }
            }
            outgoing.validate(limitsProvider.currentIngressLimits())
            val capabilityPayloads = outgoing.capabilities(current)
            // sendMessage 只构造并排队 WebSocket 帧，不执行阻塞 I/O；放在写锁内可以保证
            // 捕获的会话身份、本地 optimistic 记录和 transport 请求属于同一个原子入口。
            val result = transport.sendMessage(
                chatId = chatId,
                content = outgoing.content,
                media = uploaded,
                cliApps = capabilityPayloads.cliApps,
                mcpPresets = capabilityPayloads.mcpPresets,
                quotedContext = outgoing.quotedContext,
                workspaceScope = (options.workspaceScope ?: current.workspaceScope)?.normalized(),
                startsNewRun = !options.sideChannel && !options.continueActiveTurn,
                persistedTurnId = options.persistedTurnId,
                directTurnId = directTurnId,
                expectedQueueConnection = options.expectedQueueConnection,
            )
            timeline.optimistic[result.turnId] = outgoing.local(current.sessionKey, chatId, result.turnId)
            if (options.sideChannel) sideChannelTurnIds += result.turnId
            if (current.activeTurnId == null && !options.sideChannel && !options.continueActiveTurn) {
                provisionalRunTurnId = result.turnId
            }
            mutableState.value = current.copy(
            sendingTurnIds = current.sendingTurnIds + result.turnId,
            // 仅在没有活动回合时预占当前输入，已有的服务端回合必须等明确 ACK/终态才会改变。
            activeTurnId = current.activeTurnId ?: result.turnId.takeUnless {
                options.sideChannel || options.continueActiveTurn
            },
            error = null,
            )
            publishLocked()
            PendingLocalSend(
                result = result,
                chatId = chatId,
                generation = cacheRestoreGeneration,
                queued = options.persistedTurnId != null,
                hasDurableDirectDraft = options.recordDirectDelivery != null,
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
                            timeline.confirmsDelivery(result.turnId))
                }
            } == true
            synchronized(timelineWriterLock) {
                if (cacheRestoreGeneration == pending.generation) {
                    timeline.optimistic.remove(result.turnId)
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
                val outgoing = timeline.optimistic[result.turnId]
                rememberHandledAcceptanceFailureLocked(result.turnId)
                val retainFailure = outgoing?.options?.retainFailureInTimeline == true
                if (outgoing != null && retainFailure) {
                    timeline.optimistic[result.turnId] = outgoing.copy(deliveryState = LocalDeliveryState.FAILED)
                } else {
                    timeline.optimistic.remove(result.turnId)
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
                // 回执不确定已由专门分支处理；这里明确失败才能解除草稿的投递标记。
                pending.hasDurableDirectDraft -> ChatSendOutcome.NotAccepted(reason)
                else -> throw error
            }
        }
    }
    override fun captureStopRequest(): StopTurnRequest? = synchronized(timelineWriterLock) {
        val current = mutableState.value
        StopTurnRequest(
            sessionKey = current.sessionKey,
            chatId = current.chatId ?: return null,
            turnId = current.activeTurnId?.takeUnless { it == provisionalRunTurnId } ?: return null,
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
            timeline.streamFold.finishTurnLocally(request.turnId)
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
                transport.stopTurn(request.chatId, request.connectionGeneration, request.turnId)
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

    override suspend fun loadSubagentActivity(turnId: String) {
        // 已声明能力但不提供 Subagent 接口时，保留工具轨迹，避免展开记录就请求不存在的端点。
        val capabilities = runtimeSnapshotProvider.currentRuntimeSnapshot()?.webUiCapabilities
        if (capabilities != null && "webui.subagents.v1" !in capabilities) return
        val (sessionKey, generation) = synchronized(timelineWriterLock) {
            val key = mutableState.value.sessionKey ?: return
            key to cacheRestoreGeneration
        }
        val tasks = try {
            api.readSubagentActivity(sessionKey, turnId).tasks
        } catch (_: com.nanobot.android.core.network.GatewayException) {
            // 老 Gateway 或短暂断线时继续用工具事件与实时通知，读取失败不关闭记录。
            return
        }
        synchronized(timelineWriterLock) {
            if (mutableState.value.sessionKey == sessionKey && cacheRestoreGeneration == generation) {
                publishSubagentActivity(tasks)
            }
        }
    }

    private fun publishSubagentActivity(tasks: List<com.nanobot.android.core.model.SubagentActivityStatus>) {
        if (tasks.isEmpty()) return
        mutableState.update { current ->
            val updated = current.subagentActivity.toMutableMap()
            for (task in tasks) {
                val prior = updated[task.taskId]
                // HTTP 快照和实时帧可能交错，以 Gateway 版本为准。
                if (prior == null || prior.revision < task.revision) {
                    updated.remove(task.taskId)
                    updated[task.taskId] = task
                }
            }
            current.copy(subagentActivity = updated.entries.toList().takeLast(160).associate { it.toPair() })
        }
    }

    override fun loadFilePreview(path: String) = filePreviewLoader.open(path)

    override fun clearFilePreview() = filePreviewLoader.close()

    /** 媒体 URL 解析委托给共享网络客户端，确保与当前登录会话实际 baseUrl 保持一致。 */
    override fun resolveMediaUrl(url: String): String = api.resolveUrl(url)

    override fun clearError() {
        // 清掉错误时保留刚发布的模型等待状态和会话身份。
        mutableState.update { current -> current.copy(error = null, model = current.model.copy(error = null)) }
    }

    private fun buildModelSelection(
        scopeKey: String,
        previousModel: ChatModelSelection = ChatModelSelection(),
    ): ChatModelSelection {
        val settings = modelSettings
        val presets = orderedModelPresets(
            presets = selectableModelPresets(settings?.modelPresets.orEmpty()),
            callOrder = settings?.modelCallOrder.orEmpty(),
        )
        val activePreset = resolveActiveModelPreset(
            scopeKey = scopeKey,
            localSelection = localModelSelection,
            sessionModelPreset = activeSessionModelPreset,
            settingsModelPreset = settings?.agent?.modelPreset,
        )
        return previousModel.copy(
            activePreset = activePreset,
            displayLabel = resolveModelDisplayLabel(
                activePreset = activePreset,
                presets = presets,
                turnModelName = turnModelName,
                runtimeModelName = runtimeModelName,
                bootstrapModelName = runtimeSnapshotProvider.currentRuntimeSnapshot()?.modelName,
            ),
            presets = presets,
            enabled = transport.state.value.status == TransportStatus.OPEN,
            catalogStatus = modelCatalogStatus,
        )
    }

    private fun publishModelSelection(
        updateRequest: (ChatModelSelection) -> ChatModelSelection = { it },
    ) {
        // 后台刷新在 CAS 冲突后重新读取当前会话与 pending/error，避免用旧模型字段覆盖同帧操作。
        // 需要变更请求状态的调用方先持有时间线写锁并确认打开代次。
        mutableState.update { current ->
            current.copy(
                model = buildModelSelection(
                    scopeKey = current.sessionKey ?: NEW_TOPIC_MODEL_SCOPE,
                    previousModel = updateRequest(current.model),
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
            else if (timeline.confirmsDelivery(id)) QueueInspection.Accepted
            else if (current.blocksQueuedSend) QueueInspection.Unavailable
            else if (result == CanonicalRefreshResult.AppliedActive || current.activeTurnId != null) QueueInspection.Active
            else if (visibleSettledSnapshot != null && current.sendingTurnIds.isEmpty()) QueueInspection.Idle
            else QueueInspection.Unavailable
        }
    }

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
            historyRefresh.request(
                generation, transport.state.value.canonicalRefreshGeneration, afterRealtimeEvent,
            ) { fetchCanonical(current.chatId, generation) }
        }
        return result.await()
    }

    private suspend fun fetchCanonical(
        expectedChatId: String?,
        expectedGeneration: Long,
    ): CanonicalRefreshResult = historyRefresh.serialize {
        // 请求身份和打开代次必须在同一时间线锁内采集；A → B → A 后标识可能完全相同。
        val request = synchronized(timelineWriterLock) {
            val current = mutableState.value
            val key = current.sessionKey ?: return@serialize CanonicalRefreshResult.Ignored
            if ((expectedChatId != null && current.chatId != expectedChatId) ||
                cacheRestoreGeneration != expectedGeneration
            ) return@serialize CanonicalRefreshResult.Ignored
            CanonicalRequest(key, current.chatId, profileProvider.currentProfileId(), cacheRestoreGeneration, runObservationVersion)
        }
        val (session, chatId, requestProfileId, requestCacheRestoreGeneration) = request
        try {
            val payload = sessionLoader.loadThread(session, before = null, latest = true, generation = requestCacheRestoreGeneration)
            // 会话在请求期间切换时，旧响应既不能写回，也不能被恢复协调器当成成功确认。
            if (!isCurrentCanonicalRequest(request)) {
                return@serialize CanonicalRefreshResult.Ignored
            }
            if (payload == null) {
                var applied = false
                synchronized(timelineWriterLock) {
                    if (isCurrentCanonicalRequest(request)) {
                        remoteCanonicalGeneration = requestCacheRestoreGeneration
                        timeline.replaceHistory(emptyList(), emptyList())
                        provisionalRunTurnId = null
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
                return@serialize if (applied) {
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
                    timeline.mergeLatestHistory(canonicalPayload)
                    provisionalRunTurnId = null
                    recordDeliveredTurnsLocked(canonicalPayload.messages.filter { it.role == "user" }.mapNotNull(UiMessage::turnId) +
                        canonicalPayload.completedTurnIds.orEmpty() + listOfNotNull(canonicalPayload.activeTurnId))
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
            if (!applied) return@serialize CanonicalRefreshResult.Ignored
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
        val runVersion: Long,
    )

    /** 同名会话重开或实时回合已变化时，早先发出的历史请求不得提交。 */
    private fun isCurrentCanonicalRequest(request: CanonicalRequest): Boolean =
        synchronized(timelineWriterLock) {
            cacheRestoreGeneration == request.generation &&
                runObservationVersion == request.runVersion &&
                mutableState.value.matchesSession(request.sessionKey, request.chatId) &&
                profileProvider.currentProfileId() == request.profileId
        }

    private suspend fun refreshComposerCatalogs(sessionEpoch: Long, generation: Long): Boolean {
        val result = composerCatalogLoader.load()
        return synchronized(timelineWriterLock) {
            if (!isCurrentAuthenticatedSessionLocked(sessionEpoch, generation)) return false

            // 目录允许部分成功，失败的分区沿用原值。一次发布目录和模型，避免界面读到混合快照。
            // 用户打开选择器触发的刷新可能先于初始目录完成；初始结果只用于填补没有独立请求的目录。
            if (modelCatalogJob == null && modelCatalogStatus == ModelCatalogStatus.Loading) {
                result.settings?.let { modelSettings = it }
                modelCatalogStatus = if (result.settings == null) ModelCatalogStatus.Failed else ModelCatalogStatus.Ready
            }
            mutableState.update { current ->
                current.copy(
                    slashCommands = result.slashCommands ?: current.slashCommands,
                    skills = result.skills ?: current.skills,
                    cliApps = result.cliApps ?: current.cliApps,
                    mcpPresets = result.mcpPresets ?: current.mcpPresets,
                    model = buildModelSelection(
                        scopeKey = current.sessionKey ?: NEW_TOPIC_MODEL_SCOPE,
                        previousModel = current.model,
                    ),
                )
            }
            result.complete
        }
    }

    /**
     * 默认模型变化和打开选择器都从同一个 Gateway 读取最新预设。同一认证代次只保留一个读取任务，
     * 防止多个入口同时刷新而覆盖较新的目录；读取失败时保留原模型与已展示的目录快照。
     */
    override fun refreshModelCatalog() {
        val job = synchronized(timelineWriterLock) {
            val epoch = authenticatedSessionEpoch ?: return
            if (modelCatalogJob != null) return
            val generation = composerCatalogGeneration
            modelCatalogStatus = ModelCatalogStatus.Loading
            publishModelSelection()
            scope.launch(start = CoroutineStart.LAZY) {
                val payload = composerCatalogLoader.loadModelSettings()
                synchronized(timelineWriterLock) {
                    if (!isCurrentAuthenticatedSessionLocked(epoch, generation)) return@launch
                    payload?.let { modelSettings = it }
                    modelCatalogStatus = if (payload == null) ModelCatalogStatus.Failed else ModelCatalogStatus.Ready
                    modelCatalogJob = null
                    publishModelSelection()
                }
            }.also { modelCatalogJob = it }
        }
        job.start()
    }

    /**
     * 调用方持有 timelineWriterLock。epoch 防止账号间串写，generation 防止同一账号的
     * 失败重试或显式 reset 后旧响应覆盖更新的一轮目录结果。
     */
    private fun isCurrentAuthenticatedSessionLocked(sessionEpoch: Long, generation: Long): Boolean =
        authenticatedSessionEpoch == sessionEpoch && composerCatalogGeneration == generation

    private fun handleEvent(event: InboundEvent) {
        when (event) {
            is InboundEvent.RuntimeModelUpdated -> {
                runtimeModelName = event.modelName.trim().takeIf(String::isNotEmpty)
                publishModelSelection()
                refreshModelCatalog()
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
            if (event is InboundEvent.SubagentTask) {
                publishSubagentActivity(listOf(event.task))
                return
            }
            if (event is InboundEvent.MessageAccepted) {
                recordDeliveredTurnsLocked(listOf(event.turnId))
                val owner = event.activeTurnId ?: event.turnId.takeIf { event.startsTurn == true && !event.waitingForModel }
                applyRunObservationLocked(
                    owner = owner,
                    // 等待模型或旁路已接收均不代表本条输入启动了回合，只释放本条输入的预占。
                    releaseProvisional = event.turnId.takeIf { owner == null && (event.startsTurn == false || event.waitingForModel) },
                    starts = event.startsTurn == true && owner == event.turnId,
                )
                // 历史已经接管时没有对应本地气泡，迟到回执也不能重新创建它。
                if (timeline.applyAcceptedMediaDescriptors(event.turnId, event.mediaUrls)) publishLocked()
                return
            }
            handleCurrentChatEvent(event, eventChat, cacheRestoreGeneration)
        }
    }

    /**
     * 运行归属与消息送达独立更新。当前运行 ID 改变时清除旧回合的停止和重试反馈，
     * 并让早于此事件发出的历史响应失去写入权。调用方持有时间线锁且已核验会话身份。
     */
    private fun applyRunObservationLocked(owner: String?, releaseProvisional: String? = null, starts: Boolean = false) {
        val current = mutableState.value
        val released = releaseProvisional != null && releaseProvisional == provisionalRunTurnId
        val active = owner ?: current.activeTurnId.takeUnless { released && it == releaseProvisional }
        if (owner != null || released) provisionalRunTurnId = null
        val ownerChanged = active != current.activeTurnId
        val clearFailure = starts && current.recovery == null
        if (ownerChanged || starts) {
            runObservationVersion += 1L
            visibleSettledSnapshot = null
        }
        mutableState.value = current.copy(
            activeTurnId = active,
            stoppingTurnId = current.stoppingTurnId.takeIf { it == active },
            modelRetry = current.modelRetry.takeUnless { ownerChanged },
            turnFailure = current.turnFailure.takeUnless { clearFailure },
            awaitingRecovery = current.awaitingRecovery && !clearFailure,
        )
        if (ownerChanged || starts) {
            // 若刚变更归属，及时补读被旧观测废止的首屏或运行截面，同时保留实时 owner。
            val generation = cacheRestoreGeneration
            scope.launch {
                refreshCanonical(expectedChatId = current.chatId, expectedGeneration = generation, afterRealtimeEvent = true)
            }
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
            is InboundEvent.Attached -> {
                if (event.connectionGeneration != transport.openConnectionGeneration()) return
                applyRecoveryLocked(event.recovery, event.connectionGeneration)
                // live_turn_ids 省略时沿用历史核对；有明确 owner 的挂接可直接恢复停止状态。
                event.liveTurnIds?.lastOrNull()?.let { applyRunObservationLocked(owner = it) }
            }
            is InboundEvent.UserMessage -> {
                val owner = event.activeTurnId ?: event.turnId.takeIf { event.startsTurn == true && !event.waitingForModel }
                applyRunObservationLocked(owner = owner, starts = event.startsTurn == true && owner != null)
            }
            is InboundEvent.Recovery -> applyRecoveryLocked(event.toState())
            is InboundEvent.RetryStatus -> {
                val current = mutableState.value
                if (!current.matchesActiveTurn(event.turnId)) return
                val retryAt = event.retryAfterSeconds?.takeIf { it.isFinite() && it >= 0 }
                    ?.let { System.nanoTime() / 1_000_000L + (it.coerceAtMost(86_400.0) * 1000).toLong() }
                val retry = event.takeIf { it.state in setOf("waiting", "retrying", "exhausted") }
                    ?.let { ChatModelRetry(it, retryAt) }
                mutableState.value = current.copy(modelRetry = retry)
            }
            is InboundEvent.TurnFailureNotice -> {
                val current = mutableState.value
                // 即时通知不属于队列送达结果，也不覆盖当前会话已有的恢复决策。
                if (current.recovery?.needsDecision != true && current.turnFailure?.kind != "model") {
                    mutableState.value = current.copy(turnFailure = ChatTurnFailure(event.failureKind, event.errorKind))
                }
            }
            is InboundEvent.Delta,
            is InboundEvent.ReasoningDelta,
            is InboundEvent.ReasoningEnd,
            is InboundEvent.FileEdit,
            is InboundEvent.Message,
            is InboundEvent.StreamEnd,
            -> {
                val current = mutableState.value
                if (current.modelRetry != null && current.matchesActiveTurn(event.turnIdOrNull())) {
                    mutableState.value = current.copy(modelRetry = null)
                }
                timeline.streamFold.fold(event)
                publishLocked()
            }

            is InboundEvent.TurnEnd -> {
                timeline.streamFold.fold(event)
                event.turnId?.let(timeline::finishLocalTurn)
                val current = mutableState.value
                val matches = current.matchesActiveTurn(event.turnId)
                if (matches) {
                    runObservationVersion += 1L
                    provisionalRunTurnId = null
                }
                mutableState.value = current.copy(
                    // 结束运行态与记录失败一并发布，避免自动队列在恢复广播到达前抢发下一条。
                    modelRetry = current.modelRetry.takeUnless { matches },
                    awaitingRecovery = when {
                        !matches -> current.awaitingRecovery
                        event.outcome == "failed" && event.failureKind == "model" -> true
                        event.outcome == null || event.outcome == "completed" -> false
                        else -> current.awaitingRecovery
                    },
                    turnFailure = if (matches && event.outcome == "failed") {
                        ChatTurnFailure(event.failureKind, event.failureErrorKind, event.turnId, event.failureAttempts)
                    } else if (matches && (event.outcome == null || event.outcome == "completed")) {
                        null
                    } else {
                        current.turnFailure
                    },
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
                // 旧回合的结束可以整理自己的气泡，不能为另一个正在执行的 owner 发起终态补读。
                // 有持久化变动时，Gateway 的 session_updated:thread 仍会刷新消息历史。
                if (!matches) return
                scope.launch {
                    delay(250)
                    refreshCanonical(expectedChatId = eventChat, expectedGeneration = generation, afterRealtimeEvent = true)
                }
            }

            is InboundEvent.GoalStatus -> {
                if (event.status == "running") {
                    event.turnId?.let { applyRunObservationLocked(owner = it) }
                    return
                }
                if (event.status != "idle") return
                val current = mutableState.value
                if (!current.matchesActiveTurn(event.turnId)) return
                runObservationVersion += 1L
                provisionalRunTurnId = null
                // 当前协议允许 goal_status 不携带 turnId；这种事件表示当前 chat 的唯一活动目标
                // 已回到 idle。无论是否还会收到 turn_end，都必须在同一写锁内先关闭临时流式
                // 状态、再清理 active/stopping 并发布，避免按钮已恢复但工具卡仍持续转圈。
                timeline.streamFold.finishTurnLocally(event.turnId)
                mutableState.value = current.copy(
                    modelRetry = current.modelRetry.takeUnless { current.matchesActiveTurn(event.turnId) },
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

    /** 恢复广播和 attach 使用同一路径；恢复结束时清除原失败，输入被拒则保留错误提示。 */
    private fun applyRecoveryLocked(recovery: ChatRecoveryState?, attachment: Long? = null) {
        val current = mutableState.value
        val failure = when {
            recovery?.reason == "input_rejected" -> ChatTurnFailure("model", recovery.errorKind)
            recovery != null && recovery.reason == "model_request_failed" && recovery.needsDecision ->
                current.turnFailure?.takeIf { it.kind == "model" && it.errorKind == recovery.errorKind }
                    ?: ChatTurnFailure("model", recovery.errorKind)
            recovery?.status == "resuming" || current.recovery?.needsDecision == true ||
                (recovery != null && recovery.status == "recovered") -> null
            else -> current.turnFailure
        }
        mutableState.value = current.copy(
            recovery = recovery?.takeIf { it.needsDecision || it.status == "resuming" },
            // 同连接上先前发出的 attach 可能早于失败落盘，空快照不能解除这一小段等待。
            awaitingRecovery = current.awaitingRecovery && recovery == null &&
                (attachment == null || attachment == current.recoveryConnectionGeneration),
            recoveryActionFailed = current.recoveryActionFailed && recovery == current.recovery,
            recoveryConnectionGeneration = attachment ?: current.recoveryConnectionGeneration,
            modelRetry = current.modelRetry.takeUnless { recovery?.needsDecision == true },
            turnFailure = failure,
        )
    }

    private fun handleSideChannelEvent(event: InboundEvent, turnId: String, eventChat: String, generation: Long) {
        when (event) {
            is InboundEvent.Message -> {
                timeline.streamFold.fold(event)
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
                timeline.finishLocalTurn(turnId)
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
        val projection = timeline.project()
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
        historyRefresh.invalidate()
        remoteCanonicalGeneration = null
        // 会话切换后可见时间线不再对应上一个 settled 快照；若不清除该标记，B 会话的
        // 远端内容恰好与 A 会话相等时可能错误跳过提交。
        visibleSettledSnapshot = null
        // 会话切换/退出同样属于 lineage reset；在途分页即使 sessionKey 恰好复用，也不能写入。
        timeline.reset()
        deliveredTurns.value = emptySet()
        sideChannelTurnIds.clear()
        provisionalRunTurnId = null
        locallyHandledAcceptanceFailures.clear()
    }

    /** 调用方持有 [timelineWriterLock]，用于分页响应提交前的最终身份与 lineage 核验。 */
    private fun isCurrentOlderPageRequestLocked(request: OlderPageRequest): Boolean =
        mutableState.value.matchesSession(request.sessionKey, request.chatId) &&
            timeline.canonicalLineageGeneration == request.lineageGeneration


}

private data class OlderPageRequest(
    val sessionKey: String,
    val chatId: String?,
    val beforeCursor: String,
    val lineageGeneration: Long,
)

/**
 * 同一会话重开时只同步明确提供的 workspace 范围；缺省参数必须保留当前值。
 */
private fun ChatUiState.syncReopenedWorkspaceScope(workspaceScope: WorkspaceScope?): ChatUiState =
    workspaceScope
        ?.normalized()
        ?.takeIf { normalizedScope -> normalizedScope != this.workspaceScope }
        ?.let { normalizedScope -> copy(workspaceScope = normalizedScope) }
        ?: this

private data class PendingLocalSend(
    val result: MessageSendResult,
    val chatId: String,
    val generation: Long,
    val queued: Boolean,
    val hasDurableDirectDraft: Boolean = false,
)

private fun InboundEvent.chatIdOrNull(): String? = when (this) {
    is InboundEvent.Ready -> chatId
    is InboundEvent.Attached -> chatId
    is InboundEvent.MessageAccepted -> chatId
    is InboundEvent.UserMessage -> chatId
    is InboundEvent.Message -> chatId
    is InboundEvent.FileEdit -> chatId
    is InboundEvent.SubagentTask -> chatId
    is InboundEvent.Delta -> chatId
    is InboundEvent.ReasoningDelta -> chatId
    is InboundEvent.ReasoningEnd -> chatId
    is InboundEvent.StreamEnd -> chatId
    is InboundEvent.TurnEnd -> chatId
    is InboundEvent.Recovery -> chatId
    is InboundEvent.RetryStatus -> chatId
    is InboundEvent.TurnFailureNotice -> chatId
    is InboundEvent.GoalStatus -> chatId
    is InboundEvent.SessionUpdated -> chatId
    is InboundEvent.TurnModelUpdated -> chatId
    is InboundEvent.GoalState -> chatId
    is InboundEvent.Error -> chatId
    else -> null
}

/** 旧 Gateway 可能省略 turn id；有明确的不同活动回合时才丢弃迟到状态。 */
private fun ChatUiState.matchesActiveTurn(turnId: String?): Boolean =
    turnId == null || activeTurnId == null || activeTurnId == turnId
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
