package com.nanobot.android.feature.sidebar

import com.nanobot.android.core.model.ChatSummary
import com.nanobot.android.core.model.SidebarSortMode
import com.nanobot.android.core.model.displayName
import java.util.Locale

/** 根界面显示当前会话、选择回退目标时使用同一归档规则；归档列表仍能独立展示管理项。 */
fun SidebarUiState.isSelectableSession(session: ChatSummary): Boolean =
    !session.archived || sidebar.view.showArchived

/** 正常列表与归档列表使用同一份会话快照，归档状态直接来自会话条目。 */
fun sidebarItems(sessions: List<ChatSummary>, state: SidebarUiState): List<ConversationListItem> =
    sessions.map { session ->
        ConversationListItem(
            key = session.key,
            title = session.displayTitle(state),
            sidebarTitle = session.explicitTitle(state),
            activityTimeMs = session.sidebarActivityTimeMs(),
            preview = session.preview,
            workspaceName = session.workspaceScope?.displayName(),
            pinned = session.key in state.sidebar.pinnedKeys,
            archived = session.archived,
            pending = session.key in state.pendingKeys,
            running = session.chatId in state.runningChatIds,
            unread = session.chatId in state.unreadChatIds,
            latestReply = state.latestMessagePreviews[session.key],
        )
    }

/**
 * 按服务端 Sidebar view 的显式排序模式生成稳定顺序。
 *
 * 时间字段是 Gateway 返回的 ISO-8601 字符串，同一格式下可直接按字典序比较；缺失值统一排在末尾，
 * 再以标题和 key 作为稳定 tie-breaker，避免刷新时相同时间的行随机跳动。
 */
fun sortSidebarSessions(
    sessions: List<ChatSummary>,
    state: SidebarUiState,
): List<ChatSummary> {
    val titleOf: (ChatSummary) -> String = { session ->
        session.displayTitle(state).lowercase(Locale.ROOT)
    }
    val stableTitleComparator = compareBy<ChatSummary>(titleOf).thenBy(ChatSummary::key)
    val primary = when (state.sidebar.view.sort) {
        SidebarSortMode.UPDATED_DESC -> compareByDescending<ChatSummary> {
            it.updatedAt ?: it.createdAt ?: ""
        }
        SidebarSortMode.CREATED_DESC -> compareByDescending<ChatSummary> { it.createdAt ?: "" }
        SidebarSortMode.TITLE_ASC -> stableTitleComparator
    }
    return if (state.sidebar.view.sort == SidebarSortMode.TITLE_ASC) {
        sessions.sortedWith(primary)
    } else {
        sessions.sortedWith(primary.then(stableTitleComparator))
    }
}

/** 左栏只读取用户命名或服务端明确提供的标题，摘要作为兼容回退只留在其他展示场景。 */
private fun ChatSummary.explicitTitle(state: SidebarUiState): String? =
    state.sidebar.titleOverrides[key]?.takeIf(String::isNotBlank) ?: title?.takeIf(String::isNotBlank)

fun ChatSummary.displayTitle(state: SidebarUiState): String =
    explicitTitle(state) ?: preview.takeIf(String::isNotBlank) ?: chatId
