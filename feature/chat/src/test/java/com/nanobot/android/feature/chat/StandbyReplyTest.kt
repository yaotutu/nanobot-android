package com.nanobot.android.feature.chat

import com.nanobot.android.core.model.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StandbyReplyTest {
    @Test
    fun voicePromptOnlyAddsNonBlankInstructions() {
        // 停用或未填写的提示词不改变发送的转写；启用时才添加独立段落。
        assertEquals("转写", standbyVoiceMessage("转写", "  "))
        assertEquals("简短回答\n\n转写", standbyVoiceMessage("转写", " 简短回答 "))
    }

    @Test
    fun onlySpeaksSettledAssistantTextForTheRequestedTurn() {
        val answer = UiMessage("answer", "assistant", "Confirmed answer.", createdAt = 1, turnId = "request")
        val snapshot = ChatUiState(
            activeTurnId = "request",
            messages = listOf(
                answer.copy(id = "old", turnId = "other", content = "Old reply"),
                answer.copy(id = "progress", kind = "progress", content = "Tool update"),
                answer.copy(id = "stream", isStreaming = true, content = "Partial answer"),
                answer,
            ),
        )
        // 已见到正文也要等该轮结束，完成后从同一轮选出可播报文本。
        assertNull(snapshot.standbyReply("request"))
        assertEquals("Confirmed answer.", snapshot.copy(activeTurnId = null).standbyReply("request"))
        assertNull(snapshot.copy(activeTurnId = null).standbyReply("unknown"))
    }
}
