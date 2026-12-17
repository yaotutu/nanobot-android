package com.nanobot.android

import com.nanobot.android.core.persistence.ConversationShortcutPreferences
import com.nanobot.android.core.persistence.ConversationShortcutWindow
import com.nanobot.android.feature.sidebar.ConversationListItem
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationShortcutsTest {
    @Test
    fun fixedItemsKeepTheirOrderAndMissingEntriesAreSkipped() {
        val preferences = ConversationShortcutPreferences(listOf("second", "deleted", "archived", "first"))
        val actual = conversationShortcuts(
            listOf(item("first"), item("second"), item("recent"), item("archived").copy(archived = true)),
            mapOf("second" to 990_000L, "recent" to 980_000L),
            preferences,
            selectedKey = "first",
            nowMs = 1_000_000L,
        )
        // 当前会话在固定项保留，活动列表会去重；删除和归档的项不进入切换名单。
        assertEquals(listOf("second", "first", "recent"), actual.map { it.key })
    }

    @Test
    fun windowOnlyCountsMessageActivityAndExpiresAtTheBoundary() {
        val items = listOf(item("new"), item("sixMinutes"), item("boundary"), item("metadataOnly"), item("current"))
        val activity = mapOf("new" to 999_000L, "sixMinutes" to 640_000L, "boundary" to 700_000L, "current" to 999_500L)
        fun keys(window: ConversationShortcutWindow) = conversationShortcuts(
            items, activity, ConversationShortcutPreferences(window = window), "current", 1_000_000L,
        ).map { it.key }

        assertEquals(emptyList<String>(), keys(ConversationShortcutWindow.OFF))
        assertEquals(listOf("new"), keys(ConversationShortcutWindow.FIVE))
        assertEquals(listOf("new", "boundary", "sixMinutes"), keys(ConversationShortcutWindow.TEN))
    }

    private fun item(key: String) = ConversationListItem(key, key, "", pinned = false, activityTimeMs = 1_000_000L)
}
