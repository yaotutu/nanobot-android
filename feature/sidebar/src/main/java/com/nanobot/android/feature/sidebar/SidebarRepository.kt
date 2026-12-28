package com.nanobot.android.feature.sidebar

import com.nanobot.android.core.network.GatewayException
import com.nanobot.android.core.network.GatewayRead
import kotlinx.coroutines.CancellationException
import com.nanobot.android.core.model.ChatSummary
import com.nanobot.android.core.model.extractLatestReplyPreview
import com.nanobot.android.core.model.GatewayProfileProvider
import com.nanobot.android.core.model.InboundEvent
import com.nanobot.android.core.model.latestPersistedReplyTime
import com.nanobot.android.core.model.SessionRow
import com.nanobot.android.core.model.SessionsPayload
import com.nanobot.android.core.model.SidebarStatePayload
import com.nanobot.android.core.network.GatewayApiClient
import com.nanobot.android.core.persistence.ComposerDraftDao
import com.nanobot.android.core.persistence.ConversationShortcutStore
import com.nanobot.android.core.persistence.SidebarStartupSnapshot
import com.nanobot.android.core.persistence.StartupCacheStore
import com.nanobot.android.core.transport.NanobotTransport
import com.nanobot.android.core.transport.TransportStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

interface SidebarRepository {
    val state: StateFlow<SidebarUiState>
    /** 一次性前台预览信号，包含已确认未读的会话 key；首屏、重连和恢复前台均不重放。 */
    val replyReminders: SharedFlow<String>
    fun setReplyRemindersEnabled(enabled: Boolean)
    /** 按 profileId 读取本地快照；该入口绝不发起网络请求。 */
    suspend fun restoreCached(profileId: String)
    suspend fun refresh()
    suspend fun togglePinned(key: String)
    suspend fun toggleArchived(key: String)
    suspend fun renameSession(key: String, title: String)
    suspend fun renameProject(projectKey: String, title: String)
    suspend fun setShowArchived(show: Boolean)
    suspend fun toggleGroup(groupId: String)
    suspend fun deleteSession(key: String, deleteAutomations: Boolean = false): Boolean
    /** 更新当前正在阅读的会话；支持共享会话状态时，通过 Gateway 同步已读。 */
    fun markRead(chatId: String?)
    fun clearError()
    fun reset()
}

enum class SidebarSnapshotSource { NONE, CACHE, REMOTE }

data class SidebarUiState(
    val sessions: List<ChatSummary> = emptyList(),
    val sidebar: SidebarStatePayload = SidebarStatePayload(),
    /** 是否已经完成至少一次会话列表加载，用于区分冷启动空列表和真实空列表。 */
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val pendingKeys: Set<String> = emptySet(),
    /** 当前正在执行 agent turn 的 chatId，用于列表展示运行中 spinner。 */
    val runningChatIds: Set<String> = emptySet(),
    /** 会话未读取自 Gateway；旧版本未提供共享会话状态时才使用本机事件。 */
    val unreadChatIds: Set<String> = emptySet(),
    /** 各未读会话按需拉取的最新一条可读消息摘要（key 为 sessionKey），用于右侧边缘卡片预览。 */
    val latestMessagePreviews: Map<String, String> = emptyMap(),
    val error: String? = null,
    /** 标记当前可见内容来自本地还是远端，和 loading/refreshing 正交，避免一个 phase 枚举混合两类状态。 */
    val source: SidebarSnapshotSource = SidebarSnapshotSource.NONE,
)

@Singleton
class DefaultSidebarRepository private constructor(
    private val api: GatewayApiClient,
    private val startupCacheStore: StartupCacheStore?,
    private val profileProvider: GatewayProfileProvider?,
    private val composerDraftDao: ComposerDraftDao?,
    private val shortcutStore: ConversationShortcutStore?,
    activityEvents: Flow<InboundEvent>,
    recoveryGenerations: Flow<Long>,
    private val updateDialogueUnread: (String, Boolean) -> Boolean,
) : SidebarRepository {
    @Inject
    constructor(
        api: GatewayApiClient,
        transport: NanobotTransport,
        startupCacheStore: StartupCacheStore,
        profileProvider: GatewayProfileProvider,
        composerDraftDao: ComposerDraftDao,
        shortcutStore: ConversationShortcutStore,
    ) : this(
        api, startupCacheStore, profileProvider, composerDraftDao, shortcutStore,
        transport.events,
        transport.state.map { state ->
            state.canonicalRefreshGeneration.takeIf { it > 0 && state.status == TransportStatus.OPEN }
        }.filterNotNull().distinctUntilChanged(),
        transport::updateDialogueUnread,
    )

    /** 测试可注入可控 Flow；缓存依赖为空时保持原有纯 HTTP 契约测试无需构造 Room。 */
    internal constructor(
        api: GatewayApiClient,
        activityEvents: Flow<InboundEvent> = emptyFlow(),
        startupCacheStore: StartupCacheStore? = null,
        profileProvider: GatewayProfileProvider? = null,
        recoveryGenerations: Flow<Long> = emptyFlow(),
        updateDialogueUnread: (String, Boolean) -> Boolean = { _, _ -> false },
    ) : this(api, startupCacheStore, profileProvider, null, null, activityEvents, recoveryGenerations, updateDialogueUnread)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutationMutex = Mutex()
    /** Room 写入按已提交快照代次串行，防止较旧协程晚完成后覆盖更新的 Sidebar 缓存。 */
    private val cacheWriteMutex = Mutex()
    /** 只在 reset 时递增，用于隔离退出前已经发出的 mutation/delete 请求。 */
    private val sessionGeneration = AtomicLong(0)
    /** 用于保证并发 refresh 只有最新一代可以提交结果。 */
    private val refreshGeneration = AtomicLong(0)
    /** 每次实时活动事件递增；HTTP refresh 不能用旧请求覆盖期间到达的新运行状态。 */
    private val activityGeneration = AtomicLong(0)
    /**
     * 保存实时事件尚未被 `/api/sessions` 规范快照确认的运行状态覆盖。
     *
     * `/api/sessions` 的 `run_started_at` 可能在 turn 开始或结束边界短暂滞后；一旦某个 chatId
     * 已收到 message_accepted/goal_status/turn_end，就先以事件状态为准，避免 HTTP 快照让
     * spinner 提前消失或在 turn_end 后重新出现。等 HTTP 与事件结论一致后立即移除覆盖，
     * 这样后续由其他客户端启动的新 turn 仍能通过 run_started_at 被发现，不会被旧事件永久压制。
     */
    private val pendingActivityOverrides = mutableMapOf<String, Boolean>()
    /** 让 reset 与“检查 generation 后写入状态”保持原子性，避免边界竞态污染新会话。 */
    private val stateLock = Any()
    private val mutableState = MutableStateFlow(SidebarUiState())
    override val state: StateFlow<SidebarUiState> = mutableState.asStateFlow()
    private val mutableReplyReminders = MutableSharedFlow<String>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val replyReminders = mutableReplyReminders.asSharedFlow()
    private data class PendingReplyReminder(val chatId: String, val baselineMs: Long)

    // 提醒候选和未读回显共用 stateLock。短时间多次更新只保留最后一个候选，不在后台积攒提醒。
    private var replyRemindersEnabled = false
    private var pendingReplyReminder: PendingReplyReminder? = null
    private val latestReplyTimes = mutableMapOf<String, Long>()
    /** 仅在 [stateLock] 内读写，确保“会话变为可见并清未读”与 turn_end 判定不可交错。 */
    private var visibleChatId: String? = null
    /** 完整快照以会话 key 为准；null 表示尚未收到支持共享未读的 Gateway 响应。 */
    private var sharedUnreadKeys: Set<String>? = null
    // 首条回复可能早于会话目录到达；等取得远端 key 后才能上报未读。
    private val pendingUnreadReports = mutableSetOf<String>()
    // 只跟踪等待服务端回显的请求。用户抢在回显之前进入会话时，也要能顺序提交已读。
    private val sentUnreadReports = mutableSetOf<String>()
    private var sentReadReport: String? = null
    // 只记录重连前已经观察过的远端活动；请求失败后保留基线，后续刷新可继续对账。
    // 读写都在 stateLock 内，避免用户打开会话后被在途 HTTP 响应重新标成未读。
    private val recoveryActivityBaseline = mutableMapOf<String, Long>()
    private val refreshMutex = Mutex()
    private val activityRefreshes = Channel<Long>(Channel.CONFLATED)
    /** 仅在 stateLock 内读写；用于比较远端规范快照，避免相等数据触发列表对象替换和滚动跳动。 */
    private var visibleSnapshot: SidebarStartupSnapshot? = null
    private var activeProfileId: String? = null
    private var visibleSnapshotGeneration = 0L
    /** 仅在 stateLock 内读写：每次非当前会话完成新回复时递增，确保连续未读会重新拉取最新一条消息。 */
    private val unreadActivityVersions = mutableMapOf<String, Long>()
    /** 记录已发起或已完成的末条消息拉取版本戳，避免同版本会话重复请求。 */
    private val fetchedPreviewStamps = mutableMapOf<String, String>()
    private val previewJobs = mutableMapOf<String, Job>()

    init {
        scope.launch { activityEvents.collect(::handleActivityEvent) }
        scope.launch {
            for (generation in activityRefreshes) {
                delay(200)
                // 合并窗口内只保留同一认证代次的末次通知；读取期间到达的通知留给下一轮。
                val latest = activityRefreshes.tryReceive().getOrNull() ?: generation
                refreshForSession(latest)
            }
        }
        scope.launch {
            recoveryGenerations.collect {
                // 断线窗口内可能丢失终态；仅用本进程已读到的远端目录作为对账基线，
                // 冷启动恢复缓存不把积累的旧历史集中标成未读。
                val generation = synchronized(stateLock) {
                    val current = mutableState.value
                    if (sharedUnreadKeys == null && current.source == SidebarSnapshotSource.REMOTE) {
                        current.sessions.forEach { session ->
                            val activity = session.conversationActivityMs
                            if (activity != null && session.chatId != visibleChatId) {
                                recoveryActivityBaseline.putIfAbsent(session.chatId, activity)
                            }
                        }
                    }
                    pendingActivityOverrides.clear()
                    activityGeneration.incrementAndGet()
                    sessionGeneration.get()
                }
                refreshForSession(generation)
            }
        }
    }

    override suspend fun restoreCached(profileId: String) {
        val expectedSessionGeneration = sessionGeneration.get()
        val stored = startupCacheStore?.loadSidebar(profileId)
        updateStateIfCurrent(expectedSessionGeneration) { current ->
            // transform 本身已经在 stateLock 内执行；这里直接替换 profile 级可见快照，避免
            // 额外嵌套同步掩盖锁边界。每次本地恢复也推进代次，使旧 profile 的延迟写入失效。
            activeProfileId = profileId
            visibleSnapshot = stored?.snapshot
            visibleSnapshotGeneration += 1L
            if (stored == null) {
                current.copy(loaded = false, loading = false, source = SidebarSnapshotSource.NONE)
            } else {
                current.copy(
                    sessions = stored.snapshot.sessions,
                    sidebar = stored.snapshot.sidebar,
                    loaded = true,
                    loading = false,
                    refreshing = false,
                    error = null,
                    source = SidebarSnapshotSource.CACHE,
                )
            }
        }
    }

    override suspend fun refresh() {
        refreshForSession(sessionGeneration.get())
    }

    private suspend fun refreshForSession(expectedSessionGeneration: Long) = refreshMutex.withLock {
        readSidebarForSession(expectedSessionGeneration)
    }

    private suspend fun readSidebarForSession(expectedSessionGeneration: Long) {
        // reset 之后，旧 mutation/delete 即使继续完成，也不能再启动新的 refresh。
        if (!isCurrentSession(expectedSessionGeneration)) return

        val requestGeneration = refreshGeneration.incrementAndGet()
        val requestActivityGeneration = activityGeneration.get()
        val previous = mutableState.value
        val hadData = previous.loaded
        updateStateIfCurrent(expectedSessionGeneration) { current ->
            current.copy(
                loading = !hadData,
                refreshing = hadData,
                error = null,
            )
        }
        try {
            val (sessions, preferences) = coroutineScope {
                val sessionsRequest = async { api.read<SessionsPayload>(GatewayRead.SESSIONS) }
                val sidebarRequest = async { api.read<SidebarStatePayload>(GatewayRead.SIDEBAR_STATE) }
                sessionsRequest.await() to sidebarRequest.await()
            }
            val summaries = sessions.sessions.map(SessionRow::toSummary)
            val sidebar = preferences
            val normalizedSnapshot = normalizeSidebarSnapshot(summaries, sidebar)
            val profileId = profileProvider?.currentProfileId() ?: synchronized(stateLock) { activeProfileId }
            // refresh 可以由启动、mutation 和手动下拉同时触发；旧请求返回后
            // 不能覆盖较新的会话列表和 sidebar 状态，只允许最后一代写入。
            var snapshotToPersist: SidebarStartupSnapshot? = null
            val committed = updateStateIfCurrent(
                expectedSessionGeneration,
                canWrite = { requestGeneration == refreshGeneration.get() },
            ) { current ->
                val snapshotUnchanged = visibleSnapshot == normalizedSnapshot
                // mutation pending 时 GET 可能仍是旧 Sidebar；这轮只提交会话列表，不把旧设置
                // 标成新的可见/持久化快照。mutation 的规范响应随后会组合当前 sessions 落盘。
                if (current.pendingKeys.isEmpty()) snapshotToPersist = normalizedSnapshot
                // 未收到实时事件的会话可由 run_started_at 补齐冷启动状态；尚未被 HTTP 确认的
                // 实时结论继续覆盖快照。两者一旦一致便释放覆盖，避免旧终态阻止未来外部 turn
                // 通过 run_started_at 重新显示运行中状态。
                val runningChatIds = if (requestActivityGeneration == activityGeneration.get()) {
                    val serverRunningIds = summaries
                        .filterTo(mutableSetOf()) { it.runStartedAt != null }
                        .mapTo(mutableSetOf(), ChatSummary::chatId)
                    val resolvedRunningIds = serverRunningIds.toMutableSet()
                    pendingActivityOverrides.forEach { (chatId, running) ->
                        if (running) resolvedRunningIds += chatId else resolvedRunningIds -= chatId
                    }
                    val convergedChatIds = pendingActivityOverrides
                        .filter { (chatId, running) -> (chatId in serverRunningIds) == running }
                        .keys
                    pendingActivityOverrides.keys.removeAll(convergedChatIds)
                    resolvedRunningIds
                } else {
                    current.runningChatIds
                }
                // 仍在运行的会话留待下一份快照；活动时间未前进的会话和缺字段的旧服务端
                // 都不推断未读，纯标题或配置更新也不会触发提示。
                val recoveredUnreadIds = if (recoveryActivityBaseline.isEmpty()) {
                    emptySet()
                } else {
                    val candidates = summaries.filterNot { it.chatId in runningChatIds }
                    val unread = candidates.filter { session ->
                        val baseline = recoveryActivityBaseline[session.chatId]
                        val activity = session.conversationActivityMs
                        baseline != null && activity != null && activity > baseline &&
                            session.chatId != visibleChatId
                    }.mapTo(mutableSetOf(), ChatSummary::chatId)
                    recoveryActivityBaseline.keys.retainAll(runningChatIds)
                    unread
                }
                current.copy(
                    sessions = if (snapshotUnchanged) current.sessions else summaries,
                    // mutation pending 期间服务端 GET 可能仍是旧值，不能把已在本地生效的 optimistic
                    // Sidebar 快照顶回去；mutation 响应会随后提交服务端规范化结果。
                    sidebar = if (current.pendingKeys.isNotEmpty() || snapshotUnchanged) {
                        current.sidebar
                    } else {
                        sidebar
                    },
                    runningChatIds = runningChatIds,
                    unreadChatIds = sharedUnreadKeys?.let { unreadChatIds(summaries, it) }
                        ?: (current.unreadChatIds + recoveredUnreadIds),
                    loaded = true,
                    loading = false,
                    refreshing = false,
                    error = null,
                    source = SidebarSnapshotSource.REMOTE,
                )
            }
            if (committed && profileId != null) {
                snapshotToPersist?.let { snapshot ->
                    persistVisibleSnapshot(expectedSessionGeneration, profileId, snapshot, requestGeneration)
                }
                // 目录包含归档条目。仅在这次远端结果仍有效时清理缺失的固定项，缓存和网络错误不参与。
                afterConfirmedDelete {
                    shortcutStore?.retainSessions(profileId, summaries.mapTo(mutableSetOf(), ChatSummary::key)) {
                        isCurrentSession(expectedSessionGeneration) && requestGeneration == refreshGeneration.get()
                    }
                }
            }
            if (committed) {
                synchronized(stateLock) {
                    if (isCurrentSession(expectedSessionGeneration)) {
                        syncSharedUnreadLocked()
                        syncUnreadLatestPreviewsLocked(expectedSessionGeneration)
                    }
                }
            }
        } catch (error: CancellationException) {
            updateStateIfCurrent(
                expectedSessionGeneration,
                canWrite = { requestGeneration == refreshGeneration.get() },
            ) { current ->
                // refresh 等待期间可能已经收到实时事件或 optimistic mutation；取消只能收起加载态，
                // 不能把整个状态恢复成请求前快照，否则会抹掉刚到达的 running/unread 更新。
                current.copy(loading = false, refreshing = false)
            }
            throw error
        } catch (error: Exception) {
            updateStateIfCurrent(
                expectedSessionGeneration,
                canWrite = { requestGeneration == refreshGeneration.get() },
            ) { current ->
                // 错误同样基于当前状态追加，保留请求期间到达的事件状态和用户操作。
                current.copy(
                    loading = false,
                    refreshing = false,
                    error = error.message ?: "sidebar_refresh_failed",
                )
            }
        }
    }

    override suspend fun togglePinned(key: String) = mutate(key) { current ->
        val pinned = current.pinnedKeys.toMutableSet().apply {
            if (!add(key)) remove(key)
        }
        current.copy(pinnedKeys = pinned.toList())
    }

    override suspend fun toggleArchived(key: String) = mutate(key, archiveSession = true) { it }

    override suspend fun renameSession(key: String, title: String) = mutate(key) { current ->
        val normalizedTitle = title.trim()
        current.copy(titleOverrides = current.titleOverrides.toMutableMap().apply {
            // put 返回的是旧值；第一次改名没有旧值，仍须保留新写入的标题。
            if (normalizedTitle.isEmpty()) remove(key) else put(key, normalizedTitle)
        })
    }

    override suspend fun renameProject(projectKey: String, title: String) = mutate(projectKey) { current ->
        current.copy(projectNameOverrides = current.projectNameOverrides.toMutableMap().apply {
            title.trim().takeIf(String::isNotEmpty)?.let { put(projectKey, it) } ?: remove(projectKey)
        })
    }

    override suspend fun setShowArchived(show: Boolean) = mutate("view:archived") { current ->
        current.copy(view = current.view.copy(showArchived = show))
    }

    override suspend fun toggleGroup(groupId: String) = mutate(groupId) { current ->
        current.copy(collapsedGroups = current.collapsedGroups.toMutableMap().apply {
            put(groupId, !(get(groupId) ?: false))
        })
    }

    override suspend fun deleteSession(key: String, deleteAutomations: Boolean): Boolean = mutationMutex.withLock {
        val expectedSessionGeneration = sessionGeneration.get()
        val (profileId, chatId) = synchronized(stateLock) {
            val owner = profileProvider?.currentProfileId() ?: activeProfileId
            owner to mutableState.value.sessions.firstOrNull { it.key == key }?.chatId
        }
        setPending(key, true, expectedSessionGeneration)
        try {
            if (!isCurrentSession(expectedSessionGeneration)) return@withLock false
            val result = try {
                api.deleteSession(key, deleteAutomations)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                updateStateIfCurrent(expectedSessionGeneration) { current ->
                    current.copy(error = error.message ?: "session_delete_failed")
                }
                if (error is GatewayException.MutationDeliveryUnknown) requestRefresh(expectedSessionGeneration)
                return@withLock false
            }
            if (!result.deleted) return@withLock false

            // 删除已经在 Gateway 提交。先使旧列表请求失效并移除会话，即使后续整理失败也不回滚。
            var cleaned: Pair<SidebarStatePayload, SidebarStartupSnapshot>? = null
            updateStateIfCurrent(expectedSessionGeneration) { current ->
                refreshGeneration.incrementAndGet()
                // 已登记、还在等待写入锁的旧缓存也随删除失效。
                visibleSnapshotGeneration += 1L
                if (chatId != null) {
                    pendingActivityOverrides.remove(chatId)
                    unreadActivityVersions.remove(chatId)
                    pendingUnreadReports.remove(chatId)
                }
                sentUnreadReports.remove(key)
                previewJobs.remove(key)?.cancel()
                fetchedPreviewStamps.remove(key)
                val sessions = current.sessions.filterNot { it.key == key }
                val sidebar = current.sidebar.withoutSession(key)
                cleaned = sidebar to normalizeSidebarSnapshot(sessions, sidebar)
                current.copy(
                    sessions = sessions,
                    sidebar = sidebar,
                    loading = false,
                    refreshing = false,
                    runningChatIds = if (chatId == null) current.runningChatIds else current.runningChatIds - chatId,
                    unreadChatIds = if (chatId == null) current.unreadChatIds else current.unreadChatIds - chatId,
                    latestMessagePreviews = current.latestMessagePreviews - key,
                )
            }
            val (metadata, snapshot) = cleaned ?: return@withLock true

            // 清理捕获的身份和会话；Room 只保留空哨兵，以阻止 UI 切回其他会话时的迟到草稿保存。
            if (profileId != null) {
                // 删除成功即清理本机固定项和最近使用记录，后续侧栏元数据写入失败也无需复原。
                afterConfirmedDelete { shortcutStore?.removeSession(profileId, key) }
                afterConfirmedDelete { composerDraftDao?.retireSession(profileId, key, chatId) }
                afterConfirmedDelete { startupCacheStore?.retireChatThread(profileId, key) }
                persistVisibleSnapshot(expectedSessionGeneration, profileId, snapshot)
            }

            if (isCurrentSession(expectedSessionGeneration)) {
                afterConfirmedDelete {
                    val canonical = api.updateSidebarPreferences(metadata, metadata, { isCurrentSession(expectedSessionGeneration) }, removeSessionKey = key)
                    updateStateIfCurrent(expectedSessionGeneration) { current ->
                        current.copy(sidebar = canonical.withoutSession(key))
                    }
                }
                // 不依赖元数据更新是否成功；让服务器的会话列表与本地删除结果重新收敛。
                refreshForSession(expectedSessionGeneration)
            }
            true
        } finally {
            // reset 后不能清除新会话的 pending 标记。
            setPending(key, false, expectedSessionGeneration)
        }
    }

    /** 后续整理各自尝试；已提交的远端删除不会被附带操作的失败改写。 */
    private suspend fun afterConfirmedDelete(operation: suspend () -> Unit) {
        try {
            operation()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // 下次刷新仍会取得真实会话列表，避免显示“删除失败”诱导用户重试不可逆操作。
        }
    }

    override fun clearError() {
        mutableState.value = mutableState.value.copy(error = null)
    }

    override fun reset() {
        synchronized(stateLock) {
            // 让退出登录前已经发出的 refresh、mutation 和 delete 响应全部失效，
            // 并与下面的状态清空保持原子性，避免旧协程在 reset 边界写入新会话状态。
            sessionGeneration.incrementAndGet()
            refreshGeneration.incrementAndGet()
            activityGeneration.incrementAndGet()
            activityRefreshes.tryReceive()
            visibleChatId = null
            sharedUnreadKeys = null
            pendingUnreadReports.clear()
            sentUnreadReports.clear()
            sentReadReport = null
            replyRemindersEnabled = false
            pendingReplyReminder = null
            latestReplyTimes.clear()
            recoveryActivityBaseline.clear()
            pendingActivityOverrides.clear()
            unreadActivityVersions.clear()
            fetchedPreviewStamps.clear()
            previewJobs.values.forEach(Job::cancel)
            previewJobs.clear()
            activeProfileId = null
            visibleSnapshot = null
            visibleSnapshotGeneration += 1L
            mutableState.value = SidebarUiState()
        }
    }

    private suspend fun mutate(
        key: String,
        archiveSession: Boolean = false,
        transform: (SidebarStatePayload) -> SidebarStatePayload,
    ) {
        mutationMutex.withLock {
            val expectedSessionGeneration = sessionGeneration.get()
            if (!isCurrentSession(expectedSessionGeneration)) return@withLock

            val previous = mutableState.value
            val previousSidebar = previous.sidebar
            val archived = if (archiveSession) {
                val session = previous.sessions.firstOrNull { it.key == key } ?: return@withLock
                !session.archived
            } else false
            // 归档会改变 Root 的可见候选会话，必须等服务端确认后才更新列表。
            val visibleProposal = if (archiveSession) previousSidebar else transform(previousSidebar).copy(updatedAt = null)
            updateStateIfCurrent(expectedSessionGeneration) { current ->
                current.copy(
                    sidebar = visibleProposal,
                    pendingKeys = current.pendingKeys + key,
                    error = null,
                )
            }
            try {
                val canonical = if (archiveSession) {
                    api.setSessionArchived(key, archived)
                    null
                } else {
                    api.updateSidebarPreferences(previousSidebar, visibleProposal, { isCurrentSession(expectedSessionGeneration) })
                }
                var canonicalSnapshot: SidebarStartupSnapshot? = null
                val committed = updateStateIfCurrent(expectedSessionGeneration) { current ->
                    val sessions = if (archiveSession) {
                        // 归档确认后，禁止提交在确认前启动的会话列表响应。
                        refreshGeneration.incrementAndGet()
                        current.sessions.map { if (it.key == key) it.copy(archived = archived) else it }
                    } else current.sessions
                    val sidebar = canonical ?: current.sidebar
                    canonicalSnapshot = normalizeSidebarSnapshot(sessions, sidebar)
                    current.copy(
                        sessions = sessions,
                        sidebar = sidebar,
                        refreshing = if (archiveSession) false else current.refreshing,
                    )
                }
                if (committed) {
                    val profileId = profileProvider?.currentProfileId() ?: synchronized(stateLock) { activeProfileId }
                    if (profileId != null) {
                        canonicalSnapshot?.let { snapshot ->
                            persistVisibleSnapshot(expectedSessionGeneration, profileId, snapshot)
                        }
                    }
                }
            } catch (error: CancellationException) {
                // 协程取消也要回滚仍由本请求持有的 optimistic 快照，然后继续传播取消。
                rollbackSidebarMutation(expectedSessionGeneration, visibleProposal, previousSidebar, error = null)
                throw error
            } catch (error: Exception) {
                rollbackSidebarMutation(
                    expectedSessionGeneration = expectedSessionGeneration,
                    proposed = visibleProposal,
                    previous = previousSidebar,
                    error = error.message ?: "sidebar_update_failed",
                )
                if (error is GatewayException.MutationDeliveryUnknown) requestRefresh(expectedSessionGeneration)
            } finally {
                // reset 后旧 mutation 的 finally 不能触碰新会话的 pending 状态。
                setPending(key, false, expectedSessionGeneration)
            }
        }
    }

    /**
     * 只在当前状态仍等于本请求的 optimistic 快照时回滚；若并发 refresh 已提交更权威的新状态，
     * 失败请求只能报告错误，不能用旧 previous 覆盖新快照。
     */
    private fun rollbackSidebarMutation(
        expectedSessionGeneration: Long,
        proposed: SidebarStatePayload,
        previous: SidebarStatePayload,
        error: String?,
    ) {
        updateStateIfCurrent(expectedSessionGeneration) { current ->
            current.copy(
                sidebar = if (current.sidebar == proposed) previous else current.sidebar,
                error = error ?: current.error,
            )
        }
    }

    /**
     * 先在状态锁内登记最新规范快照，再在独立 Mutex 中执行 Room 写入。写入前再次核对会话、
     * profile 和快照代次，确保 reset、账号切换或更新快照已经发生时，旧协程只能退出。
     */
    private suspend fun persistVisibleSnapshot(
        expectedSessionGeneration: Long,
        profileId: String,
        snapshot: SidebarStartupSnapshot,
        expectedRefreshGeneration: Long? = null,
    ) {
        val snapshotGeneration = synchronized(stateLock) {
            // 删除可在刷新结果发布后、缓存登记前发生；必须在同一锁内淘汰旧的刷新请求。
            if (sessionGeneration.get() != expectedSessionGeneration ||
                (expectedRefreshGeneration != null && expectedRefreshGeneration != refreshGeneration.get())
            ) return
            val changed = activeProfileId != profileId || visibleSnapshot != snapshot
            if (!changed) return
            activeProfileId = profileId
            visibleSnapshot = snapshot
            visibleSnapshotGeneration += 1L
            visibleSnapshotGeneration
        }
        val cacheStore = startupCacheStore ?: return

        cacheWriteMutex.withLock {
            val canWrite = synchronized(stateLock) {
                sessionGeneration.get() == expectedSessionGeneration &&
                    activeProfileId == profileId &&
                    visibleSnapshotGeneration == snapshotGeneration &&
                    visibleSnapshot == snapshot
            }
            if (!canWrite) return@withLock
            runCatching {
                cacheStore.saveSidebar(
                    profileId,
                    snapshot,
                    snapshot.hashCode().toString(),
                )
            }
            // 缓存写失败不能把成功的远端刷新或 mutation 变成用户可见错误。
        }
    }

    override fun markRead(chatId: String?) {
        synchronized(stateLock) {
            if (visibleChatId != chatId) sentReadReport = null
            visibleChatId = chatId
            if (chatId != null) {
                if (pendingReplyReminder?.chatId == chatId) pendingReplyReminder = null
                // 用户已进入会话，即使对账尚未完成，也不能在离开后把这批历史再点亮。
                recoveryActivityBaseline.remove(chatId)
                pendingUnreadReports.remove(chatId)
                if (sharedUnreadKeys != null) {
                    syncSharedUnreadLocked()
                    return
                }
                unreadActivityVersions.remove(chatId)
                val current = mutableState.value
                val keysToClear = current.sessions
                    .filter { it.chatId == chatId }
                    .mapTo(mutableSetOf(), ChatSummary::key)
                keysToClear.forEach { key ->
                    previewJobs.remove(key)?.cancel()
                    fetchedPreviewStamps.remove(key)
                }
                mutableState.value = current.copy(
                    unreadChatIds = current.unreadChatIds - chatId,
                    latestMessagePreviews = current.latestMessagePreviews - keysToClear,
                )
            }
        }
    }

    override fun setReplyRemindersEnabled(enabled: Boolean) {
        synchronized(stateLock) {
            replyRemindersEnabled = enabled
            // 离开阅读场景后丢弃尚未验证的候选；在途历史读取仍可填充未读列表的摘要。
            if (!enabled) pendingReplyReminder = null
        }
    }

    /** 实时事件只维护列表级活动，不读取 Chat feature 的时间线状态。 */
    private fun handleActivityEvent(event: InboundEvent) {
        when (event) {
            is InboundEvent.Ready -> synchronized(stateLock) {
                // 新连接等完整快照，丢弃上一条连接上未确认的提交，避免重新点亮已读。
                pendingUnreadReports.clear()
                sentUnreadReports.clear()
                sentReadReport = null
                pendingReplyReminder = null
            }
            is InboundEvent.ActiveDialogues -> {
                val needsCatalog = synchronized(stateLock) {
                    val keys = event.rows.filter { it.unread }.mapTo(mutableSetOf()) { it.key }
                    sharedUnreadKeys = keys
                    recoveryActivityBaseline.clear()
                    sentUnreadReports.removeAll(keys)
                    if (sentReadReport !in keys) sentReadReport = null
                    val current = mutableState.value
                    mutableState.value = current.copy(unreadChatIds = unreadChatIds(current.sessions, keys))
                    syncSharedUnreadLocked()
                    syncUnreadLatestPreviewsLocked(sessionGeneration.get())
                    keys.any { key -> current.sessions.none { it.key == key } }
                }
                if (needsCatalog) scheduleActivityRefresh()
            }
            InboundEvent.SessionsChanged,
            InboundEvent.SidebarStateUpdated -> scheduleActivityRefresh()
            is InboundEvent.MessageAccepted -> {
                // 只在 Gateway 宣告 owner 或明确启动回合时标为运行中，单纯接收不代表正在执行。
                if (event.activeTurnId != null || (event.startsTurn == true && !event.waitingForModel)) {
                    updateActivity(event.chatId, running = true, completed = false)
                }
                scheduleActivityRefresh()
            }
            is InboundEvent.UserMessage -> {
                if (event.activeTurnId != null || (event.startsTurn == true && !event.waitingForModel)) {
                    updateActivity(event.chatId, running = true, completed = false)
                }
                scheduleActivityRefresh()
            }
            is InboundEvent.GoalStatus -> {
                if (event.status != "running" && event.status != "idle") return
                val running = event.status == "running"
                updateActivity(event.chatId, running = running, completed = !running)
                if (!running) scheduleActivityRefresh()
            }
            is InboundEvent.TurnEnd -> {
                updateActivity(event.chatId, running = false, completed = true)
                scheduleActivityRefresh()
            }
            is InboundEvent.SessionUpdated -> {
                // session_updated 会广播给所有 WebUI 连接，是未 attach 会话更新列表顺序的关键事件。
                // thread 表示消息时间线已落盘，等价于一次终态活动；metadata 仅刷新标题/配置，
                // 不能错误地点亮未读或清除可能仍在运行的 spinner。
                if (event.scope.equals("thread", ignoreCase = true)) {
                    updateActivity(event.chatId, running = false, completed = true, reportReply = true)
                }
                scheduleActivityRefresh()
            }
            else -> Unit
        }
    }

    /** running 与 unread 在同一锁内转换，避免用户选中和 turn_end 同时到达时留下幽灵未读点。 */
    private fun updateActivity(chatId: String, running: Boolean, completed: Boolean, reportReply: Boolean = false) {
        synchronized(stateLock) {
            activityGeneration.incrementAndGet()
            pendingActivityOverrides[chatId] = running
            val current = mutableState.value
            val runningIds = if (running) current.runningChatIds + chatId else current.runningChatIds - chatId
            val unreadIds = when {
                completed && visibleChatId != chatId && (sharedUnreadKeys == null || reportReply) -> {
                    if (replyRemindersEnabled && pendingReplyReminder?.chatId != chatId) {
                        // 在实时广播到达时取基线，后续目录刷新可能已包含这条回复，不能再拿刷新结果作基线。
                        val activity = current.sessions.firstOrNull { it.chatId == chatId }?.conversationActivityMs
                        pendingReplyReminder = PendingReplyReminder(chatId, latestReplyTimes[chatId] ?: activity ?: 0L)
                    }
                    unreadActivityVersions[chatId] = (unreadActivityVersions[chatId] ?: 0L) + 1L
                    // 公共 thread 广播只负责上报变化；胶囊等 Gateway 回显，避免两套未读状态。
                    if (reportReply) pendingUnreadReports.add(chatId)
                    if (sharedUnreadKeys == null) current.unreadChatIds + chatId else current.unreadChatIds
                }
                // 新一轮开始时保留之前未读的结果，只有真正打开会话才消除提示。
                else -> current.unreadChatIds
            }
            mutableState.value = current.copy(
                runningChatIds = runningIds,
                unreadChatIds = unreadIds,
            )
            syncSharedUnreadLocked()
            syncUnreadLatestPreviewsLocked(sessionGeneration.get())
        }
    }

    /** 调用者持有 stateLock；只向已确认存在的会话上报，绝不重放已在本机读过的未读事件。 */
    private fun syncSharedUnreadLocked() {
        val shared = sharedUnreadKeys ?: return
        val state = mutableState.value
        if (state.source != SidebarSnapshotSource.REMOTE) return
        val visible = state.sessions.firstOrNull { it.chatId == visibleChatId && !it.archived }
        if (visible != null && visible.key != sentReadReport &&
            (visible.key in shared || visible.key in sentUnreadReports) && updateDialogueUnread(visible.key, false)
        ) {
            sentReadReport = visible.key
        }
        if (pendingUnreadReports.isEmpty()) return
        state.sessions.forEach { session ->
            if (session.chatId !in pendingUnreadReports) return@forEach
            if (session.archived || session.chatId == visibleChatId) {
                pendingUnreadReports.remove(session.chatId)
            } else if (updateDialogueUnread(session.key, true)) {
                pendingUnreadReports.remove(session.chatId)
                if (session.key !in shared) sentUnreadReports.add(session.key)
            }
        }
    }

    private fun unreadChatIds(sessions: List<ChatSummary>, unreadKeys: Set<String>): Set<String> =
        sessions.filter { it.key in unreadKeys }.mapTo(mutableSetOf(), ChatSummary::chatId)

    /**
     * 按当前未读集合增量同步每个未读会话的末条消息预览（必须在 [stateLock] 内调用）。
     *
     * 已读或已移除的会话会立即取消在途请求并清理缓存；正在执行的会话与无未读会话零网络开销。
     */
    private fun syncUnreadLatestPreviewsLocked(expectedSessionGeneration: Long) {
        if (sessionGeneration.get() != expectedSessionGeneration) return
        val current = mutableState.value
        val unreadChatIds = current.unreadChatIds
        val unreadSessions = current.sessions.filter { it.chatId in unreadChatIds }
        val unreadKeys = unreadSessions.mapTo(mutableSetOf(), ChatSummary::key)

        unreadActivityVersions.keys.retainAll(unreadChatIds)
        latestReplyTimes.keys.retainAll(unreadChatIds)
        val staleKeys = previewJobs.keys.filter { it !in unreadKeys } +
            fetchedPreviewStamps.keys.filter { it !in unreadKeys }
        staleKeys.forEach { staleKey ->
            previewJobs.remove(staleKey)?.cancel()
            fetchedPreviewStamps.remove(staleKey)
        }
        if (current.latestMessagePreviews.keys.any { it !in unreadKeys }) {
            mutableState.value = current.copy(
                latestMessagePreviews = current.latestMessagePreviews.filterKeys { it in unreadKeys },
            )
        }

        unreadSessions.forEach { session ->
            val stamp = "${session.conversationActivityMs ?: 0L}:${session.updatedAt.orEmpty()}:${unreadActivityVersions[session.chatId] ?: 0L}"
            if (fetchedPreviewStamps[session.key] == stamp) return@forEach
            previewJobs.remove(session.key)?.cancel()
            fetchedPreviewStamps[session.key] = stamp
            lateinit var job: Job
            job = scope.launch {
                try {
                    val payload = api.readThreadTail(session.key, limit = 24)
                    val preview = extractLatestReplyPreview(payload)
                    val replyTime = latestPersistedReplyTime(payload)
                    synchronized(stateLock) {
                        if (sessionGeneration.get() == expectedSessionGeneration &&
                            fetchedPreviewStamps[session.key] == stamp
                        ) {
                            val latestState = mutableState.value
                            val stillUnread = latestState.sessions.any {
                                it.key == session.key && it.chatId in latestState.unreadChatIds
                            }
                            if (stillUnread) {
                                val nextPreviews = if (preview != null) {
                                    latestState.latestMessagePreviews + (session.key to preview)
                                } else {
                                    latestState.latestMessagePreviews - session.key
                                }
                                if (nextPreviews != latestState.latestMessagePreviews) {
                                    mutableState.value = latestState.copy(latestMessagePreviews = nextPreviews)
                                }
                                // 既有未读会话收到新回复时，未读集合不变也能提醒；只广播已落盘且比基线更新的回复。
                                val previousReplyTime = latestReplyTimes[session.chatId] ?: 0L
                                if (replyTime != null && replyTime > previousReplyTime) {
                                    latestReplyTimes[session.chatId] = replyTime
                                }
                                val candidate = pendingReplyReminder
                                if (candidate?.chatId == session.chatId) {
                                    pendingReplyReminder = null
                                    if (replyRemindersEnabled && !session.archived && visibleChatId != session.chatId &&
                                        replyTime != null && replyTime > maxOf(candidate.baselineMs, previousReplyTime)
                                    ) {
                                        mutableReplyReminders.tryEmit(session.key)
                                    }
                                }
                            }
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // 预览拉取失败仅回退显示单行标题并释放 stamp 以便后续重试，绝不向界面抛出错误。
                    synchronized(stateLock) {
                        if (sessionGeneration.get() == expectedSessionGeneration &&
                            fetchedPreviewStamps[session.key] == stamp
                        ) {
                            fetchedPreviewStamps.remove(session.key)
                        }
                    }
                } finally {
                    synchronized(stateLock) {
                        if (previewJobs[session.key] === job) {
                            previewJobs.remove(session.key)
                        }
                    }
                }
            }
            previewJobs[session.key] = job
        }
    }

    /** 广播只请求补读，不取消已经在途的快照；reset 与请求登记共用同一状态锁。 */
    private fun scheduleActivityRefresh() {
        requestRefresh(sessionGeneration.get())
    }

    private fun requestRefresh(expectedSessionGeneration: Long) {
        synchronized(stateLock) {
            if (isCurrentSession(expectedSessionGeneration)) activityRefreshes.trySend(expectedSessionGeneration)
        }
    }

    private fun isCurrentSession(expectedSessionGeneration: Long): Boolean =
        sessionGeneration.get() == expectedSessionGeneration

    private fun updateStateIfCurrent(
        expectedSessionGeneration: Long,
        canWrite: () -> Boolean = { true },
        transform: (SidebarUiState) -> SidebarUiState,
    ): Boolean = synchronized(stateLock) {
        if (sessionGeneration.get() != expectedSessionGeneration || !canWrite()) {
            false
        } else {
            mutableState.value = transform(mutableState.value)
            true
        }
    }

    private fun setPending(key: String, pending: Boolean, expectedSessionGeneration: Long) {
        updateStateIfCurrent(expectedSessionGeneration) { current ->
            current.copy(
                pendingKeys = current.pendingKeys.toMutableSet().apply {
                    if (pending) add(key) else remove(key)
                },
            )
        }
    }
}

private fun SessionRow.toSummary(): ChatSummary {
    val split = key.indexOf(':')
    val derivedChannel = if (split < 0) "" else key.substring(0, split)
    val derivedChatId = if (split < 0) key else key.substring(split + 1)
    return ChatSummary(
        key = key,
        channel = channel.takeIf { it.isNotBlank() && it != "webui" } ?: derivedChannel,
        chatId = chatId ?: derivedChatId,
        createdAt = createdAt,
        updatedAt = updatedAt,
        title = title,
        preview = preview.orEmpty(),
        modelPreset = modelPreset,
        runStartedAt = runStartedAt,
        workspaceScope = workspaceScope,
        archived = archived,
        conversationActivityMs = conversationActivityMs,
    )
}

private fun SidebarStatePayload.withoutSession(key: String) = copy(
    pinnedKeys = pinnedKeys - key,
    titleOverrides = titleOverrides - key,
    tagsByKey = tagsByKey - key,
)


/**
 * 生成只包含稳定字段的启动快照。运行中状态来自 HTTP/WebSocket 活动信号，不进入磁盘；
 * updatedAt 仅是 Sidebar 设置写入时间，也不应导致内容相同的快照反复替换。
 */
private fun normalizeSidebarSnapshot(
    sessions: List<ChatSummary>,
    sidebar: SidebarStatePayload,
): SidebarStartupSnapshot = SidebarStartupSnapshot(
    sessions = sessions
        .associateBy(ChatSummary::key)
        .values
        .map { it.copy(runStartedAt = null) }
        .sortedBy(ChatSummary::key),
    sidebar = sidebar.copy(
        pinnedKeys = sidebar.pinnedKeys.distinct().sorted(),
        titleOverrides = sidebar.titleOverrides.toSortedMap(),
        projectNameOverrides = sidebar.projectNameOverrides.toSortedMap(),
        tagsByKey = sidebar.tagsByKey
            .mapValues { (_, tags) -> tags.distinct().sorted() }
            .toSortedMap(),
        collapsedGroups = sidebar.collapsedGroups.toSortedMap(),
        updatedAt = null,
    ),
)
