package com.nanobot.android

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.feature.sidebar.ConversationListItem
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 锁定右侧贴边提醒（形态 A：滑出卡片栈）的交互与视觉契约。
 *
 * 测试仅使用本地合成会话条目，不会访问真实凭据、网络或 Gateway 数据：
 * - 单条未读点击把手后应先滑出摘要卡片而非直接抢跳；
 * - 展开后点击卡片外空白遮罩即可自动收起，不渲染“收起”按钮；
 * - 点击展开列表中的任意卡片应传出对应会话 key；
 * - 新未读到达时自动滑出单条预览卡，可直接点击打开。
 */
@RunWith(AndroidJUnit4::class)
class ConversationEdgeReminderUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun singleUnreadItemExpandsCardStackInsteadOfJumpingImmediately() {
        val openedKey = AtomicReference<String?>(null)
        val item = ConversationListItem(
            key = "session-alpha",
            title = "Homebrew 更新慢排查",
            preview = "不应该出现的开场白",
            pinned = false,
            unread = true,
            workspaceName = "bypass-router",
            latestReply = "已确认切换到清华镜像即可解决超时",
        )

        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationEdgeReminder(
                    conversations = listOf(item),
                    onOpen = { openedKey.set(it) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // 首次出现未读会先自动预览 3.5 秒，推进 Compose 测试时钟待其自动缩回贴边把手后再校验点击展开交互。
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(4_000L)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("edge_reminder_handle").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("edge_reminder_handle").performClick()
        composeRule.onNodeWithTag("edge_reminder_stack").assertIsDisplayed()
        composeRule.onNodeWithTag("edge_reminder_card_session-alpha")
            .assertIsDisplayed()
            .assertTextContains("Homebrew 更新慢排查", substring = true)
            .assertTextContains("已确认切换到清华镜像即可解决超时", substring = true)

        // 右侧卡片按方案 2 精简：不得再展示旧开场 preview 或工作区标签。
        assertEquals(0, composeRule.onAllNodesWithText("不应该出现的开场白", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("bypass-router", substring = true).fetchSemanticsNodes().size)

        // 点击单条未读的把手只应滑出卡片栈供预览，不得直接跳离当前对话，也不得出现“收起”按钮。
        composeRule.runOnIdle { assertEquals(null, openedKey.get()) }
        composeRule.onAllNodesWithText("收起", substring = true).fetchSemanticsNodes().let {
            assertEquals(0, it.size)
        }
        composeRule.onAllNodesWithText("Collapse", substring = true).fetchSemanticsNodes().let {
            assertEquals(0, it.size)
        }
    }

    @Test
    fun tappingOutsideScrimCollapsesExpandedStack() {
        val items = listOf(
            ConversationListItem(
                key = "run-1",
                title = "上游最新提交与版本动态",
                preview = "正在整理改动说明",
                pinned = false,
                running = true,
                workspaceName = "nanobot",
            ),
            ConversationListItem(
                key = "run-2",
                title = "NanobotKT QA",
                preview = "Running tool step",
                pinned = false,
                running = true,
            ),
        )

        composeRule.setContent {
            NanobotTheme(darkTheme = true, dynamicColor = false) {
                ConversationEdgeReminder(
                    conversations = items,
                    onOpen = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        composeRule.onNodeWithTag("edge_reminder_handle").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("edge_reminder_stack").assertIsDisplayed()
        composeRule.onNodeWithText("上游最新提交与版本动态").assertIsDisplayed()
        composeRule.onNodeWithText("NanobotKT QA").assertIsDisplayed()

        // 点击卡片栈外空白遮罩区域应立即收起回右侧把手。
        composeRule.onNodeWithTag("edge_reminder_scrim").performClick()
        composeRule.waitUntil(timeoutMillis = 2_000) {
            composeRule.onAllNodesWithTag("edge_reminder_stack").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("edge_reminder_handle").assertIsDisplayed()
    }

    @Test
    fun tappingCardOpensConversationAndCollapsesStack() {
        val openedKey = AtomicReference<String?>(null)
        val openCount = AtomicInteger(0)
        var conversations by mutableStateOf(
            listOf(
                ConversationListItem(
                    key = "first-running",
                    title = "Background task A",
                    preview = "Step 1 running",
                    pinned = false,
                    running = true,
                ),
                ConversationListItem(
                    key = "second-running",
                    title = "Background task B",
                    preview = "Step 2 running",
                    pinned = false,
                    running = true,
                ),
            ),
        )

        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationEdgeReminder(
                    conversations = conversations,
                    onOpen = { key ->
                        openedKey.set(key)
                        openCount.incrementAndGet()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        composeRule.onNodeWithTag("edge_reminder_handle").performClick()
        composeRule.onNodeWithTag("edge_reminder_card_second-running").performClick()

        composeRule.runOnIdle {
            assertEquals("second-running", openedKey.get())
            assertEquals(1, openCount.get())
        }
        composeRule.waitUntil(timeoutMillis = 2_000) {
            composeRule.onAllNodesWithTag("edge_reminder_stack").fetchSemanticsNodes().isEmpty()
        }

        // 清空剩余条目后，提醒组件整体卸载。
        conversations = emptyList()
        composeRule.waitUntil(timeoutMillis = 2_000) {
            composeRule.onAllNodesWithTag("edge_reminder_handle").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun autoPreviewShowsNewUnreadAndCanOpenDirectly() {
        val openedKey = AtomicReference<String?>(null)
        val item = ConversationListItem(
            key = "new-unread",
            title = "NanobotKT QA",
            preview = "旧的开场问题",
            pinned = false,
            unread = true,
            workspaceName = "workspace",
            latestReply = "这是最后一条实际回复",
        )

        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationEdgeReminder(
                    conversations = listOf(item),
                    onOpen = { openedKey.set(it) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // 新未读到达时直接滑出单条预览卡片且不附带遮罩，展示小标题 + 最新回复且支持直接点进对话。
        composeRule.onNodeWithTag("edge_reminder_preview_card")
            .assertIsDisplayed()
            .assertTextContains("NanobotKT QA", substring = true)
            .assertTextContains("这是最后一条实际回复", substring = true)
        assertEquals(0, composeRule.onAllNodesWithText("旧的开场问题", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("edge_reminder_scrim").fetchSemanticsNodes().size)

        composeRule.onNodeWithTag("edge_reminder_preview_card").performClick()
        composeRule.runOnIdle { assertEquals("new-unread", openedKey.get()) }
    }
}
