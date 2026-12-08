package com.nanobot.android.core.persistence

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanobot.android.core.model.WebUiThreadPayload
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 使用真实 Room 内存数据库验证单草稿的 revision 保护与条件删除。 */
@RunWith(AndroidJUnit4::class)
class ComposerDraftStoreInstrumentedTest {
    private lateinit var database: NanobotDatabase
    private lateinit var dao: ComposerDraftDao
    private lateinit var store: ComposerDraftStore

    @Before
    fun setUp() {
        database =
            Room.inMemoryDatabaseBuilder(
                    ApplicationProvider.getApplicationContext(),
                    NanobotDatabase::class.java,
                )
                .allowMainThreadQueries()
                .build()
        dao = database.composerDraftDao()
        store = RoomComposerDraftStore(dao, Json { ignoreUnknownKeys = true })
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun olderRevisionCannotOverwriteNewerDraft() = runBlocking {
        store.save(SCOPE, revision = 8L, payload = payload("newer text"))
        store.save(SCOPE, revision = 7L, payload = payload("stale text"))

        val draft = requireNotNull(store.load(SCOPE))
        assertEquals(8L, draft.revision)
        assertEquals("newer text", draft.payload.text)
    }

    @Test
    fun acceptedSendDeletesOnlyMatchingRevision() = runBlocking {
        store.save(SCOPE, revision = 4L, payload = payload("sent text"))
        assertTrue(store.delete(SCOPE, expectedRevision = 4L))
        assertNull(store.load(SCOPE))

        store.save(SCOPE, revision = 5L, payload = payload("new input"))
        assertFalse(store.delete(SCOPE, expectedRevision = 4L))
        assertEquals("new input", store.load(SCOPE)?.payload?.text)
    }

    @Test
    fun corruptedPayloadIsRemovedSoNewDraftCanBePersisted() = runBlocking {
        // 模拟磁盘损坏且 revision 较高的记录。load 必须清除它，否则新 ViewModel 从较小 revision
        // 开始保存时会一直被 DAO 的防旧写保护拒绝，用户新输入会在下一次进程重建后再次丢失。
        dao.save(
            ComposerDraftEntity(
                scopeKey = SCOPE,
                revision = 99L,
                payloadJson = "not-valid-json",
            )
        )

        assertNull(store.load(SCOPE))
        store.save(SCOPE, revision = 1L, payload = payload("recoverable text"))

        assertEquals("recoverable text", store.load(SCOPE)?.payload?.text)
    }

    @Test
    fun deleteProfileRemovesPrivateDrafts() = runBlocking {
        store.save(SCOPE, revision = 1L, payload = payload("private draft"))
        store.save(composerProfileKey(PROFILE, "new-topic"), revision = 2L, payload = payload("another draft"))

        store.deleteProfile(PROFILE)

        assertNull(store.load(SCOPE))
        assertNull(store.load(composerProfileKey(PROFILE, "new-topic")))
    }

    @Test
    fun queueRestoresInSessionOrderAndCannotBypassAnUnconfirmedHead() = runBlocking {
        // 两个存储实例模拟进程重建，第二个实例只能从 Room 读取队列，不共享旧实例内存。
        val before = ComposerQueueStore(dao, Json)
        before.enqueue(ComposerQueueScope(PROFILE, "chat-a"), "first", payload("first").copy(sessionKey = "chat-a"))
        before.enqueue(ComposerQueueScope(PROFILE, "chat-a"), "second", payload("second").copy(sessionKey = "chat-a"))
        before.edit(ComposerQueueScope(PROFILE, "chat-a"), "second", "edited second")
        before.moveUp(ComposerQueueScope(PROFILE, "chat-a"), "second")
        requireNotNull(before.claimHead(ComposerQueueScope(PROFILE, "chat-a"), "second"))

        val after = ComposerQueueStore(dao, Json)
        val recovered = after.recover(ComposerQueueScope(PROFILE, "chat-a"))
        assertEquals(listOf("edited second", "first"), recovered.items.map { it.payload.text })
        assertEquals(ComposerQueueDelivery.UNKNOWN, recovered.items.first().delivery)
        assertNull(after.claimHead(ComposerQueueScope(PROFILE, "chat-a"), "first"))
        assertTrue(after.recover(ComposerQueueScope(PROFILE, "chat-b")).items.isEmpty())
        store.deleteProfile(PROFILE)
        assertTrue(after.recover(ComposerQueueScope(PROFILE, "chat-a")).items.isEmpty())
    }

    @Test
    fun stopAndUnsentReleaseSurviveStoreRecreation() = runBlocking {
        val queue = ComposerQueueStore(dao, Json)
        val body = payload("local test").copy(sessionKey = "chat-a")
        store.save(SCOPE, 12, body)
        queue.enqueue(ComposerQueueScope(PROFILE, "chat-a"), "turn", body, ComposerDraftRecord(SCOPE, 12, body), autoSend = true)
        // 移交成功后原草稿不得复活；未接触网络的认领释放后仍能安全暂停并恢复。
        assertNull(store.load(SCOPE))
        requireNotNull(queue.claimHead(ComposerQueueScope(PROFILE, "chat-a"), "turn"))
        queue.releaseUnsent(ComposerQueueScope(PROFILE, "chat-a"), "turn")
        queue.pauseAutomatic(ComposerQueueScope(PROFILE, "chat-a"))
        val recovered = ComposerQueueStore(dao, Json).recover(ComposerQueueScope(PROFILE, "chat-a")).items.single()
        assertEquals(ComposerQueueDelivery.WAITING, recovered.delivery)
        assertFalse(recovered.autoSend)
    }

    @Test
    fun profileCleanupKeepsOtherProfilesAndIgnoresLegacyRows() = runBlocking {
        // 两套认证配置复用会话名，旧版本留下的未归属记录也不能成为新配置的发送来源。
        val a = ComposerQueueScope("profile-a", "chat-a")
        val b = ComposerQueueScope("profile-b", "chat-a")
        val queue = ComposerQueueStore(dao, Json)
        val draftA = composerProfileKey(a.profileId, "new-topic")
        val draftB = composerProfileKey(b.profileId, "new-topic")
        store.save("new-topic", 99, payload("legacy"))
        store.save(draftA, 1, payload("draft A"))
        store.save(draftB, 1, payload("draft B"))
        queue.enqueue(a, "turn-a", payload("queue A").copy(sessionKey = a.sessionKey))
        queue.enqueue(b, "turn-b", payload("queue B").copy(sessionKey = b.sessionKey))

        store.deleteProfile(a.profileId)

        assertNull(store.load(draftA))
        assertEquals("draft B", store.load(draftB)?.payload?.text)
        assertTrue(queue.recover(a).items.isEmpty())
        assertEquals("queue B", queue.recover(b).items.single().payload.text)
        assertNull(store.load(composerProfileKey("profile-c", "new-topic")))
    }

    @Test
    fun largePayloadRoundTripsAcrossCursorWindows() = runBlocking {
        val key = composerProfileKey(PROFILE, "session:large")
        val scope = ComposerQueueScope(PROFILE, "large")
        // 覆盖超过旧 CursorWindow 容量的 JSON，并在分段边缘保留补充字符。
        val body = payload("长🧪".repeat(450_000)).copy(sessionKey = "large", chatId = "large")
        store.save(key, 1, body)
        assertEquals(body, store.load(key)?.payload)
        val queue = ComposerQueueStore(dao, Json)
        queue.enqueue(scope, "large-turn", body)
        assertEquals(body, queue.recover(scope).items.single().payload)
    }

    @Test
    fun deletedSessionCannotBeRestoredByLateDraftOrQueueWrites() = runBlocking {
        val key = "webui:deleted"
        val target = ComposerQueueScope(PROFILE, key)
        val other = ComposerQueueScope("other-profile", key)
        val draft = composerProfileKey(PROFILE, "session:$key:chat")
        val unrelated = composerProfileKey(PROFILE, "new-topic")
        val queue = ComposerQueueStore(dao, Json)
        val body = payload("to delete").copy(sessionKey = key, chatId = "chat")
        store.save(draft, 1, body)
        store.save(unrelated, 1, payload("keep draft"))
        queue.enqueue(target, "delete", body)
        queue.enqueue(other, "keep", body)

        dao.retireSession(PROFILE, key, "chat")
        // 模拟切会话时延迟保存的旧快照及排队任务，已删除会话不能重新获得持久化数据。
        store.save(draft, 99, body)
        queue.enqueue(target, "late", body)

        assertNull(store.load(draft))
        assertTrue(queue.recover(target).items.isEmpty())
        assertEquals("keep draft", store.load(unrelated)?.payload?.text)
        assertEquals("keep", queue.recover(other).items.single().id)
    }

    @Test
    fun retiredThreadRejectsLateCacheWritesAndOrdinaryInvalidation() = runBlocking {
        val cacheDatabase = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), StartupCacheDatabase::class.java,
        ).build()
        try {
            val cache = RoomStartupCacheStore(cacheDatabase.startupCacheDao(), Json)
            val thread = WebUiThreadPayload(schemaVersion = 1)
            cache.saveChatThread(PROFILE, "chat-a", "chat-a", thread, "before")
            cache.saveChatThread("other-profile", "chat-a", "chat-a", thread, "other")

            // 用户确认删除后，普通 404 失效和已经在途的历史回写都不能恢复已撤销的键。
            cache.retireChatThread(PROFILE, "chat-a")
            cache.deleteChatThread(PROFILE, "chat-a")
            cache.saveChatThread(PROFILE, "chat-a", "chat-a", thread, "late")

            assertNull(cache.loadChatThread(PROFILE, "chat-a"))
            assertEquals("other", cache.loadChatThread("other-profile", "chat-a")?.contentHash)
        } finally {
            cacheDatabase.close()
        }
    }

    private fun payload(text: String) =
        ComposerDraftPayload(
            text = text,
            cursorPosition = text.length,
            quotedContext = "quoted context",
        )

    private companion object {
        const val PROFILE = "test-profile"
        val SCOPE = composerProfileKey(PROFILE, "session:test:chat")
    }
}
