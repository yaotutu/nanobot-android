package com.nanobot.android.widget

import com.nanobot.android.feature.auth.AuthState
import com.nanobot.android.feature.auth.GatewayConnectionState
import com.nanobot.android.feature.sidebar.SidebarSnapshotSource
import com.nanobot.android.feature.sidebar.SidebarUiState

internal enum class WidgetOpenResult { WAIT, OPEN, UNAVAILABLE }

internal fun resolveWidgetConversation(
    target: WidgetConversation,
    auth: AuthState.Ready,
    restoredSidebarEpoch: Long?,
    sidebar: SidebarUiState,
): WidgetOpenResult {
    // 相同会话键可以出现在不同登录范围，身份不匹配时不得查询、打开或改变当前聊天。
    if (target.profileId != auth.profileId) return WidgetOpenResult.UNAVAILABLE
    if (restoredSidebarEpoch != auth.sessionEpoch) return WidgetOpenResult.WAIT

    val active = sidebar.sessions.any { it.key == target.sessionKey } &&
        target.sessionKey !in sidebar.sidebar.archivedKeys
    // 可见的本地缓存足以打开聊天。缓存缺失时等待首次远端刷新，避免冷启动错误提示会话不存在。
    if (sidebar.loaded && active) return WidgetOpenResult.OPEN
    return if (sidebar.source == SidebarSnapshotSource.REMOTE ||
        auth.connection == GatewayConnectionState.OFFLINE ||
        (sidebar.error != null && !sidebar.loading && !sidebar.refreshing)
    ) {
        WidgetOpenResult.UNAVAILABLE
    } else {
        WidgetOpenResult.WAIT
    }
}
