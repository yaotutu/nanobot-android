package com.nanobot.android

import com.nanobot.android.navigation.SessionSelection
import com.nanobot.android.navigation.reconcileSessionSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionSelectionTest {
    @Test
    fun sidebarSnapshotsKeepNewTopicSelectedOnColdStart() {
        val cached = listOf("websocket:old")
        val remote = listOf("websocket:first", "websocket:old")

        // 有缓存和无缓存的冷启动都从空选择开始，后续远端列表到达也不能抢占新主题。
        for (visibleKeys in listOf(emptyList(), cached, remote)) {
            val result = reconcileSessionSelection(
                visibleKeys = visibleKeys,
                selectedKey = null,
                draftingNewTopic = false,
                sidebarLoaded = visibleKeys.isNotEmpty(),
            )
            assertEquals(SessionSelection(selectedKey = null, draftingNewTopic = false), result)
        }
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
