package com.nanobot.android.feature.sidebar

import com.nanobot.android.core.model.ChatSummary
import com.nanobot.android.core.model.extractLatestReplyPreview
import com.nanobot.android.core.model.GatewayProfileProvider
import com.nanobot.android.core.model.InboundEvent
import com.nanobot.android.core.model.WebUiThreadPayload
import com.nanobot.android.core.model.SidebarStatePayload
import com.nanobot.android.core.network.ApiCredentialProvider
import com.nanobot.android.core.network.GatewayEndpointProvider
import com.nanobot.android.core.network.GatewayApiClient
import com.nanobot.android.core.persistence.SidebarStartupSnapshot
import com.nanobot.android.core.persistence.StartupCacheStore
import com.nanobot.android.core.persistence.StoredChatThreadSnapshot
import com.nanobot.android.core.persistence.StoredSidebarStartupSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class SidebarRepositoryTest {
    private lateinit var server: MockWebServer
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun cachedSnapshotRendersBeforeNetworkAndEquivalentRemoteDataKeepsListIdentity() = runBlocking {
        val cached = SidebarStartupSnapshot(
            sessions = listOf(ChatSummary("webui:cached", "webui", "cached", title = "Cached")),
            sidebar = SidebarStatePayload(pinnedKeys = listOf("webui:cached")),
        )
        val cache = FakeStartupCacheStore().apply { sidebarByProfile["profile-a"] = cached }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                // 运行时间和设置更新时间都是瞬态字段；它们变化不能替换已展示列表或重写 Room。
                "/api/sessions" -> jsonResponse(
                    """{"sessions":[{"key":"webui:cached","chat_id":"cached","title":"Cached","run_started_at":99.25}]}""",
                )
                "/api/webui/sidebar-state" -> jsonResponse(
                    """{"schema_version":1,"pinned_keys":["webui:cached"],"updated_at":"2026-08-26T10:00:00Z"}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(
            startupCacheStore = cache,
            profileProvider = FixedProfileProvider("profile-a"),
        )

        repository.restoreCached("profile-a")
        val cachedState = repository.state.value
        val cachedList = cachedState.sessions
        assertEquals(SidebarSnapshotSource.CACHE, cachedState.source)
        assertEquals(listOf("webui:cached"), cachedList.map(ChatSummary::key))

        repository.refresh()

        assertEquals(SidebarSnapshotSource.REMOTE, repository.state.value.source)
        assertSame(cachedList, repository.state.value.sessions)
        assertEquals(0, cache.sidebarSaveCount)
    }

    @Test
    fun remoteFailureKeepsCacheAndChangedRemoteSnapshotIsNormalizedBeforeSaving() = runBlocking {
        val cached = SidebarStartupSnapshot(
            sessions = listOf(ChatSummary("webui:cached", "webui", "cached", title = "Cached")),
            sidebar = SidebarStatePayload(),
        )
        val cache = FakeStartupCacheStore().apply { sidebarByProfile["profile-a"] = cached }
        val failRemote = AtomicBoolean(true)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (failRemote.get()) return MockResponse().setResponseCode(503).setBody("offline")
                return when (request.path) {
                    "/api/sessions" -> jsonResponse(
                        """{"sessions":[{"key":"webui:new","chat_id":"new","title":"New","run_started_at":123.5}]}""",
                    )
                    "/api/webui/sidebar-state" -> jsonResponse(
                        """{"schema_version":1,"pinned_keys":["webui:new","webui:new"],"updated_at":"2026-08-26T11:00:00Z"}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val repository = newRepository(
            startupCacheStore = cache,
            profileProvider = FixedProfileProvider("profile-a"),
        )
        repository.restoreCached("profile-a")

        repository.refresh()
        assertEquals(listOf("webui:cached"), repository.state.value.sessions.map(ChatSummary::key))
        assertEquals(SidebarSnapshotSource.CACHE, repository.state.value.source)
        assertTrue(repository.state.value.error != null)

        failRemote.set(false)
        repository.refresh()
        val saved = cache.sidebarByProfile.getValue("profile-a")
        assertEquals(listOf("webui:new"), repository.state.value.sessions.map(ChatSummary::key))
        assertEquals(SidebarSnapshotSource.REMOTE, repository.state.value.source)
        assertEquals(1, cache.sidebarSaveCount)
        assertEquals(null, saved.sessions.single().runStartedAt)
        assertEquals(listOf("webui:new"), saved.sidebar.pinnedKeys)
        assertEquals(null, saved.sidebar.updatedAt)
    }

    @Test
    fun broadcastDuringRefreshRequestsOneFollowUp() = runBlocking {
        val firstSessionsStarted = CountDownLatch(1)
        val sessionRequestCount = AtomicInteger(0)
        val events = MutableSharedFlow<InboundEvent>()

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> {
                    if (sessionRequestCount.incrementAndGet() == 1) {
                        firstSessionsStarted.countDown()
                        jsonResponse("""{"sessions":[{"key":"webui:old","title":"Old"}]}""")
                            .setBodyDelay(500, TimeUnit.MILLISECONDS)
                    } else {
                        jsonResponse("""{"sessions":[{"key":"webui:new","title":"New"}]}""")
                    }
                }
                "/api/webui/sidebar-state" -> jsonResponse("""{"schema_version":1}""")
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = newRepository(events)
        withTimeout(2_000) { events.subscriptionCount.first { it > 0 } }
        events.emit(InboundEvent.SidebarStateUpdated)
        assertTrue(firstSessionsStarted.await(2, TimeUnit.SECONDS))

        // 新广播发生在首轮请求进行中；首轮应能提交，之后只补读一轮。
        repeat(3) { events.emit(InboundEvent.SidebarStateUpdated) }
        awaitSidebarState(repository) { it.sessions.singleOrNull()?.key == "webui:old" }
        awaitSidebarState(repository) { it.sessions.singleOrNull()?.key == "webui:new" }
        assertEquals(2, sessionRequestCount.get())
    }

    @Test
    fun firstRenameSendsAndKeepsTitleOverride() = runBlocking {
        server.enqueue(jsonResponse("""{"session_order":["webui:other"],"workbench":{"layout":"test"}}"""))
        val key = "websocket:rename-test"
        val repository = newRepository(mutationRequest = { action, payload ->
            assertEquals("sidebar.update", action)
            val proposed = requireNotNull(payload["state"])
            assertEquals(json.parseToJsonElement("""["webui:other"]"""), (proposed as JsonObject)["session_order"])
            assertEquals(json.parseToJsonElement("""{"layout":"test"}"""), proposed["workbench"])
            val state = json.decodeFromJsonElement(SidebarStatePayload.serializer(), proposed)
            // 首次改名没有旧 override；新标题仍须进入 Gateway 请求，不能在本地被删掉。
            assertEquals(mapOf(key to "测试标题"), state.titleOverrides)
            proposed
        })

        repository.renameSession(key, " 测试标题 ")

        assertEquals("测试标题", repository.state.value.sidebar.titleOverrides[key])
        assertTrue(repository.state.value.pendingKeys.isEmpty())
    }

    @Test
    fun mutationFailureClearsPendingKeyAndExposesError() = runBlocking {
        server.enqueue(jsonResponse("{}"))
        val key = "webui:folder /中文"
        val requests = mutableListOf<Pair<String, JsonObject>>()
        val repository = newRepository(mutationRequest = { action, payload ->
            requests += action to payload
            error("forced sidebar update failure")
        })
        repository.togglePinned(key)

        // 请求失败时，乐观操作不能把 pending 标记遗留在状态中；同时要把
        // 服务端返回的可诊断错误暴露给 UI，而不是吞掉异常后假装成功。
        assertTrue(repository.state.value.pendingKeys.isEmpty())
        assertEquals("forced sidebar update failure", repository.state.value.error)
        assertEquals(SidebarStatePayload(), repository.state.value.sidebar)

        val (action, payload) = requests.single()
        assertEquals("sidebar.update", action)
        val proposedState = json.decodeFromJsonElement(
            SidebarStatePayload.serializer(),
            requireNotNull(payload["state"]),
        )
        // 中文和斜杠作为对象载荷保留，不经过 HTTP 查询字符串。
        assertEquals(listOf(key), proposedState.pinnedKeys)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun resetInvalidatesLateMutationSuccessWithoutRefreshingOrRestoringState() = runBlocking {
        server.enqueue(jsonResponse("{}"))
        val key = "webui:late-mutation"
        val requestStarted = CountDownLatch(1)
        val releaseResponse = CountDownLatch(1)
        val repository = newRepository(mutationRequest = { action, _ ->
            assertEquals("sidebar.update", action)
            requestStarted.countDown()
            assertTrue(releaseResponse.await(2, TimeUnit.SECONDS))
            json.parseToJsonElement("""{"schema_version":1}""")
        })
        val mutation = async(Dispatchers.IO) { repository.togglePinned(key) }
        assertTrue(requestStarted.await(2, TimeUnit.SECONDS))

        // reset 代表退出当前账号；旧 mutation 完成后既不能恢复 pending/error，
        // 也不能因为成功而再次触发 refresh 填充旧账号的 Sidebar。
        repository.reset()
        releaseResponse.countDown()
        withTimeout(2_000) { mutation.await() }

        assertEquals(SidebarUiState(), repository.state.value)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun resetInvalidatesLateDeleteFailureWithoutWritingErrorOrClearingNewPendingState() = runBlocking {
        val key = "webui:late-delete"
        val requestStarted = CountDownLatch(1)
        val releaseResponse = CountDownLatch(1)
        val repository = newRepository(mutationRequest = { action, payload ->
            assertEquals("session.delete", action)
            assertEquals(JsonPrimitive(key), payload["key"])
            requestStarted.countDown()
            assertTrue(releaseResponse.await(2, TimeUnit.SECONDS))
            error("late delete failure")
        })
        val deletion = async(Dispatchers.IO) { repository.deleteSession(key) }
        assertTrue(requestStarted.await(2, TimeUnit.SECONDS))

        repository.reset()
        releaseResponse.countDown()
        withTimeout(2_000) { deletion.await() }

        // 旧 delete 的异常和 finally 都必须被 generation guard 丢弃，不能污染
        // reset 后的新会话状态，也不能误删新会话后来设置的 pending 标记。
        assertEquals(SidebarUiState(), repository.state.value)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun confirmedDeleteRemainsAppliedWhenSidebarMetadataUpdateFails() = runBlocking {
        val key = "webui:removed"
        val deleted = AtomicBoolean(false)
        val refreshed = AtomicInteger(0)
        val cache = FakeStartupCacheStore()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path?.substringBefore('?')) {
                "/api/sessions" -> {
                    refreshed.incrementAndGet()
                    if (deleted.get()) jsonResponse("""{"sessions":[{"key":"webui:keep"}]}""")
                    else jsonResponse("""{"sessions":[{"key":"webui:removed"},{"key":"webui:keep"}]}""")
                }
                "/api/webui/sidebar-state" -> jsonResponse("""{"pinned_keys":["webui:removed"]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(
            startupCacheStore = cache,
            profileProvider = FixedProfileProvider("profile-a"),
            mutationRequest = { action, payload ->
                when (action) {
                    "session.delete" -> {
                        assertEquals(JsonPrimitive(key), payload["key"])
                        deleted.set(true)
                        json.parseToJsonElement("""{"deleted":true}""")
                    }
                    "sidebar.update" -> error("forced metadata update failure")
                    else -> error("unexpected action $action")
                }
            },
        )
        repository.refresh()
        assertTrue(key in repository.state.value.sidebar.pinnedKeys)

        // Gateway 已永久删除会话；元数据失败仍应刷新列表并且只清理所属身份的本地记录。
        assertTrue(repository.deleteSession(key))
        assertEquals(2, refreshed.get())
        assertEquals(listOf("webui:keep"), repository.state.value.sessions.map { it.key })
        assertFalse(key in repository.state.value.sidebar.pinnedKeys)
        assertTrue(repository.state.value.pendingKeys.isEmpty())
        assertEquals(listOf("profile-a" to key), cache.deletedThreads)
        assertEquals(listOf("webui:keep"), cache.sidebarByProfile.getValue("profile-a").sessions.map { it.key })
    }

    @Test
    fun deleteSessionUsesWebSocketActionAndOptionalAutomationFlag() = runBlocking {
        val key = "webui:folder /中文?"
        val requests = mutableListOf<Pair<String, JsonObject>>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> jsonResponse("""{"sessions":[]}""")
                "/api/webui/sidebar-state" -> jsonResponse("""{"schema_version":1}""")
                else -> MockResponse().setResponseCode(404)
            }
        }

        val repository = newRepository(mutationRequest = { action, payload ->
            requests += action to payload
            when (action) {
                "session.delete" -> json.parseToJsonElement("""{"deleted":true}""")
                "sidebar.update" -> requireNotNull(payload["state"])
                else -> error("unexpected action $action")
            }
        })
        assertTrue(repository.deleteSession(key, deleteAutomations = true))

        // 删除和元数据更新分别使用服务端声明的动作，布尔值保持 JSON 类型。
        assertEquals(listOf("session.delete", "sidebar.update"), requests.map { it.first })
        assertEquals(JsonPrimitive(key), requests[0].second["key"])
        assertEquals(JsonPrimitive(true), requests[0].second["delete_automations"])
        assertTrue(requests[1].second["state"] is JsonObject)
        assertTrue(repository.state.value.pendingKeys.isEmpty())
    }

    @Test
    fun archiveUsesSessionMutationAndSurvivesLatestSnapshot() = runBlocking {
        val key = "webui:archive-test"
        var archived = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> jsonResponse("""{"sessions":[{"key":"$key","archived":$archived}]}""")
                // 旧偏好残留与新版明确的 false 冲突时，以会话字段为准。
                "/api/webui/sidebar-state" -> jsonResponse("""{"archived_keys":["$key"]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(mutationRequest = { action, payload ->
            assertEquals("sessions.archive", action)
            assertEquals(json.parseToJsonElement("""["$key"]"""), payload["keys"])
            archived = payload["archived"] == JsonPrimitive(true)
            json.parseToJsonElement("""{"ok":true}""")
        })

        repository.refresh()
        assertTrue(repository.state.value.sessions.filter { it.archived }.map { it.key }.isEmpty())
        repository.toggleArchived(key)
        repository.refresh()
        assertEquals(listOf(key), repository.state.value.sessions.filter { it.archived }.map { it.key })
        repository.toggleArchived(key)
        repository.refresh()
        assertTrue(repository.state.value.sessions.filter { it.archived }.map { it.key }.isEmpty())
    }

    @Test
    fun rejectedArchiveKeepsSessionVisibleBeforeAndAfterResponse() = runBlocking {
        val key = "webui:current-session"
        val requested = CompletableDeferred<Unit>()
        val reject = CompletableDeferred<Unit>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> jsonResponse("""{"sessions":[{"key":"$key","archived":false}]}""")
                "/api/webui/sidebar-state" -> jsonResponse("{}")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(mutationRequest = { action, _ ->
            assertEquals("sessions.archive", action)
            requested.complete(Unit)
            reject.await()
            error("unknown WebUI mutation action")
        })

        repository.refresh()
        val mutation = async { repository.toggleArchived(key) }
        try {
            withTimeout(2_000) { requested.await() }
            val pending = repository.state.value
            // 服务端确认前，Root 仍能从会话目录选中当前会话。
            assertTrue(key in pending.pendingKeys)
            assertFalse(pending.sessions.single().archived)
        } finally {
            reject.complete(Unit)
        }
        withTimeout(2_000) { mutation.await() }
        assertFalse(key in repository.state.value.sessions.filter { it.archived }.map { it.key })
        assertTrue(repository.state.value.pendingKeys.isEmpty())
        assertEquals("unknown WebUI mutation action", repository.state.value.error)
    }

    @Test
    fun togglePinnedUsesOptimisticStateAndCanonicalResponse() = runBlocking {
        val key = "webui:folder /中文"
        server.enqueue(jsonResponse("{}"))
        val requestStarted = CountDownLatch(1)
        val releaseResponse = CountDownLatch(1)
        val repository = newRepository(mutationRequest = { action, payload ->
            assertEquals("sidebar.update", action)
            requestStarted.countDown()
            releaseResponse.await(2, TimeUnit.SECONDS)
            requireNotNull(payload["state"])
        })
        val pinJob = async(Dispatchers.IO) { repository.togglePinned(key) }
        assertTrue(requestStarted.await(2, TimeUnit.SECONDS))
        assertEquals(listOf(key), repository.state.value.sidebar.pinnedKeys)
        assertTrue(key in repository.state.value.pendingKeys)
        releaseResponse.countDown()
        withTimeout(2_000) { pinJob.await() }
        assertFalse(repository.state.value.pendingKeys.contains(key))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun realtimeActivityRemainsAuthoritativeAcrossStaleHttpRefreshes() = runBlocking {
        val events = MutableSharedFlow<InboundEvent>(extraBufferCapacity = 8)
        val serverReportsRunning = AtomicBoolean(false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> {
                    val runStartedAt = if (serverReportsRunning.get()) ",\"run_started_at\":123.5" else ""
                    jsonResponse(
                        """{"sessions":[{"key":"webui:other-chat","chat_id":"other-chat"$runStartedAt}]}""",
                    )
                }
                "/api/webui/sidebar-state" -> jsonResponse("""{"schema_version":1}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(events)
        withTimeout(2_000) { events.subscriptionCount.first { it > 0 } }

        events.emit(InboundEvent.MessageAccepted(chatId = "other-chat", turnId = "turn-1", startsTurn = true))
        awaitSidebarState(repository) { "other-chat" in it.runningChatIds }
        // 开始事件已经明确 running，即使紧随其后的 sessions 快照尚未写入 run_started_at，
        // refresh 也不能让列表 spinner 闪退。
        repository.refresh()
        assertTrue("other-chat" in repository.state.value.runningChatIds)

        serverReportsRunning.set(true)
        // 服务端追上 running 后，实时覆盖应自动释放；否则同一会话未来由其他客户端启动的新 turn
        // 会被旧覆盖永久压制，手动 refresh 也无法重新显示运行中。
        repository.refresh()
        assertTrue("other-chat" in repository.state.value.runningChatIds)

        events.emit(InboundEvent.TurnEnd(chatId = "other-chat", turnId = "turn-1"))
        awaitSidebarState(repository) {
            "other-chat" !in it.runningChatIds && "other-chat" in it.unreadChatIds
        }
        // 结束事件已经明确 idle；服务端短暂滞留的 run_started_at 不能复活运行状态，未读也必须保留。
        repository.refresh()
        assertFalse("other-chat" in repository.state.value.runningChatIds)
        assertTrue("other-chat" in repository.state.value.unreadChatIds)

        serverReportsRunning.set(false)
        repository.refresh()
        assertFalse("other-chat" in repository.state.value.runningChatIds)

        // idle 快照追上并释放覆盖后，后续仅由 HTTP 暴露的外部运行状态必须可以再次生效。
        serverReportsRunning.set(true)
        repository.refresh()
        assertTrue("other-chat" in repository.state.value.runningChatIds)
    }

    @Test
    fun threadUpdateReportsUnreadAndSidebarFollowsGatewaySnapshots() = runBlocking {
        val key = "websocket:scheduled-chat"
        val chatId = "scheduled-chat"
        val events = MutableSharedFlow<InboundEvent>(extraBufferCapacity = 8)
        val reports = Channel<Pair<String, Boolean>>(Channel.UNLIMITED)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> jsonResponse("""{"sessions":[{"key":"$key","chat_id":"$chatId"}]}""")
                "/api/webui/sidebar-state" -> jsonResponse("""{"schema_version":1}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(events, updateDialogueUnread = { session, unread ->
            reports.trySend(session to unread).isSuccess
        })
        withTimeout(2_000) { events.subscriptionCount.first { it > 0 } }
        events.emit(InboundEvent.ActiveDialogues(emptyList()))
        events.emit(InboundEvent.SessionUpdated(chatId, scope = "thread"))

        // 回复广播可以比会话目录先到。只有 Gateway 确认对应会话后才显示未读。
        assertEquals(key to true, withTimeout(2_000) { reports.receive() })
        assertTrue(repository.state.value.unreadChatIds.isEmpty())
        val unreadSnapshot = InboundEvent.ActiveDialogues(listOf(InboundEvent.ActiveDialogueRow(key, unread = true)))
        events.emit(unreadSnapshot)
        awaitSidebarState(repository) { chatId in it.unreadChatIds }

        repository.markRead(chatId)
        assertEquals(key to false, withTimeout(2_000) { reports.receive() })
        assertTrue(chatId in repository.state.value.unreadChatIds)
        events.emit(InboundEvent.ActiveDialogues(emptyList()))
        awaitSidebarState(repository) { it.unreadChatIds.isEmpty() }

        // 其他设备上报的新未读同样可见，本机无需先收到该聊天的回复事件。
        repository.markRead(null)
        events.emit(unreadSnapshot)
        awaitSidebarState(repository) { chatId in it.unreadChatIds }
        events.emit(InboundEvent.ActiveDialogues(emptyList()))
        awaitSidebarState(repository) { it.unreadChatIds.isEmpty() }
        assertTrue(reports.tryReceive().isFailure)
    }

    @Test
    fun onlyNewPersistedRepliesProduceForegroundReminders() = runBlocking {
        val key = "webui:reply-chat"
        val chatId = "reply-chat"
        val events = MutableSharedFlow<InboundEvent>(extraBufferCapacity = 8)
        val replyTime = AtomicLong(1_000L)
        val snapshot = InboundEvent.ActiveDialogues(listOf(InboundEvent.ActiveDialogueRow(key, unread = true)))
        val threadUpdated = InboundEvent.SessionUpdated(chatId, scope = "thread")
        val reminders = Channel<String>(Channel.UNLIMITED)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> jsonResponse(
                    """{"sessions":[{"key":"$key","chat_id":"$chatId","conversation_activity_ms":1000}]}""",
                )
                "/api/webui/sidebar-state" -> jsonResponse("""{"schema_version":1}""")
                "/api/sessions/webui%3Areply-chat/webui-thread?limit=24&direction=latest" -> {
                    val revision = replyTime.get()
                    jsonResponse(
                        """{"schemaVersion":2,"projection":"events","events":[
                            {"event":"message","turn_id":"reply-$revision","created_at_ms":$revision,"text":"Reply $revision"}
                        ]}""".trimIndent(),
                    )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(events, updateDialogueUnread = { _, _ -> true })
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            repository.replyReminders.collect { reminders.send(it) }
        }
        try {
            withTimeout(2_000) { events.subscriptionCount.first { it > 0 } }
            repository.refresh()
            repository.setReplyRemindersEnabled(true)
            events.emit(InboundEvent.Ready("default", "test-client"))
            events.emit(snapshot)
            awaitSidebarState(repository) { it.latestMessagePreviews[key] == "Reply 1000" }
            assertTrue(reminders.tryReceive().isFailure)

            // 已确认的未读回复保持未读；仅历史失效广播或重复广播不能作为新回复提醒。
            events.emit(threadUpdated)
            assertEquals(null, withTimeoutOrNull(450) { reminders.receive() })
            replyTime.set(2_000L)
            events.emit(threadUpdated)
            assertEquals(key, withTimeout(2_000) { reminders.receive() })
            assertEquals(setOf(chatId), repository.state.value.unreadChatIds)

            // 背景刷新仍更新摘要与未读状态，重新进入阅读场景时没有提醒可重放。
            repository.setReplyRemindersEnabled(false)
            replyTime.set(3_000L)
            events.emit(threadUpdated)
            awaitSidebarState(repository) { it.latestMessagePreviews[key] == "Reply 3000" }
            repository.setReplyRemindersEnabled(true)
            events.emit(InboundEvent.Ready("new-default", "test-client"))
            events.emit(snapshot)
            assertEquals(null, withTimeoutOrNull(450) { reminders.receive() })
            replyTime.set(4_000L)
            events.emit(threadUpdated)
            assertEquals(key, withTimeout(2_000) { reminders.receive() })

            // 重新读过的会话必须先得到 Gateway 的未读回显，客户端不能抢先弹出。
            events.emit(InboundEvent.ActiveDialogues(emptyList()))
            awaitSidebarState(repository) { it.unreadChatIds.isEmpty() }
            replyTime.set(5_000L)
            events.emit(threadUpdated)
            assertEquals(null, withTimeoutOrNull(450) { reminders.receive() })
            events.emit(snapshot)
            assertEquals(key, withTimeout(2_000) { reminders.receive() })
        } finally {
            collector.cancel()
        }
    }

    @Test
    fun broadcastSessionUpdatedRefreshesOtherChatsAndMarksThreadActivityUnread() = runBlocking {
        val events = MutableSharedFlow<InboundEvent>(extraBufferCapacity = 8)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> jsonResponse(
                    """{"sessions":[{"key":"webui:remote-chat","chat_id":"remote-chat","updated_at":"2026-08-18T12:00:00"}]}""",
                )
                "/api/webui/sidebar-state" -> jsonResponse("""{"schema_version":1}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(events)
        withTimeout(2_000) { events.subscriptionCount.first { it > 0 } }

        // session_updated 是服务端面向所有 WebUI 连接的广播；即使当前 socket 没有 attach 目标会话，
        // thread 更新也必须触发列表刷新并为非当前会话点亮未读。
        events.emit(InboundEvent.SessionUpdated(chatId = "remote-chat", scope = "thread"))
        awaitSidebarState(repository) {
            it.sessions.any { session -> session.chatId == "remote-chat" } &&
                "remote-chat" in it.unreadChatIds
        }

        repository.markRead("remote-chat")
        events.emit(InboundEvent.SessionUpdated(chatId = "remote-chat", scope = "metadata"))
        // metadata 只要求刷新标题/配置，不能把当前会话错误地重新标成未读。
        kotlinx.coroutines.delay(300)
        assertFalse("remote-chat" in repository.state.value.unreadChatIds)
    }

    @Test
    fun sidebarBroadcastRefreshesRemotePreferencesWithoutChangingActivity() = runBlocking {
        val events = MutableSharedFlow<InboundEvent>()
        var preferences = """{"schema_version":1}"""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> jsonResponse("""{"sessions":[{"key":"websocket:fixture","chat_id":"fixture"}]}""")
                "/api/webui/sidebar-state" -> jsonResponse(preferences)
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(events)
        withTimeout(2_000) { events.subscriptionCount.first { it > 0 } }
        repository.refresh()
        preferences = """{"schema_version":1,"title_overrides":{"websocket:fixture":"Updated elsewhere"},"pinned_keys":["websocket:fixture"]}"""

        // 使用真实广播帧，确认包含 state 字段时也能解码并触发权威快照读取。
        events.emit(json.decodeFromString(
            InboundEvent.serializer(),
            """{"event":"sidebar_state_updated","state":{"schema_version":1}}""",
        ))
        val updated = awaitSidebarState(repository) { it.sidebar.titleOverrides["websocket:fixture"] == "Updated elsewhere" }
        assertEquals(listOf("websocket:fixture"), updated.sidebar.pinnedKeys)
        assertTrue(updated.runningChatIds.isEmpty())
        assertTrue(updated.unreadChatIds.isEmpty())
    }

    @Test
    fun activityEventsDriveRunningAndUnreadAndMarkReadClearsUnread() = runBlocking {
        val events = MutableSharedFlow<InboundEvent>(extraBufferCapacity = 8)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> jsonResponse("""{"sessions":[]}""")
                "/api/webui/sidebar-state" -> jsonResponse("""{"schema_version":1}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(events)
        withTimeout(2_000) { events.subscriptionCount.first { it > 0 } }

        events.emit(InboundEvent.MessageAccepted(chatId = "other-chat", turnId = "turn-1", startsTurn = true))
        awaitSidebarState(repository) { "other-chat" in it.runningChatIds }
        assertFalse("other-chat" in repository.state.value.unreadChatIds)

        events.emit(InboundEvent.TurnEnd(chatId = "other-chat", turnId = "turn-1"))
        awaitSidebarState(repository) {
            "other-chat" !in it.runningChatIds && "other-chat" in it.unreadChatIds
        }

        repository.markRead("other-chat")
        assertFalse("other-chat" in repository.state.value.unreadChatIds)

        // 当前选中的会话即使完成 turn 也不能重新点亮未读；选择判定与事件更新在同一锁内完成。
        events.emit(InboundEvent.GoalStatus(chatId = "other-chat", status = "running", turnId = "turn-2"))
        awaitSidebarState(repository) { "other-chat" in it.runningChatIds }
        events.emit(InboundEvent.GoalStatus(chatId = "other-chat", status = "idle", turnId = "turn-2"))
        awaitSidebarState(repository) { "other-chat" !in it.runningChatIds }
        assertFalse("other-chat" in repository.state.value.unreadChatIds)

        // 离开可见聊天后，同一个会话的完成事件应重新点亮未读。
        repository.markRead(null)
        events.emit(InboundEvent.TurnEnd(chatId = "other-chat", turnId = "turn-3"))
        awaitSidebarState(repository) { "other-chat" in it.unreadChatIds }
        events.emit(InboundEvent.MessageAccepted(chatId = "other-chat", turnId = "turn-4", startsTurn = true))
        awaitSidebarState(repository) { "other-chat" in it.runningChatIds }
        assertTrue("other-chat" in repository.state.value.unreadChatIds)
        repository.markRead("other-chat")
        assertFalse("other-chat" in repository.state.value.unreadChatIds)

        repository.reset()
        assertTrue(repository.state.value.runningChatIds.isEmpty())
        assertTrue(repository.state.value.unreadChatIds.isEmpty())
    }

    @Test
    fun recoveryMarksOnlyAdvancedInactiveConversationsUnread() = runBlocking {
        val recovery = MutableSharedFlow<Long>()
        val old = """{"sessions":[
            {"key":"websocket:result","conversation_activity_ms":100,"preview":"same text"},
            {"key":"websocket:renamed","conversation_activity_ms":100,"title":"Before"},
            {"key":"websocket:visible","conversation_activity_ms":100},
            {"key":"websocket:running","conversation_activity_ms":100},
            {"key":"websocket:legacy","updated_at":"before"}
        ]}"""
        val reconnected = """{"sessions":[
            {"key":"websocket:result","conversation_activity_ms":200,"preview":"same text"},
            {"key":"websocket:renamed","conversation_activity_ms":100,"title":"After","updated_at":"after"},
            {"key":"websocket:visible","conversation_activity_ms":200},
            {"key":"websocket:running","conversation_activity_ms":200,"run_started_at":0.2},
            {"key":"websocket:legacy","updated_at":"after"}
        ]}"""
        val response = java.util.concurrent.atomic.AtomicReference(old)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> jsonResponse(response.get())
                "/api/webui/sidebar-state" -> jsonResponse("""{"schema_version":1}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(recoveryGenerations = recovery)
        withTimeout(2_000) { recovery.subscriptionCount.first { it > 0 } }
        repository.refresh()
        repository.markRead("visible")
        response.set(reconnected)
        recovery.emit(1L)

        // 相同摘要的回复仍能恢复未读，纯改名、当前会话、旧协议和未结束的任务不亮点。
        val restored = awaitSidebarState(repository) { "running" in it.runningChatIds }
        assertEquals(setOf("result"), restored.unreadChatIds)

        // 已打开并清除的会话不能被重新标记；仍在运行的任务等结束后才补标。
        repository.markRead("result")
        repository.markRead(null)
        response.set(reconnected.replace(""","run_started_at":0.2""", ""))
        repository.refresh()
        assertEquals(setOf("running"), repository.state.value.unreadChatIds)
    }

    @Test
    fun extractLatestReplyPreviewSkipsReasoningAndToolsAndCleansCodeFence() {
        val eventsPayload = json.decodeFromString<WebUiThreadPayload>(
            """
            {
              "schemaVersion": 2,
              "projection": "events",
              "events": [
                {"event":"user_message","text":"Opening question"},
                {"event":"message","kind":"reasoning","text":"Internal thinking should not appear"},
                {"event":"message","kind":"tool_hint","text":"read_file /tmp/a"},
                {"event":"delta","turn_id":"t1","stream_id":"s1","text":"First chunk\n```kotlin\n"},
                {"event":"stream_end","turn_id":"t1","stream_id":"s1","text":"Final answer:\n```kotlin\nfun ok() = 1\n```"}
              ]
            }
            """.trimIndent(),
        )
        assertEquals("Final answer: fun ok() = 1", extractLatestReplyPreview(eventsPayload))

        val legacyPayload = json.decodeFromString<WebUiThreadPayload>(
            """
            {
              "schemaVersion": 1,
              "messages": [
                {"id":"1","role":"user","content":"Question","createdAt":100},
                {"id":"2","role":"assistant","content":"Legacy latest reply","createdAt":200},
                {"id":"3","role":"assistant","kind":"trace","content":"trace activity","createdAt":300}
              ]
            }
            """.trimIndent(),
        )
        assertEquals("Legacy latest reply", extractLatestReplyPreview(legacyPayload))
    }

    @Test
    fun unreadCompletionFetchesLatestReplyTailAndClearsOnMarkReadAndReset() = runBlocking {
        val activityEvents = MutableSharedFlow<InboundEvent>(extraBufferCapacity = 8)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/sessions" -> jsonResponse(
                    """{"sessions":[{"key":"webui:other","chat_id":"other","title":"QA Session","preview":"Old opening preview"}]}""",
                )
                "/api/webui/sidebar-state" -> jsonResponse("""{"schema_version":1}""")
                "/api/sessions/webui%3Aother/webui-thread?limit=24&direction=latest" -> jsonResponse(
                    """
                    {
                      "schemaVersion": 2,
                      "projection": "events",
                      "events": [
                        {"event":"user_message","text":"Old opening preview"},
                        {"event":"stream_end","turn_id":"t1","stream_id":"s1","text":"Actual latest answer"}
                      ]
                    }
                    """.trimIndent(),
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repository = newRepository(activityEvents = activityEvents)
        repository.refresh()
        assertEquals(emptyMap<String, String>(), repository.state.value.latestMessagePreviews)

        activityEvents.emit(InboundEvent.TurnEnd(chatId = "other"))
        val withPreview = awaitSidebarState(repository) {
            it.latestMessagePreviews["webui:other"] == "Actual latest answer"
        }
        assertEquals(setOf("other"), withPreview.unreadChatIds)

        // 打开会话标记已读时立即清理对应末条消息缓存。
        repository.markRead("other")
        assertEquals(emptyMap<String, String>(), repository.state.value.latestMessagePreviews)

        // reset 后再次触发预览状态应保持清空。
        repository.reset()
        assertEquals(emptyMap<String, String>(), repository.state.value.latestMessagePreviews)
    }

    private suspend fun awaitSidebarState(
        repository: DefaultSidebarRepository,
        predicate: (SidebarUiState) -> Boolean,
    ): SidebarUiState = withTimeout(2_000) { repository.state.first(predicate) }

    private fun newRepository(
        activityEvents: Flow<InboundEvent> = kotlinx.coroutines.flow.emptyFlow(),
        startupCacheStore: StartupCacheStore? = null,
        profileProvider: GatewayProfileProvider? = null,
        recoveryGenerations: Flow<Long> = kotlinx.coroutines.flow.emptyFlow(),
        updateDialogueUnread: (String, Boolean) -> Boolean = { _, _ -> false },
        mutationRequest: suspend (String, JsonObject) -> JsonElement = { action, _ ->
            error("unexpected action $action")
        },
    ): DefaultSidebarRepository = DefaultSidebarRepository(
        GatewayApiClient(
            OkHttpClient(),
            json,
            object : GatewayEndpointProvider {
                override val baseUrl: String = server.url("/").toString()
            },
            object : ApiCredentialProvider {
                override suspend fun tokenForRequest(): String = "test-api-token"
                override suspend fun tokenAfterUnauthorized(rejectedToken: String): String = "test-api-token"
            },
            mutationTransport = { action, payload, _, _ -> mutationRequest(action, payload) },
        ),
        activityEvents,
        startupCacheStore,
        profileProvider,
        recoveryGenerations,
        updateDialogueUnread,
    )

    private class FixedProfileProvider(private val profileId: String) : GatewayProfileProvider {
        override fun currentProfileId(): String = profileId
    }

    private class FakeStartupCacheStore : StartupCacheStore {
        val sidebarByProfile = mutableMapOf<String, SidebarStartupSnapshot>()
        val deletedThreads = mutableListOf<Pair<String, String>>()
        var sidebarSaveCount = 0
            private set

        override suspend fun loadSidebar(profileId: String): StoredSidebarStartupSnapshot? =
            sidebarByProfile[profileId]?.let { StoredSidebarStartupSnapshot(it, it.hashCode().toString(), 1L) }

        override suspend fun saveSidebar(profileId: String, snapshot: SidebarStartupSnapshot, contentHash: String) {
            sidebarSaveCount += 1
            sidebarByProfile[profileId] = snapshot
        }

        override suspend fun loadSelection(profileId: String): String? = null
        override suspend fun saveSelection(profileId: String, selectedSessionKey: String?) = Unit
        override suspend fun loadChatThread(profileId: String, sessionKey: String): StoredChatThreadSnapshot? = null
        override suspend fun saveChatThread(
            profileId: String,
            sessionKey: String,
            chatId: String,
            payload: WebUiThreadPayload,
            contentHash: String,
        ) = Unit
        override suspend fun deleteChatThread(profileId: String, sessionKey: String) {
            deletedThreads += profileId to sessionKey
        }
        override suspend fun deleteProfile(profileId: String) {
            sidebarByProfile.remove(profileId)
        }
    }

    private fun jsonResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setBody(body)
}
