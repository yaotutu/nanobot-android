package com.nanobot.android

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.persistence.ConversationShortcutStore
import com.nanobot.android.feature.sidebar.ConversationListItem
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

        // 已存在的未读直接显示计数，启动时不补播旧预览。
        composeRule.onNodeWithTag("edge_reminder_preview_card").assertDoesNotExist()
        composeRule.onNodeWithTag("edge_reminder_handle").assertIsDisplayed().performClick()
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

        // 清空活动后，右侧入口仍可展开。
        conversations = emptyList()
        composeRule.onNodeWithTag("edge_reminder_handle").assertIsDisplayed().performClick()
        // 展开空名单后没有任何操作按钮。设置入口只存在于独立设置页。
        val stack = hasTestTag("edge_reminder_stack")
        composeRule.onAllNodes(hasClickAction() and (stack or hasAnyAncestor(stack))).assertCountEquals(0)
    }

    @Test
    fun autoPreviewShowsNewUnreadAndCanOpenDirectly() {
        val openedKey = AtomicReference<String?>(null)
        var conversations by mutableStateOf(emptyList<ConversationListItem>())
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
                    conversations = conversations,
                    onOpen = { openedKey.set(it) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // 观察建立后才追加未读，验证确实是本次抵达而不是首屏已有记录触发的预览。
        composeRule.runOnIdle { conversations = listOf(item) }
        composeRule.onNodeWithTag("edge_reminder_preview_card")
            .assertIsDisplayed()
            .assertTextContains("NanobotKT QA", substring = true)
            .assertTextContains("这是最后一条实际回复", substring = true)
        assertEquals(0, composeRule.onAllNodesWithText("旧的开场问题", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("edge_reminder_scrim").fetchSemanticsNodes().size)

        composeRule.onNodeWithTag("edge_reminder_preview_card").performClick()
        composeRule.runOnIdle { assertEquals("new-unread", openedKey.get()) }
    }

    @Test
    fun hidingForDrawerClosesStackAndDoesNotReplayUnreadOnReturn() {
        val original = ConversationListItem("original", "Existing unread", "", false, unread = true)
        val incoming = original.copy(key = "incoming", title = "Arrived while hidden")
        var conversations by mutableStateOf(listOf(original))
        var visible by mutableStateOf(true)
        composeRule.setContent {
            NanobotTheme {
                ConversationEdgeReminder(conversations, onOpen = {}, modifier = Modifier.fillMaxSize(), visible = visible)
            }
        }
        composeRule.onNodeWithTag("edge_reminder_handle").performClick()
        composeRule.onNodeWithTag("edge_reminder_stack").assertIsDisplayed()

        // 模拟打开会话抽屉或切页。隐藏期间新增未读后，回来只显示数量。
        composeRule.runOnIdle { visible = false }
        composeRule.onNodeWithTag("edge_reminder_scrim").assertDoesNotExist()
        composeRule.onNodeWithTag("edge_reminder_handle").assertDoesNotExist()
        composeRule.runOnIdle { conversations = listOf(original, incoming) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { visible = true }
        composeRule.onNodeWithTag("edge_reminder_preview_card").assertDoesNotExist()
        composeRule.onNodeWithTag("edge_reminder_stack").assertDoesNotExist()
        composeRule.onNodeWithTag("edge_reminder_handle").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("edge_reminder_card_incoming").assertIsDisplayed()
    }

    @Test
    fun suppressingAutomaticPreviewKeepsQuickAccessAndDropsDeletedItems() {
        val fixed = ConversationListItem("fixed", "Fixed shortcut", "", pinned = false)
        val arrival = ConversationListItem("arrival", "New reply", "", pinned = false, unread = true)
        var shortcuts by mutableStateOf(listOf(fixed))
        var reminders by mutableStateOf(emptyList<ConversationListItem>())
        var allowPreview by mutableStateOf(false)
        composeRule.setContent {
            NanobotTheme {
                ConversationEdgeReminder(
                    conversations = reminders, shortcuts = shortcuts, allowAutomaticPreview = allowPreview,
                    onOpen = {}, modifier = Modifier.fillMaxSize(),
                )
            }
        }
        // 输入期间收到消息时仍可展开名单；删除不留下占位行，也不会在键盘收起后补播预览。
        composeRule.runOnIdle { reminders = listOf(arrival) }
        composeRule.onNodeWithTag("edge_reminder_handle").performClick()
        composeRule.onNodeWithTag("edge_reminder_card_fixed").assertIsDisplayed()
        composeRule.runOnIdle { shortcuts = emptyList() }
        composeRule.onNodeWithTag("edge_reminder_card_fixed").assertDoesNotExist()
        composeRule.onNodeWithTag("edge_reminder_scrim").performClick()
        composeRule.runOnIdle { allowPreview = true }
        composeRule.onNodeWithTag("edge_reminder_preview_card").assertDoesNotExist()
    }

    @Test
    fun deletedPinIsRemovedFromStorageAndInvalidCatalogCannotEraseOtherPins() = runBlocking {
        val store = ConversationShortcutStore(InstrumentationRegistry.getInstrumentation().targetContext)
        val profile = "shortcut-test-${UUID.randomUUID()}"
        try {
            store.setPinned(profile, "first", pinned = true)
            store.setPinned(profile, "deleted", pinned = true)
            store.setPinned(profile, "last", pinned = true)
            // 无效的目录不能清理偏好；确认删除只移除自己的固定项，其余项顺序保持稳定。
            store.retainSessions(profile, emptySet()) { false }
            assertEquals(listOf("first", "deleted", "last"), store.observe(profile).first().pinnedKeys)
            store.setPinned(profile, "deleted", pinned = false)
            assertEquals(listOf("first", "last"), store.observe(profile).first().pinnedKeys)
            store.retainSessions(profile, setOf("last")) { true }
            assertEquals(listOf("last"), store.observe(profile).first().pinnedKeys)
        } finally {
            // 合成身份只供本用例使用，清除偏好时不会触碰手机当前身份或 Gateway 的历史。
            store.retainSessions(profile, emptySet()) { true }
        }
    }
}
