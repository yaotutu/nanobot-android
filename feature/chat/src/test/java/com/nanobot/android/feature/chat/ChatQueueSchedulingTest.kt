package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.composer.ChatQueueState
import com.nanobot.android.feature.chat.composer.ComposerUiState
import com.nanobot.android.feature.chat.composer.queueDispatchTriggers
import com.nanobot.android.core.persistence.ComposerDraftPayload
import com.nanobot.android.core.persistence.ComposerQueue
import com.nanobot.android.core.persistence.ComposerQueueDelivery
import com.nanobot.android.core.persistence.ComposerQueueItem
import com.nanobot.android.core.persistence.ComposerQueueScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatQueueSchedulingTest {
    @Test
    fun resumesOnChatReturnAndReconnectWithoutRetryingOnBusyAlone() = runTest {
        val owner = ComposerQueueScope("profile", "session")
        val item = ComposerQueueItem("turn", ComposerDraftPayload("message", 7), autoSend = true)
        val queue = MutableStateFlow(ChatQueueState(owner, ComposerQueue(listOf(item))))
        val chat = MutableStateFlow(
            ChatUiState(sessionKey = "session", chatId = "chat", activeTurnId = "active", recoveryConnectionGeneration = 1),
        )
        val composer = MutableStateFlow(ComposerUiState())
        val visible = MutableStateFlow(false)
        val connection = MutableStateFlow<Long?>(1)
        val attempts = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            queueDispatchTriggers(chat, composer, queue, visible, connection).collect {
                it?.let { trigger -> attempts += trigger.id }
            }
        }

        // Settings 中回合结束不能启动下一条；回到聊天页后同一队首重新具备发送条件。
        chat.value = chat.value.copy(activeTurnId = null)
        runCurrent()
        assertEquals(emptyList<String>(), attempts)
        visible.value = true
        runCurrent()
        assertEquals(listOf("turn"), attempts)

        // 未获 Gateway 状态时只释放 busy，不能把单次检查变成持续轮询。
        queue.value = queue.value.copy(busy = true)
        runCurrent()
        queue.value = queue.value.copy(busy = false)
        runCurrent()
        assertEquals(listOf("turn"), attempts)
        connection.value = 2
        runCurrent()
        assertEquals(listOf("turn"), attempts)
        // 新连接收到会话快照前不可出队；待用户处理期间仍保留同一个队首。
        chat.value = chat.value.copy(
            recoveryConnectionGeneration = 2,
            recovery = com.nanobot.android.core.model.ChatRecoveryState("recovery-1", "awaiting_user"),
        )
        runCurrent()
        assertEquals(listOf("turn"), attempts)
        chat.value = chat.value.copy(recovery = null, turnFailure = ChatTurnFailure("model", "rate_limit"))
        runCurrent()
        assertEquals(listOf("turn"), attempts)
        chat.value = chat.value.copy(turnFailure = null)
        runCurrent()
        assertEquals(listOf("turn", "turn"), attempts)

        // 结果未知时仍需核对，即使原回合在运行，真正发不发送由投递状态决定。
        chat.value = chat.value.copy(activeTurnId = "other")
        queue.value = queue.value.copy(queue = ComposerQueue(listOf(item.copy(delivery = ComposerQueueDelivery.UNKNOWN))))
        runCurrent()
        assertEquals(listOf("turn", "turn", "turn"), attempts)
        chat.value = chat.value.copy(activeTurnId = null)
        runCurrent()
        assertEquals(listOf("turn", "turn", "turn", "turn"), attempts)
    }
}
