package com.nanobot.android

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import com.nanobot.android.core.persistence.ConversationShortcutPreferences
import com.nanobot.android.feature.sidebar.ConversationListItem
import kotlinx.coroutines.delay

/** 固定项按选择顺序排列；最近项只看消息活动，不受左侧会话的排序或重命名影响。 */
internal fun conversationShortcuts(
    conversations: List<ConversationListItem>,
    activityByKey: Map<String, Long>,
    preferences: ConversationShortcutPreferences,
    selectedKey: String?,
    nowMs: Long,
): List<ConversationListItem> {
    val available = conversations.filterNot { it.archived }.associateBy { it.key }
    val pinned = preferences.pinnedKeys.mapNotNull(available::get)
    if (preferences.window.minutes == 0) return pinned

    val cutoff = nowMs - preferences.window.minutes * 60_000L
    val recent = available.values.filter { item ->
        item.key != selectedKey && item.key !in preferences.pinnedKeys &&
            (activityByKey[item.key] ?: 0L) > maxOf(0L, cutoff)
    }.sortedWith(compareByDescending<ConversationListItem> { activityByKey[it.key] }.thenBy { it.key })
    return pinned + recent
}

@Composable
internal fun rememberConversationShortcutClock(
    activityByKey: Map<String, Long>,
    minutes: Int,
): State<Long> = produceState(System.currentTimeMillis(), activityByKey, minutes) {
    do {
        val now = System.currentTimeMillis()
        value = now
        // 只在下一条会话出窗口时重算；停用筛选或当前没有近期活动时无需轮询。
        val next = activityByKey.values.asSequence().filter { it > 0L && minutes > 0 }
            .map { it + minutes * 60_000L }.filter { it > now }.minOrNull()
        if (next != null) delay(next - now)
    } while (next != null)
}
