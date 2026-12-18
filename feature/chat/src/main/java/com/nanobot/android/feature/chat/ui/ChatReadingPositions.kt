package com.nanobot.android.feature.chat.ui

/** 阅读锚点使用时间轴稳定键，避免头部分页插入后把旧索引解释为另一条消息。 */
internal data class ChatReadingAnchor(
    val itemKey: String,
    val scrollOffset: Int,
    val seenTurnKeys: Set<String>,
)

/**
 * 已认证界面在主线程持有的阅读位置。聊天暂时切到设置时仍保留这些锚点，
 * 更换 Gateway 或登录会话时由所有者替换实例，避免相同会话键复用上个身份的阅读位置。
 */
class ChatReadingPositions {
    private val anchors = linkedMapOf<String, ChatReadingAnchor>()

    internal fun anchorFor(sessionKey: String?): ChatReadingAnchor? = anchors[sessionKey]

    internal fun update(sessionKey: String?, anchor: ChatReadingAnchor?) {
        if (sessionKey == null) return
        // 回到最新消息时删除锚点；更新已有锚点时将该会话移到最近浏览的一端。
        anchors.remove(sessionKey)
        if (anchor == null) return
        if (anchors.size >= 32) anchors.remove(anchors.keys.first())
        anchors[sessionKey] = anchor
    }
}
