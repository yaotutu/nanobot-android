package com.nanobot.android.navigation

/** 会话选择与新主题保护共同决定 Chat 绑定，以及何时更新最近会话缓存。 */
internal data class SessionSelection(
    val selectedKey: String?,
    val draftingNewTopic: Boolean,
) {
    /**
     * 最近会话缓存只记录有变化的稳定选择。首发会话虽然已经拿到 key，仍须等它出现在
     * Sidebar 后才结束草稿态并写入；设置页切换不能用尚未恢复的空选择覆盖 Room。
     */
    fun shouldPersistAfter(previous: SessionSelection): Boolean = !draftingNewTopic && this != previous
}

internal fun reconcileSessionSelection(
    visibleKeys: List<String>,
    selectedKey: String?,
    draftingNewTopic: Boolean,
    sidebarLoaded: Boolean = false,
): SessionSelection {
    if (draftingNewTopic) {
        val createdSessionVisible = selectedKey != null && selectedKey in visibleKeys
        return SessionSelection(
            selectedKey = selectedKey,
            draftingNewTopic = !createdSessionVisible,
        )
    }

    // 远端或缓存尚未提供列表时保留上次选择，等第一份快照再判断该会话是否存在。
    if (!sidebarLoaded && visibleKeys.isEmpty() && selectedKey != null) {
        return SessionSelection(selectedKey = selectedKey, draftingNewTopic = false)
    }

    val validSelection = selectedKey?.takeIf { it in visibleKeys }
    return SessionSelection(
        selectedKey = validSelection ?: visibleKeys.firstOrNull(),
        draftingNewTopic = false,
    )
}
