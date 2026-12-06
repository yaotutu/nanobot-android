package com.nanobot.android.feature.sidebar

import kotlinx.coroutines.CancellationException
import com.nanobot.android.core.model.ChatSummary
import com.nanobot.android.core.model.GatewayProfileProvider
import com.nanobot.android.core.model.InboundEvent
import com.nanobot.android.core.model.SessionDeleteResult
import com.nanobot.android.core.model.SessionRow
import com.nanobot.android.core.model.SessionsPayload
import com.nanobot.android.core.model.SidebarStatePayload
import com.nanobot.android.core.network.GatewayApiClient
import com.nanobot.android.core.persistence.ComposerDraftDao
import com.nanobot.android.core.persistence.SidebarStartupSnapshot
import com.nanobot.android.core.persistence.StartupCacheStore
import com.nanobot.android.core.transport.NanobotTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

interface SidebarRepository {
    val state: StateFlow<SidebarUiState>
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
    /** 更新当前正在阅读的会话；选中会话必须立即清除未读标记。 */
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
    /** 非当前会话在 turn 结束后留下的活动标记；进入该会话后立即清除。 */
    val unreadChatIds: Set<String> = emptySet(),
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
    private val json: Json,
    private val mutationRequest: suspend (String, JsonObject) -> JsonElement,
    activityEvents: Flow<InboundEvent>,
    @Suppress("UNUSED_PARAMETER") collectorMarker: Unit,
) : SidebarRepository {
    @Inject
    constructor(
        api: GatewayApiClient,
        transport: NanobotTransport,
        startupCacheStore: StartupCacheStore,
        profileProvider: GatewayProfileProvider,
        composerDraftDao: ComposerDraftDao,
        json: Json,
    ) : this(api, startupCacheStore, profileProvider, composerDraftDao, json, transport::requestWebUiMutation, transport.events, Unit)

    /** 测试可注入可控 Flow；缓存依赖为空时保持原有纯 HTTP 契约测试无需构造 Room。 */
    internal constructor(
        api: GatewayApiClient,
        activityEvents: Flow<InboundEvent> = emptyFlow(),
        startupCacheStore: StartupCacheStore? = null,
        profileProvider: GatewayProfileProvider? = null,
        json: Json,
        mutationRequest: suspend (String, JsonObject) -> JsonElement,
    ) : this(api, startupCacheStore, profileProvider, null, json, mutationRequest, activityEvents, Unit)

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
    /** 仅在 [stateLock] 内读写，确保“会话变为可见并清未读”与 turn_end 判定不可交错。 */
    private var visibleChatId: String? = null
    private var activityRefreshJob: Job? = null
    /** 仅在 stateLock 内读写；用于比较远端规范快照，避免相等数据触发列表对象替换和滚动跳动。 */
    private var visibleSnapshot: SidebarStartupSnapshot? = null
    private var activeProfileId: String? = null
    private var visibleSnapshotGeneration = 0L

    init {
        scope.launch { activityEvents.collect(::handleActivityEvent) }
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

    private suspend fun refreshForSession(expectedSessionGeneration: Long) {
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
            val (sessions, sidebar) = coroutineScope {
                val sessionsRequest = async { api.get<SessionsPayload>("/api/sessions") }
                val sidebarRequest = async { api.get<SidebarStatePayload>("/api/webui/sidebar-state") }
                sessionsRequest.await() to sidebarRequest.await()
            }
            val summaries = sessions.sessions.map(SessionRow::toSummary)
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
                current.copy(
                    sessions = if (snapshotUnchanged) current.sessions else summaries,
                    // mutation pending 期间服务端 GET 可能仍是旧值，不能把已在本地生效的 optimistic
                    // Sidebar 快照顶回去；mutation 响应会随后提交服务端规范化结果。
                    sidebar = if (current.pendingKeys.isNotEmpty() || snapshotUnchanged) {
                        current.sidebar
                    } else {
                        sidebar
                    },
                    // 未收到实时事件的会话可由 run_started_at 补齐冷启动状态；尚未被 HTTP 确认的
                    // 实时结论继续覆盖快照。两者一旦一致便释放覆盖，避免旧终态阻止未来外部 turn
                    // 通过 run_started_at 重新显示运行中状态。
                    runningChatIds = if (requestActivityGeneration == activityGeneration.get()) {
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
                    },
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
        current.copy(pinnedKeys = pinned.toList(), archivedKeys = current.archivedKeys - key)
    }

    override suspend fun toggleArchived(key: String) = mutate(key) { current ->
        val archived = current.archivedKeys.toMutableSet().apply {
            if (!add(key)) remove(key)
        }
        current.copy(
            archivedKeys = archived.toList(),
            pinnedKeys = if (key in archived) current.pinnedKeys - key else current.pinnedKeys,
        )
    }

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
                // Gateway 将写入限定为已认证 WebSocket action，路径字符保持在 JSON 字符串中。
                val response = mutationRequest("session.delete", buildJsonObject {
                    put("key", key)
                    if (deleteAutomations) put("delete_automations", true)
                })
                json.decodeFromJsonElement(SessionDeleteResult.serializer(), response)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                updateStateIfCurrent(expectedSessionGeneration) { current ->
                    current.copy(error = error.message ?: "session_delete_failed")
                }
                return@withLock false
            }
            if (!result.deleted) return@withLock false

            // 删除已经在 Gateway 提交。先使旧列表请求失效并移除会话，即使后续整理失败也不回滚。
            var cleaned: Pair<SidebarStatePayload, SidebarStartupSnapshot>? = null
            updateStateIfCurrent(expectedSessionGeneration) { current ->
                refreshGeneration.incrementAndGet()
                // 已登记、还在等待写入锁的旧缓存也随删除失效。
                visibleSnapshotGeneration += 1L
                if (chatId != null) pendingActivityOverrides.remove(chatId)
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
                )
            }
            val (metadata, snapshot) = cleaned ?: return@withLock true

            // 清理捕获的身份和会话；Room 只保留空哨兵，以阻止 UI 切回其他会话时的迟到草稿保存。
            if (profileId != null) {
                afterConfirmedDelete { composerDraftDao?.retireSession(profileId, key, chatId) }
                afterConfirmedDelete { startupCacheStore?.retireChatThread(profileId, key) }
                persistVisibleSnapshot(expectedSessionGeneration, profileId, snapshot)
            }

            if (isCurrentSession(expectedSessionGeneration)) {
                afterConfirmedDelete {
                    val canonical = updateSidebarState(metadata)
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

    /** Sidebar 的读快照仍走 HTTP，所有写入共用 Gateway 定义的对象载荷。 */
    private suspend fun updateSidebarState(state: SidebarStatePayload): SidebarStatePayload {
        val encodedState = json.encodeToJsonElement(SidebarStatePayload.serializer(), state).jsonObject
        // 取消最后一条归档会得到默认空集合，通用编码器会省略该字段。旧版 Gateway 将省略
        // 解释为保留当前归档列表，因此需要在写入边界明确发送空数组。
        val archiveKeys = JsonArray(state.archivedKeys.map(::JsonPrimitive))
        val response = mutationRequest("sidebar.update", buildJsonObject {
            put("state", JsonObject(encodedState + ("archived_keys" to archiveKeys)))
        })
        return json.decodeFromJsonElement(SidebarStatePayload.serializer(), response)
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
            activityRefreshJob?.cancel()
            activityRefreshJob = null
            visibleChatId = null
            pendingActivityOverrides.clear()
            activeProfileId = null
            visibleSnapshot = null
            visibleSnapshotGeneration += 1L
            mutableState.value = SidebarUiState()
        }
    }

    private suspend fun mutate(key: String, transform: (SidebarStatePayload) -> SidebarStatePayload) {
        mutationMutex.withLock {
            val expectedSessionGeneration = sessionGeneration.get()
            if (!isCurrentSession(expectedSessionGeneration)) return@withLock

            val previousSidebar = mutableState.value.sidebar
            val proposed = transform(previousSidebar).copy(updatedAt = null)
            // 先把目标状态和 pending 一次性提交，列表立即移动/更新；用户能看到操作已受理，
            // 同一行也会被禁用，避免重复触发。网络失败时再按身份边界回滚。
            updateStateIfCurrent(expectedSessionGeneration) { current ->
                current.copy(
                    sidebar = proposed,
                    pendingKeys = current.pendingKeys + key,
                    error = null,
                )
            }
            try {
                val canonical = updateSidebarState(proposed)
                var canonicalSnapshot: SidebarStartupSnapshot? = null
                val committed = updateStateIfCurrent(expectedSessionGeneration) { current ->
                    canonicalSnapshot = normalizeSidebarSnapshot(current.sessions, canonical)
                    current.copy(sidebar = canonical)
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
                rollbackSidebarMutation(expectedSessionGeneration, proposed, previousSidebar, error = null)
                throw error
            } catch (error: Exception) {
                rollbackSidebarMutation(
                    expectedSessionGeneration = expectedSessionGeneration,
                    proposed = proposed,
                    previous = previousSidebar,
                    error = error.message ?: "sidebar_update_failed",
                )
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
            visibleChatId = chatId
            if (chatId != null) {
                mutableState.value = mutableState.value.copy(
                    unreadChatIds = mutableState.value.unreadChatIds - chatId,
                )
            }
        }
    }

    /** 实时事件只维护列表级活动，不读取 Chat feature 的时间线状态。 */
    private fun handleActivityEvent(event: InboundEvent) {
        when (event) {
            is InboundEvent.MessageAccepted -> {
                updateActivity(event.chatId, running = true, completed = false)
                scheduleActivityRefresh()
            }
            is InboundEvent.GoalStatus -> {
                val running = !event.status.equals("idle", ignoreCase = true)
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
                    updateActivity(event.chatId, running = false, completed = true)
                }
                scheduleActivityRefresh()
            }
            else -> Unit
        }
    }

    /** running 与 unread 在同一锁内转换，避免用户选中和 turn_end 同时到达时留下幽灵未读点。 */
    private fun updateActivity(chatId: String, running: Boolean, completed: Boolean) {
        synchronized(stateLock) {
            activityGeneration.incrementAndGet()
            pendingActivityOverrides[chatId] = running
            val current = mutableState.value
            val runningIds = if (running) current.runningChatIds + chatId else current.runningChatIds - chatId
            val unreadIds = when {
                completed && visibleChatId != chatId -> current.unreadChatIds + chatId
                // 新一轮开始时保留之前未读的结果，只有真正打开会话才消除提示。
                else -> current.unreadChatIds
            }
            mutableState.value = current.copy(
                runningChatIds = runningIds,
                unreadChatIds = unreadIds,
            )
        }
    }

    /** 合并同一 turn 的 goal_status/turn_end，避免为一次完成连续刷新会话列表。 */
    private fun scheduleActivityRefresh() {
        synchronized(stateLock) {
            activityRefreshJob?.cancel()
            val expectedSessionGeneration = sessionGeneration.get()
            activityRefreshJob = scope.launch {
                delay(200)
                refreshForSession(expectedSessionGeneration)
            }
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
    )
}

private fun SidebarStatePayload.withoutSession(key: String) = copy(
    pinnedKeys = pinnedKeys - key,
    archivedKeys = archivedKeys - key,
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
        archivedKeys = sidebar.archivedKeys.distinct().sorted(),
        titleOverrides = sidebar.titleOverrides.toSortedMap(),
        projectNameOverrides = sidebar.projectNameOverrides.toSortedMap(),
        tagsByKey = sidebar.tagsByKey
            .mapValues { (_, tags) -> tags.distinct().sorted() }
            .toSortedMap(),
        collapsedGroups = sidebar.collapsedGroups.toSortedMap(),
        updatedAt = null,
    ),
)
