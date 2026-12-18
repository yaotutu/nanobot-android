package com.nanobot.android

import com.nanobot.android.navigation.SessionSelection
import com.nanobot.android.navigation.reconcileSessionSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionSelectionTest {
    @Test
    fun persistOnlyChangesToStableSelection() {
        val empty = SessionSelection(selectedKey = null, draftingNewTopic = false)
        val pending = SessionSelection(selectedKey = "websocket:new", draftingNewTopic = true)
        val selected = pending.copy(draftingNewTopic = false)

        // Settings 导航可能发生在 Room 恢复之前，空选择保持不变时不能覆盖已保存的记录。
        assertEquals(false, empty.shouldPersistAfter(empty))
        // 首发等待目录确认，确认后即使 key 未变也必须落盘。删除最后一个会话时则要清空记录。
        assertEquals(false, pending.shouldPersistAfter(empty))
        assertEquals(true, selected.shouldPersistAfter(pending))
        assertEquals(true, empty.shouldPersistAfter(selected))
    }

    @Test
    fun pendingCreatedSessionIsNotReplacedByAnOlderVisibleSession() {
        val result = reconcileSessionSelection(
            visibleKeys = listOf("websocket:old"),
            selectedKey = "websocket:new",
            draftingNewTopic = true,
        )

        assertEquals("websocket:new", result.selectedKey)
        assertEquals(true, result.draftingNewTopic)
    }

    @Test
    fun draftGuardClearsOnceCreatedSessionAppearsInSidebar() {
        val result = reconcileSessionSelection(
            visibleKeys = listOf("websocket:new", "websocket:old"),
            selectedKey = "websocket:new",
            draftingNewTopic = true,
        )

        assertEquals("websocket:new", result.selectedKey)
        assertEquals(false, result.draftingNewTopic)
    }

    @Test
    fun restoredSelectionSurvivesInitialEmptySidebar() {
        val result = reconcileSessionSelection(
            visibleKeys = emptyList(),
            selectedKey = "websocket:restored",
            draftingNewTopic = false,
        )

        assertEquals("websocket:restored", result.selectedKey)
        assertEquals(false, result.draftingNewTopic)
    }

    @Test
    fun deletedLastSessionClearsSelectionAfterSidebarFinishedLoading() {
        val result = reconcileSessionSelection(
            visibleKeys = emptyList(),
            selectedKey = "websocket:deleted",
            draftingNewTopic = false,
            sidebarLoaded = true,
        )

        assertNull(result.selectedKey)
        assertEquals(false, result.draftingNewTopic)
    }

    @Test
    fun ordinaryMissingSelectionFallsBackToFirstVisibleSession() {
        val result = reconcileSessionSelection(
            visibleKeys = listOf("websocket:first", "websocket:second"),
            selectedKey = "websocket:deleted",
            draftingNewTopic = false,
        )

        assertEquals("websocket:first", result.selectedKey)
        assertEquals(false, result.draftingNewTopic)
    }
}
