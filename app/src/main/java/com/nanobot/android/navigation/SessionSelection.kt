package com.nanobot.android.navigation

/** 会话选择与新主题保护共同决定 Chat 绑定。 */
internal data class SessionSelection(
    val selectedKey: String?,
    val draftingNewTopic: Boolean,
)

internal fun reconcileSessionSelection(
    visibleKeys: List<String>,
    selectedKey: String?,
    draftingNewTopic: Boolean,
    sidebarLoaded: Boolean = false,
): SessionSelection {
    // 空选择已经代表新建会话页。侧栏从 Room 或 Gateway 补出历史会话时，不能自动替用户打开首条。
    if (selectedKey == null) return SessionSelection(selectedKey = null, draftingNewTopic = draftingNewTopic)

    if (draftingNewTopic) {
        val createdSessionVisible = selectedKey in visibleKeys
        return SessionSelection(
            selectedKey = selectedKey,
            draftingNewTopic = !createdSessionVisible,
        )
    }

    // 远端或缓存尚未提供列表时保留当前任务选择，等第一份快照再判断该会话是否存在。
    if (!sidebarLoaded && visibleKeys.isEmpty()) {
        return SessionSelection(selectedKey = selectedKey, draftingNewTopic = false)
    }

    val validSelection = selectedKey.takeIf { it in visibleKeys }
    return SessionSelection(
        selectedKey = validSelection ?: visibleKeys.firstOrNull(),
        draftingNewTopic = false,
    )
}
