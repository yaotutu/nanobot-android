package com.nanobotkt.core.persistence

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
    fun deleteAllRemovesPrivateDrafts() = runBlocking {
        store.save(SCOPE, revision = 1L, payload = payload("private draft"))
        store.save("new-topic", revision = 2L, payload = payload("another draft"))

        store.deleteAll()

        assertNull(store.load(SCOPE))
        assertNull(store.load("new-topic"))
    }

    @Test
    fun queueRestoresInSessionOrderAndCannotBypassAnUnconfirmedHead() = runBlocking {
        // 两个存储实例模拟进程重建，第二个实例只能从 Room 读取队列，不共享旧实例内存。
        val before = ComposerQueueStore(dao, Json)
        before.enqueue("chat-a", "first", payload("first").copy(sessionKey = "chat-a"))
        before.enqueue("chat-a", "second", payload("second").copy(sessionKey = "chat-a"))
        before.edit("chat-a", "second", "edited second")
        before.moveUp("chat-a", "second")
        requireNotNull(before.claimHead("chat-a", "second"))

        val after = ComposerQueueStore(dao, Json)
        val recovered = after.recover("chat-a")
        assertEquals(listOf("edited second", "first"), recovered.items.map { it.payload.text })
        assertEquals(ComposerQueueDelivery.UNKNOWN, recovered.items.first().delivery)
        assertNull(after.claimHead("chat-a", "first"))
        assertTrue(after.recover("chat-b").items.isEmpty())
        store.deleteAll()
        assertTrue(after.recover("chat-a").items.isEmpty())
    }

    @Test
    fun stopAndUnsentReleaseSurviveStoreRecreation() = runBlocking {
        val queue = ComposerQueueStore(dao, Json)
        val body = payload("local test").copy(sessionKey = "chat-a")
        store.save(SCOPE, 12, body)
        queue.enqueue("chat-a", "turn", body, ComposerDraftRecord(SCOPE, 12, body), autoSend = true)
        // 移交成功后原草稿不得复活；未接触网络的认领释放后仍能安全暂停并恢复。
        assertNull(store.load(SCOPE))
        requireNotNull(queue.claimHead("chat-a", "turn"))
        queue.releaseUnsent("chat-a", "turn")
        queue.pauseAutomatic("chat-a")
        val recovered = ComposerQueueStore(dao, Json).recover("chat-a").items.single()
        assertEquals(ComposerQueueDelivery.WAITING, recovered.delivery)
        assertFalse(recovered.autoSend)
    }

    private fun payload(text: String) =
        ComposerDraftPayload(
            text = text,
            cursorPosition = text.length,
            quotedContext = "quoted context",
        )

    private companion object {
        const val SCOPE = "session:test:chat"
    }
}
