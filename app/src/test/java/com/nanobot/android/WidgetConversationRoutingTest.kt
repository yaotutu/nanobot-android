package com.nanobot.android

import com.nanobot.android.core.model.ChatSummary
import com.nanobot.android.core.model.SidebarStatePayload
import com.nanobot.android.feature.auth.AuthState
import com.nanobot.android.feature.auth.GatewayConnectionState
import com.nanobot.android.feature.sidebar.SidebarSnapshotSource
import com.nanobot.android.feature.sidebar.SidebarUiState
import com.nanobot.android.widget.WidgetConversation
import com.nanobot.android.widget.WidgetOpenResult
import com.nanobot.android.widget.resolveWidgetConversation
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetConversationRoutingTest {
    private val target = WidgetConversation("profile", "webui:target")
    private val auth = AuthState.Ready(2, target.profileId, GatewayConnectionState.ONLINE)
    private val summary = ChatSummary(target.sessionKey, "webui", "target")
    private val cached = SidebarUiState(
        sessions = listOf(summary),
        loaded = true,
        source = SidebarSnapshotSource.CACHE,
    )

    @Test
    fun waitsForCurrentProfileCacheAndOpensAnExistingSession() {
        // 已加载列表也可能属于旧代次，只有当前身份的恢复标记允许打开缓存里的会话。
        assertEquals(WidgetOpenResult.WAIT, resolveWidgetConversation(target, auth, 1, cached))
        assertEquals(WidgetOpenResult.OPEN, resolveWidgetConversation(target, auth, 2, cached))
    }

    @Test
    fun waitsOnColdCacheMissUntilRemoteSnapshot() {
        val empty = cached.copy(sessions = emptyList())
        assertEquals(WidgetOpenResult.WAIT, resolveWidgetConversation(target, auth, 2, empty))
        assertEquals(
            WidgetOpenResult.UNAVAILABLE,
            resolveWidgetConversation(target, auth, 2, empty.copy(source = SidebarSnapshotSource.REMOTE)),
        )
    }

    @Test
    fun doesNotOpenArchivedSessionOrSessionUnderAnotherProfile() {
        // 即使另一个身份拥有相同 key，也不允许借旧绑定跨身份导航。
        assertEquals(
            WidgetOpenResult.UNAVAILABLE,
            resolveWidgetConversation(target, auth.copy(profileId = "other"), 2, cached),
        )
        val archived = cached.copy(
            sidebar = SidebarStatePayload(archivedKeys = listOf(target.sessionKey)),
            source = SidebarSnapshotSource.REMOTE,
        )
        assertEquals(WidgetOpenResult.UNAVAILABLE, resolveWidgetConversation(target, auth, 2, archived))
    }
}
