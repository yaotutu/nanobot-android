package com.nanobot.android.core.persistence

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ComposerQueueTest {
    private val first = ComposerQueueItem("first", ComposerDraftPayload("first", 5))
    private val second = ComposerQueueItem("second", ComposerDraftPayload("second", 6))
    private val queue = ComposerQueue(listOf(first, second))

    @Test
    fun knownUnsentReturnsOnlyClaimedHeadAndRequiresManualRetry() {
        val first = ComposerQueueItem("first", ComposerDraftPayload("one", 3), autoSend = true)
        val next = ComposerQueueItem("next", ComposerDraftPayload("two", 3), autoSend = true)
        val queue = ComposerQueue(listOf(first, next)).claimHead(first.id)

        // 失败后保留顺序和内容，同时断开自动触发，避免上传失败造成持续重试。
        assertEquals(listOf(first.copy(autoSend = false), next), queue.releaseUnsent(first.id, true).items)
        assertEquals(queue, queue.releaseUnsent(next.id, true))
    }

    @Test
    fun recoveredInflightBlocksTheQueueUntilConfirmed() {
        // 用序列化往返模拟内存清空：恢复不能把未收到回执的首项当成可重发记录。
        val encoded = Json.encodeToString(ComposerQueue.serializer(), queue.claimHead(first.id))
        val restored = Json.decodeFromString(ComposerQueue.serializer(), encoded).recover()
        assertEquals(ComposerQueueDelivery.UNKNOWN, restored.items.first().delivery)
        assertEquals(restored, restored.claimHead(first.id))
        assertEquals(restored, restored.claimHead(second.id))
        assertEquals(ComposerQueue(listOf(second)), restored.acknowledge(first.id))
    }

    @Test
    fun onlyTheHeadCanBeClaimedAndStaleAcknowledgementsAreIgnored() {
        // 未认领或非队首的 ID 不能被发出，旧回执也不能误删新队首。
        assertEquals(queue, queue.acknowledge(first.id))
        assertEquals(queue, queue.claimHead(second.id))
        val claimed = queue.claimHead(first.id)
        assertEquals(ComposerQueueDelivery.IN_FLIGHT, claimed.items.first().delivery)
        assertEquals(claimed, claimed.acknowledge(second.id))
        val next = claimed.acknowledge(first.id).claimHead(second.id)
        assertEquals(next, next.acknowledge(first.id))
    }
}
