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
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.persistence.ConversationShortcutStore
import com.nanobot.android.feature.sidebar.ConversationListItem
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 锁定右侧会话入口的尺寸过渡和交互契约。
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
                    onOpen = { key, _ -> openedKey.set(key) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // 已存在的未读直接显示计数，启动时不补播旧预览。
        composeRule.onNodeWithTag("edge_reminder_preview_card").assertDoesNotExist()
        val handle = composeRule.onNodeWithTag("edge_reminder_handle").assertIsDisplayed()
        val collapsedBounds = handle.fetchSemanticsNode().boundsInRoot
        val card = composeRule.onNodeWithTag("edge_reminder_card_session-alpha")
        // 暂停时钟检查展开中段，能捕捉先卸载把手再挂载整张卡片造成的尺寸跳变。
        composeRule.mainClock.autoAdvance = false
        try {
            handle.performClick()
            composeRule.mainClock.advanceTimeBy(120)
            val movingBounds = card.fetchSemanticsNode().boundsInRoot
            composeRule.mainClock.advanceTimeBy(320)
            val expandedBounds = card.fetchSemanticsNode().boundsInRoot
            assertEquals(collapsedBounds.height, movingBounds.height, 1f)
            assertEquals(collapsedBounds.height, expandedBounds.height, 1f)
            assertEquals(collapsedBounds.right, movingBounds.right, 1f)
            assertEquals(collapsedBounds.right, expandedBounds.right, 1f)
            assertTrue(movingBounds.width > collapsedBounds.width && movingBounds.width < expandedBounds.width)

            // 反向收起也保留同一右缘与高度，结束后恢复原来的触控宽度。
            composeRule.onNodeWithTag("edge_reminder_scrim").performClick()
            composeRule.mainClock.advanceTimeBy(112)
            val closingBounds = handle.fetchSemanticsNode().boundsInRoot
            assertEquals(collapsedBounds.height, closingBounds.height, 1f)
            assertEquals(collapsedBounds.right, closingBounds.right, 1f)
            assertTrue(closingBounds.width > collapsedBounds.width && closingBounds.width < expandedBounds.width)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        handle.assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("edge_reminder_stack").assertIsDisplayed()
        composeRule.onNodeWithTag("edge_reminder_card_session-alpha")
            .assertIsDisplayed()
            .assertTextContains("Homebrew 更新慢排查", substring = true)
            .assertTextContains("已确认切换到清华镜像即可解决超时", substring = true)

        // 右侧卡片按方案 2 精简：不得再展示旧开场 preview 或工作区标签。
        assertEquals(0, composeRule.onAllNodesWithText("不应该出现的开场白", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("bypass-router", substring = true).fetchSemanticsNodes().size)

        // 展开单条未读只显示可选卡片，保留空白处和系统返回键两种收起路径。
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
                unread = true,
                workspaceName = "nanobot",
                latestReply = "已整理版本动态",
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
                    onOpen = { _, _ -> },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        composeRule.onNodeWithTag("edge_reminder_handle").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("edge_reminder_stack").assertIsDisplayed()
        composeRule.onNodeWithText("上游最新提交与版本动态").assertIsDisplayed()
        composeRule.onNodeWithText("NanobotKT QA").assertIsDisplayed()
        // 多条会话的后续行共享首行尺寸，防止单行和两行内容使用各自的高度。
        val first = composeRule.onNodeWithTag("edge_reminder_card_run-1").fetchSemanticsNode().boundsInRoot
        val second = composeRule.onNodeWithTag("edge_reminder_card_run-2").fetchSemanticsNode().boundsInRoot
        assertEquals(first.height, second.height, 1f)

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
        val incoming = ConversationListItem("second-unread", "Background task B", "New reply", false, unread = true)
        var conversations by mutableStateOf(
            listOf(
                ConversationListItem(
                    key = "first-running",
                    title = "Background task A",
                    preview = "Step 1 running",
                    pinned = false,
                    running = true,
                ),
            ),
        )

        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationEdgeReminder(
                    conversations = conversations,
                    onOpen = { key, revealLatest ->
                        assertEquals(false, revealLatest)
                        openedKey.set(key)
                        openCount.incrementAndGet()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        composeRule.onNodeWithTag("edge_reminder_handle").performClick()
        // 保持胶囊展开时收到新未读，当前名单应直接追加，并且可以点击进入对应会话。
        composeRule.runOnIdle { conversations = conversations + incoming }
        composeRule.onNodeWithTag("edge_reminder_card_second-unread").performClick()

        composeRule.runOnIdle {
            assertEquals("second-unread", openedKey.get())
            assertEquals(1, openCount.get())
        }
        composeRule.waitUntil(timeoutMillis = 2_000) {
            composeRule.onAllNodesWithTag("edge_reminder_stack").fetchSemanticsNodes().isEmpty()
        }

        // 所有运行状态结束且无其他会话可切换时，入口和旧遮罩一起消失。
        composeRule.runOnIdle { conversations = emptyList() }
        composeRule.onNodeWithTag("edge_reminder_handle").assertDoesNotExist()
        composeRule.onNodeWithTag("edge_reminder_scrim").assertDoesNotExist()
    }

    @Test
    fun autoPreviewShowsNewUnreadAndCanOpenDirectly() {
        val openedKey = AtomicReference<String?>(null)
        val reminders = MutableSharedFlow<String>(extraBufferCapacity = 1)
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
                    onOpen = { key, revealLatest ->
                        assertTrue(revealLatest)
                        openedKey.set(key)
                    },
                    modifier = Modifier.fillMaxSize(),
                    replyReminders = reminders,
                )
            }
        }

        // 异步恢复的未读只恢复胶囊。同一会话之后新增回复，即使未读集合没变也可以预览。
        composeRule.onNodeWithTag("edge_reminder_handle").assertDoesNotExist()
        composeRule.runOnIdle { conversations = listOf(item) }
        composeRule.onNodeWithTag("edge_reminder_handle").assertIsDisplayed()
        composeRule.onNodeWithTag("edge_reminder_preview_card").assertDoesNotExist()
        composeRule.runOnIdle { assertTrue(reminders.tryEmit(item.key)) }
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
    fun autoPreviewWidensAndRetractsTheSameEdgeSurface() {
        val shortcut = ConversationListItem("fixed", "Fixed shortcut", "", pinned = false)
        val incoming = ConversationListItem("incoming", "Upcoming reply", "", pinned = false, unread = true)
        val reminders = MutableSharedFlow<String>(extraBufferCapacity = 1)
        var conversations by mutableStateOf(listOf(shortcut))
        composeRule.setContent {
            NanobotTheme {
                ConversationEdgeReminder(
                    conversations = conversations,
                    modifier = Modifier.fillMaxSize(),
                    onOpen = { _, _ -> },
                    replyReminders = reminders,
                )
            }
        }

        val surface = composeRule.onNodeWithTag("edge_reminder_surface", useUnmergedTree = true)
        val handle = composeRule.onNodeWithTag("edge_reminder_handle")
        val collapsed = surface.fetchSemanticsNode().boundsInRoot
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.runOnIdle {
                conversations = listOf(shortcut, incoming)
                assertTrue(reminders.tryEmit(incoming.key))
            }
            composeRule.mainClock.advanceTimeBy(96)
            val opening = surface.fetchSemanticsNode().boundsInRoot
            composeRule.mainClock.advanceTimeBy(320)
            val opened = surface.fetchSemanticsNode().boundsInRoot

            // 在动效中段验证同一个轮廓连续变宽，并且预览与计数的触控区域相接。
            assertTrue(opening.width > collapsed.width && opening.width < opened.width)
            val preview = composeRule.onNodeWithTag("edge_reminder_preview_card").fetchSemanticsNode().boundsInRoot
            assertEquals(handle.fetchSemanticsNode().boundsInRoot.left, preview.right, 1f)
            composeRule.onNodeWithTag("edge_reminder_scrim").assertDoesNotExist()

            // 预览到期后保持锚点与行高，从当前宽度缩回计数胶囊。
            composeRule.mainClock.advanceTimeBy(3_216)
            val closing = surface.fetchSemanticsNode().boundsInRoot
            assertTrue(closing.width > collapsed.width && closing.width < opened.width)
            composeRule.mainClock.advanceTimeBy(320)
            val closed = surface.fetchSemanticsNode().boundsInRoot
            for (bounds in listOf(opening, opened, closing, closed)) {
                assertEquals(collapsed.right, bounds.right, 1f)
                assertEquals(collapsed.top, bounds.top, 1f)
                assertEquals(collapsed.height, bounds.height, 1f)
            }
            assertEquals(collapsed.width, closed.width, 1f)
            composeRule.onNodeWithTag("edge_reminder_preview_card").assertDoesNotExist()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun flatReminderKeepsExistingRowsInPlaceAndAllowsScrollingToAllUnread() {
        val first = ConversationListItem("fixed", "Fixed conversation", "", pinned = true)
        val second = ConversationListItem("recent", "Recent conversation", "", pinned = false)
        val unread = (1..8).map { index ->
            ConversationListItem("unread-$index", "Unread $index", "", pinned = false, unread = true)
        }
        var conversations by mutableStateOf(listOf(first, second))
        composeRule.setContent {
            NanobotTheme {
                ConversationEdgeReminder(
                    conversations = conversations,
                    onOpen = { _, _ -> },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        composeRule.onNodeWithTag("edge_reminder_handle").performClick()
        val firstRow = composeRule.onNodeWithTag("edge_reminder_card_fixed")
        val secondRow = composeRule.onNodeWithTag("edge_reminder_card_recent")
        val initialFirst = firstRow.fetchSemanticsNode().boundsInRoot
        val initialSecond = secondRow.fetchSemanticsNode().boundsInRoot

        // 即使目录先后两次重排，已展开的固定项与近期项保持在原位置，新增未读可直接滚动点选。
        composeRule.runOnIdle { conversations = listOf(unread.first(), second, first.copy(unread = true)) }
        composeRule.runOnIdle { conversations = unread.reversed() + second + first.copy(unread = true) }
        assertEquals(initialFirst, firstRow.fetchSemanticsNode().boundsInRoot)
        assertEquals(initialSecond, secondRow.fetchSemanticsNode().boundsInRoot)
        composeRule.onNodeWithTag("edge_reminder_list").performScrollToIndex(8)
        composeRule.onNodeWithTag("edge_reminder_card_unread-2").assertIsDisplayed()
        composeRule.onNodeWithTag("edge_reminder_overflow").assertDoesNotExist()
    }

    @Test
    fun hidingForDrawerClosesStackAndDoesNotReplayUnreadOnReturn() {
        val original = ConversationListItem("original", "Existing unread", "", false, unread = true)
        val incoming = original.copy(key = "incoming", title = "Arrived while hidden")
        var conversations by mutableStateOf(listOf(original))
        var visible by mutableStateOf(true)
        val reminders = MutableSharedFlow<String>(extraBufferCapacity = 1)
        composeRule.setContent {
            NanobotTheme {
                ConversationEdgeReminder(
                    conversations,
                    onOpen = { _, _ -> },
                    modifier = Modifier.fillMaxSize(),
                    visible = visible,
                    replyReminders = reminders,
                )
            }
        }
        composeRule.onNodeWithTag("edge_reminder_handle").performClick()
        composeRule.onNodeWithTag("edge_reminder_stack").assertIsDisplayed()

        // 模拟打开会话抽屉或切页。隐藏期间新增未读后，回来只显示数量。
        composeRule.runOnIdle { visible = false }
        composeRule.onNodeWithTag("edge_reminder_scrim").assertDoesNotExist()
        composeRule.onNodeWithTag("edge_reminder_handle").assertDoesNotExist()
        composeRule.runOnIdle {
            conversations = listOf(original, incoming)
            reminders.tryEmit(incoming.key)
        }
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
                    conversations = shortcuts + reminders, allowAutomaticPreview = allowPreview,
                    onOpen = { _, _ -> }, modifier = Modifier.fillMaxSize(),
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

        // 最后一条未读从已展开名单移除时立即撤掉遮罩，之后重新有固定项也先保持收起。
        composeRule.onNodeWithTag("edge_reminder_handle").performClick()
        composeRule.onNodeWithTag("edge_reminder_card_arrival").assertIsDisplayed()
        composeRule.runOnIdle { reminders = emptyList() }
        composeRule.onNodeWithTag("edge_reminder_handle").assertDoesNotExist()
        composeRule.onNodeWithTag("edge_reminder_stack").assertDoesNotExist()
        composeRule.onNodeWithTag("edge_reminder_scrim").assertDoesNotExist()
        composeRule.runOnIdle { shortcuts = listOf(fixed) }
        composeRule.onNodeWithTag("edge_reminder_handle").assertIsDisplayed()
        composeRule.onNodeWithTag("edge_reminder_stack").assertDoesNotExist()
    }

    @Test
    fun deletedPinIsRemovedFromStorageAndInvalidCatalogCannotEraseOtherPins() = runBlocking {
        val store = ConversationShortcutStore(InstrumentationRegistry.getInstrumentation().targetContext)
        val profile = "shortcut-test-${UUID.randomUUID()}"
        try {
            store.setPinned(profile, "first", pinned = true)
            store.setPinned(profile, "deleted", pinned = true)
            store.setPinned(profile, "last", pinned = true)
            store.recordUse(profile, "first") { true }
            store.recordUse(profile, "deleted") { true }
            store.recordUse(profile, "last") { true }
            store.recordUse(profile, "first") { true }
            store.recordUse(profile, "stale") { false }
            assertEquals(listOf("first", "last", "deleted"), store.observe(profile).first().recentKeys)
            // 无效的目录不能清理偏好；确认删除只移除自己的固定项，其余项顺序保持稳定。
            store.retainSessions(profile, emptySet()) { false }
            assertEquals(listOf("first", "deleted", "last"), store.observe(profile).first().pinnedKeys)
            store.removeSession(profile, "deleted")
            assertEquals(listOf("first", "last"), store.observe(profile).first().pinnedKeys)
            assertEquals(listOf("first", "last"), store.observe(profile).first().recentKeys)
            store.retainSessions(profile, setOf("last")) { true }
            assertEquals(listOf("last"), store.observe(profile).first().pinnedKeys)
            // 新打开的会话可能还没进入 Gateway 的列表快照，完整目录也不能清掉刚写入的记录。
            assertEquals(listOf("first", "last"), store.observe(profile).first().recentKeys)
        } finally {
            // 合成身份只供本用例使用，清除偏好时不会触碰手机当前身份或 Gateway 的历史。
            store.removeSession(profile, "first")
            store.removeSession(profile, "last")
            store.removeSession(profile, "stale")
        }
    }
}
