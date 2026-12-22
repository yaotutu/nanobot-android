package com.nanobot.android

import com.nanobot.android.core.persistence.ConversationShortcutPreferences
import com.nanobot.android.feature.sidebar.ConversationListItem

/**
 * 固定、最近使用和未读共同组成可点选的名单。固定项保留设置顺序，常用项靠前，
 * 其余未读沿用会话目录顺序；同一个会话的未读与运行信息仍来自同一份最新快照。
 */
internal fun conversationShortcuts(
    conversations: List<ConversationListItem>,
    preferences: ConversationShortcutPreferences,
    selectedKey: String?,
): List<ConversationListItem> {
    val available = conversations.filterNot { it.archived || it.key == selectedKey }.associateBy { it.key }
    val keys = preferences.pinnedKeys + preferences.recentKeys + available.values.filter { it.unread }.map { it.key }
    return keys.distinct().mapNotNull(available::get)
}
