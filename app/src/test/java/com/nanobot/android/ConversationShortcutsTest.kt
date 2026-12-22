package com.nanobot.android

import com.nanobot.android.core.persistence.ConversationShortcutPreferences
import com.nanobot.android.feature.sidebar.ConversationListItem
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationShortcutsTest {
    @Test
    fun sharedSourcesProduceOneRowWithLiveUnreadAndRunningState() {
        val fixed = item("fixed").copy(unread = true, running = true)
        val recent = item("recent").copy(unread = true)
        val unread = item("unread").copy(unread = true)
        val preferences = ConversationShortcutPreferences(
            pinnedKeys = listOf(fixed.key),
            recentKeys = listOf(recent.key, fixed.key),
        )
        val items = listOf(unread, recent, fixed)

        // 三种条件重叠时保留同一行和最新状态；已读后固定项和最近使用项仍留在原位置。
        assertEquals(listOf(fixed, recent, unread), conversationShortcuts(items, preferences, selectedKey = null))
        assertEquals(
            listOf(fixed.copy(unread = false), recent.copy(unread = false)),
            conversationShortcuts(items.map { it.copy(unread = false) }, preferences, selectedKey = null),
        )
    }

    @Test
    fun recentUseSurvivesCompletionWhileUnopenedRunningItemsAreExcluded() {
        val finished = item("finished")
        val running = item("running").copy(running = true)
        assertEquals(
            listOf(finished),
            conversationShortcuts(listOf(running, finished), ConversationShortcutPreferences(recentKeys = listOf(finished.key)), null),
        )
    }

    @Test
    fun unavailableAndCurrentSessionsDoNotOccupySlotsAndAllUnreadAreReachable() {
        val unread = (1..8).map { item("unread-$it").copy(unread = true) }
        val current = item("current").copy(unread = true)
        val archived = item("archived").copy(archived = true, unread = true)
        val preferences = ConversationShortcutPreferences(
            pinnedKeys = listOf("deleted", archived.key),
            recentKeys = listOf(current.key),
        )
        // 不再用溢出按钮代替未读行；当前会话、已归档和已删除的条目无需跳转。
        assertEquals(unread, conversationShortcuts(unread + archived + current, preferences, current.key))
        assertEquals(emptyList<ConversationListItem>(), conversationShortcuts(listOf(archived, current), preferences, current.key))
    }

    private fun item(key: String) = ConversationListItem(key, key, "", pinned = false)
}
