package com.nanobot.android.feature.sidebar

import com.nanobot.android.core.model.ChatSummary
import com.nanobot.android.core.model.SidebarSortMode
import com.nanobot.android.core.model.SidebarStatePayload
import com.nanobot.android.core.model.SidebarView
import org.junit.Assert.assertEquals
import org.junit.Test

class SidebarSortingTest {
    @Test
    fun archivedSessionsAreSelectableOnlyWhenTheSidebarAllowsThem() {
        val active = chat("active")
        val archived = chat("archived").copy(archived = true)
        val hidden = state(SidebarSortMode.UPDATED_DESC)
        val shown = hidden.copy(sidebar = hidden.sidebar.copy(view = hidden.sidebar.view.copy(showArchived = true)))
        val sessions = listOf(archived, active)

        // 导航回退与当前会话标题都应跳过隐藏的归档项，恢复显示后才重新允许选中。
        assertEquals(listOf(active), sessions.filter(hidden::isSelectableSession))
        assertEquals(sessions, sessions.filter(shown::isSelectableSession))
    }

    @Test
    fun updatedDescendingUsesCreatedAtFallbackAndKeepsMissingTimesLast() {
        val sessions = listOf(
            chat("missing"),
            chat("created", createdAt = "2026-08-18T09:00:00Z"),
            chat("updated", createdAt = "2026-08-17T09:00:00Z", updatedAt = "2026-08-18T10:00:00Z"),
        )

        val result = sortSidebarSessions(sessions, state(SidebarSortMode.UPDATED_DESC))

        // Gateway 时间均为可字典比较的 ISO-8601；updated 缺失时回退 created，全部缺失则稳定排末尾。
        assertEquals(listOf("updated", "created", "missing"), result.map(ChatSummary::key))
    }

    @Test
    fun createdDescendingDoesNotLetUpdatedAtChangeCreationOrder() {
        val sessions = listOf(
            chat("older", createdAt = "2026-08-17T09:00:00Z", updatedAt = "2026-08-19T09:00:00Z"),
            chat("newer", createdAt = "2026-08-18T09:00:00Z"),
        )

        val result = sortSidebarSessions(sessions, state(SidebarSortMode.CREATED_DESC))

        assertEquals(listOf("newer", "older"), result.map(ChatSummary::key))
    }

    @Test
    fun titleAscendingUsesOverrideCaseInsensitivelyAndKeyAsStableTieBreaker() {
        val sessions = listOf(
            chat("key-b", title = "same"),
            chat("key-c", title = "Zulu"),
            chat("key-a", title = "SAME"),
        )
        val state = state(
            mode = SidebarSortMode.TITLE_ASC,
            titleOverrides = mapOf("key-c" to "alpha"),
        )

        val result = sortSidebarSessions(sessions, state)

        // 用户标题覆盖优先于服务端标题；大小写相同的标题再按 key 排序，刷新不会随机抖动。
        assertEquals(listOf("key-c", "key-a", "key-b"), result.map(ChatSummary::key))
    }

    @Test
    fun sidebarTitlesUseExplicitNamesAndLeaveMessageFallbackForOtherSurfaces() {
        val unnamed = chat("unnamed", title = null).copy(preview = "Message preview")
        val titled = chat("titled", title = "Gateway title")
        val renamed = chat("renamed", title = "Old title")
        val items = sidebarItems(
            listOf(unnamed, titled, renamed),
            state(SidebarSortMode.UPDATED_DESC, titleOverrides = mapOf("renamed" to "New title")),
        )

        // 未命名条目留给 Compose 使用本地化占位；右缘提醒和现有摘要搜索仍可沿用原字段。
        assertEquals(listOf(null, "Gateway title", "New title"), items.map(ConversationListItem::sidebarTitle))
        assertEquals("Message preview", items.first().title)
        assertEquals("Message preview", items.first().preview)
    }

    @Test
    fun sidebarTimeUsesActivityThenValidLegacyTimestamps() {
        val session = chat(
            "time",
            createdAt = "1970-01-01T00:00:01.250Z",
            updatedAt = "1970-01-01T01:00:02+01:00",
        )

        // 旧版 ISO 时间包含小数或偏移量；活动时间优先，非法更新时间回退到创建时间。
        assertEquals(4_000L, session.copy(conversationActivityMs = 4_000L).sidebarActivityTimeMs())
        assertEquals(2_000L, session.sidebarActivityTimeMs())
        assertEquals(1_250L, session.copy(updatedAt = "invalid").sidebarActivityTimeMs())
        assertEquals(null, session.copy(updatedAt = null, createdAt = null).sidebarActivityTimeMs())
    }

    @Test
    fun sidebarTimeUsesRelativeUnitsThroughFourWeeks() {
        // 覆盖单位边界，保证短时间不出现「0 小时前」，较旧的条目交给本地化日期。
        assertEquals(null, ConversationTimeUnit.forAge(0))
        assertEquals(ConversationTimeUnit.MINUTE, ConversationTimeUnit.forAge(59))
        assertEquals(ConversationTimeUnit.HOUR, ConversationTimeUnit.forAge(60))
        assertEquals(ConversationTimeUnit.DAY, ConversationTimeUnit.forAge(1_440))
        assertEquals(ConversationTimeUnit.WEEK, ConversationTimeUnit.forAge(10_080))
        assertEquals(ConversationTimeUnit.WEEK, ConversationTimeUnit.forAge(40_320))
        assertEquals(null, ConversationTimeUnit.forAge(40_321))
    }

    private fun state(
        mode: SidebarSortMode,
        titleOverrides: Map<String, String> = emptyMap(),
    ): SidebarUiState = SidebarUiState(
        sidebar = SidebarStatePayload(
            titleOverrides = titleOverrides,
            view = SidebarView(sort = mode),
        ),
    )

    private fun chat(
        key: String,
        createdAt: String? = null,
        updatedAt: String? = null,
        title: String? = key,
    ): ChatSummary = ChatSummary(
        key = key,
        channel = "webui",
        chatId = key,
        createdAt = createdAt,
        updatedAt = updatedAt,
        title = title,
    )
}
