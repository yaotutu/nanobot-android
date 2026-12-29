package com.nanobot.android.feature.sidebar

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanobot.android.core.designsystem.NanobotTheme
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 通过宽屏侧栏与窄屏抽屉共用的入口，锁定会话列表布局及关键交互边界。
 *
 * 测试只渲染本地 UI 模型，并通过回调记录选择和置顶请求；它不会读取 Sidebar 状态、修改
 * Gateway 会话或触发 WebSocket，因此可以在模拟器上安全验证列表组件而不产生真实数据副作用。
 */
@RunWith(AndroidJUnit4::class)
class ConversationListScreenUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun unreadStateIsExposedEvenWhileAnotherTurnIsRunning() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        var unread by mutableStateOf(true)
        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationListDrawerContent(
                    items = listOf(ConversationListItem(
                        key = "fixture",
                        title = "Synthetic conversation",
                        preview = "",
                        pinned = false,
                        running = true,
                        unread = unread,
                    )),
                    selectedKey = null,
                    onOpenSettings = {},
                    onSelect = { unread = false },
                    onNewTopic = {},
                    onTogglePinned = {},
                    onRename = { _, _ -> },
                    onArchive = {},
                    onDelete = {},
                )
            }
        }
        val row = composeRule.onNodeWithText("Synthetic conversation")
        val unreadStatus = SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription,
            resources.getString(R.string.conversation_unread),
        )
        // 运行指示出现时同一个列表项仍播报未读，打开会话后语义同步清除。
        row.assert(unreadStatus).performClick()
        row.assert(!unreadStatus)
    }

    @Test
    fun drawerShowsNewConversationAndSettingsActions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val newTopicRequested = AtomicReference(false)
        val settingsRequested = AtomicReference(false)

        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationListDrawerContent(
                    items = emptyList(),
                    selectedKey = null,
                    onSelect = {},
                    onNewTopic = { newTopicRequested.set(true) },
                    onOpenSettings = { settingsRequested.set(true) },
                    onTogglePinned = {},
                    onRename = { _, _ -> },
                    onArchive = {},
                    onDelete = {},
                )
            }
        }

        // 顶栏必须集中承载搜索、归档、设置与新建操作，且默认收起搜索栏以节省垂直空间。
        composeRule.onNodeWithText(context.getString(R.string.conversation_list_title))
            .assertIsDisplayed()
        composeRule.onAllNodesWithText(context.getString(R.string.conversation_search_hint))
            .assertCountEquals(0)
        composeRule.onNodeWithContentDescription(context.getString(R.string.conversation_search_hint))
            .assertIsDisplayed()
            .assertHasClickAction()
        composeRule.onNodeWithContentDescription(context.getString(R.string.conversation_archived_title))
            .assertIsDisplayed()
            .assertHasClickAction()
        composeRule.onNodeWithContentDescription(context.getString(R.string.conversation_new_topic))
            .assertIsDisplayed()
            .assertHasClickAction()
            .performClick()
        // 设置和新建必须各自触发自己的回调，避免顶栏多个图标按钮互相遮挡。
        composeRule.onNodeWithContentDescription(context.getString(R.string.system_settings))
            .assertIsDisplayed().assertHasClickAction().performClick()
        composeRule.runOnIdle {
            assertEquals(true, newTopicRequested.get())
            assertEquals(true, settingsRequested.get())
        }
    }

    @Test
    fun titleOnlyRowIsCompactAndVerticallyCentered() {
        val items = listOf(
            ConversationListItem("with-workspace", "With workspace", "Recent reply", false, workspaceName = "Research"),
            ConversationListItem("preview-only", "Preview only", "Another reply", false),
            ConversationListItem("empty-preview", "Empty preview", "  ", false),
        )
        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationListDrawerContent(
                    items = items,
                    selectedKey = "with-workspace",
                    onSelect = {},
                    onNewTopic = {},
                    onOpenSettings = {},
                    onTogglePinned = {},
                    onRename = { _, _ -> },
                    onArchive = {},
                    onDelete = {},
                )
            }
        }

        // 摘要、工作区与空摘要不能改变行高，也不能出现在读屏语义里。
        listOf("Recent reply", "Another reply", "Research").forEach { hidden ->
            composeRule.onAllNodesWithText(hidden, useUnmergedTree = true).assertCountEquals(0)
        }
        // 对比整行触控边界，并在未合并语义树中检查标题是否居中。
        val heights = items.map { item ->
            composeRule.onNodeWithText(item.title)
                .assertIsDisplayed()
                .assertHasClickAction()
                .fetchSemanticsNode().boundsInRoot.height
        }
        assertEquals(heights[0], heights[1], 1f)
        assertEquals(heights[1], heights[2], 1f)
        val row = composeRule.onNodeWithText("Empty preview").fetchSemanticsNode().boundsInRoot
        val title = composeRule.onNodeWithText("Empty preview", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(row.center.y, title.center.y, 1f)
    }

    @Test
    fun activityTimesAlignAcrossSelectedPinnedAndRegularRows() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val now = System.currentTimeMillis()
        val item = ConversationListItem(
            key = "timed",
            title = "Timed topic",
            preview = "Hidden preview",
            pinned = true,
            activityTimeMs = now - 10 * 60_000L - 15_000L,
        )
        val items = listOf(
            item,
            // 复制模型时明确替换左栏标题，模拟互不相同的会话。
            item.copy(key = "pinned", sidebarTitle = "Pinned topic", activityTimeMs = now - 11 * 60_000L - 15_000L),
            item.copy(
                key = "regular",
                sidebarTitle = "Regular topic",
                pinned = false,
                activityTimeMs = now - 12 * 60_000L - 15_000L,
            ),
        )
        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationListDrawerContent(
                    items = items,
                    selectedKey = item.key,
                    onSelect = {},
                    onNewTopic = {},
                    onOpenSettings = {},
                    onTogglePinned = {},
                    onRename = { _, _ -> },
                    onArchive = {},
                    onDelete = {},
                )
            }
        }

        // 标题、时间和图钉同处一行，摘要与更多按钮不出现在列表中。
        fun timeText(minutes: Int): String =
            context.resources.getQuantityString(R.plurals.conversation_minutes_ago, minutes, minutes)
        val titleBounds = composeRule.onNodeWithText(item.title, useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val timeBounds = composeRule.onNodeWithText(timeText(10), useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(titleBounds.right <= timeBounds.left)
        assertEquals(titleBounds.center.y, timeBounds.center.y, 1f)
        // 置顶和选中状态不影响时间列的右边界。
        listOf(11, 12).forEach { minutes ->
            val bounds = composeRule.onNodeWithText(timeText(minutes), useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals(timeBounds.right, bounds.right, 1f)
        }
        composeRule.onNodeWithContentDescription(context.getString(R.string.topic_actions)).assertDoesNotExist()
        composeRule.onAllNodesWithText(item.preview, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun selectedRowKeepsTapSelectionAndLongPressActionsSeparate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val selectedKey = AtomicReference<String?>(null)
        val pinnedKey = AtomicReference<String?>(null)
        val item =
            ConversationListItem(
                key = "session-1",
                title = "Material conversation",
                preview = "ListItem preview",
                pinned = false,
            )

        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationListDrawerContent(
                    items = listOf(item),
                    selectedKey = item.key,
                    onOpenSettings = {},
                    onSelect = { selectedKey.set(it.key) },
                    onNewTopic = {},
                    onTogglePinned = { pinnedKey.set(it) },
                    onRename = { _, _ -> },
                    onArchive = {},
                    onDelete = {},
                )
            }
        }

        // 当前会话必须向无障碍服务暴露选中状态，不能只依靠背景色。
        composeRule.onNodeWithText("Material conversation")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHasClickAction()
            .performClick()
        composeRule.runOnIdle { assertEquals("session-1", selectedKey.get()) }

        // 长按当前行打开管理菜单，且不能再次触发 onSelect。
        selectedKey.set(null)
        composeRule.onNodeWithText("Material conversation").performTouchInput { longClick() }
        composeRule.onNodeWithText(context.getString(R.string.pin)).performClick()
        composeRule.runOnIdle {
            assertEquals("session-1", pinnedKey.get())
            assertEquals(null, selectedKey.get())
        }
    }

    @Test
    fun pinningMovesItemAfterMenuDismissAndListRemainsInteractive() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val selectedKey = AtomicReference<String?>(null)
        val pinnedState = AtomicReference(false)

        composeRule.setContent {
            var items by remember {
                mutableStateOf(
                    listOf(
                        ConversationListItem(
                            key = "session-2",
                            title = "Still clickable",
                            preview = "Second",
                            pinned = false,
                        ),
                        ConversationListItem(
                            key = "session-1",
                            title = "Move to pinned",
                            preview = "First",
                            pinned = false,
                        ),
                    ),
                )
            }
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationListDrawerContent(
                    items = items,
                    selectedKey = null,
                    onOpenSettings = {},
                    onSelect = { selectedKey.set(it.key) },
                    onNewTopic = {},
                    onTogglePinned = { key ->
                        // 模拟 Root 收到 optimistic Sidebar 状态后立即把行移入 pinned 分区，
                        // 并同步记录 session-1 的置顶态供断言核对（置顶不再单独渲染分组标题）。
                        items = items.map { item ->
                            if (item.key == key) item.copy(pinned = !item.pinned) else item
                        }
                        pinnedState.set(items.first { it.key == "session-1" }.pinned)
                    },
                    onRename = { _, _ -> },
                    onArchive = {},
                    onDelete = {},
                )
            }
        }

        val movedRow = composeRule.onNodeWithText("Move to pinned")
        val otherRow = composeRule.onNodeWithText("Still clickable")
        // 让待置顶的会话从第二行真正移到第一行，锁定菜单退场与列表重新排序交叠的路径。
        assertTrue(movedRow.fetchSemanticsNode().boundsInRoot.top > otherRow.fetchSemanticsNode().boundsInRoot.top)
        // 普通行通过长按打开同一个菜单，且长按不能切换会话。
        composeRule.onNodeWithContentDescription(context.getString(R.string.topic_actions)).assertDoesNotExist()
        composeRule.onNodeWithText("Move to pinned").performTouchInput { longClick() }
        composeRule.runOnIdle { assertEquals(null, selectedKey.get()) }
        composeRule.onNodeWithText(context.getString(R.string.pin)).performClick()
        composeRule.waitForIdle()

        composeRule.runOnIdle { assertTrue(pinnedState.get()) }
        assertTrue(movedRow.fetchSemanticsNode().boundsInRoot.top < otherRow.fetchSemanticsNode().boundsInRoot.top)
        // 图钉由整行播报为「已置顶」，无需独立的读屏焦点。
        composeRule.onNodeWithText("Move to pinned").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                context.getString(R.string.conversation_pinned),
            ),
        )
        composeRule.onAllNodesWithText(context.getString(R.string.pin)).assertCountEquals(0)
        // Popup 已经退出后，列表中的其他行仍能正常消费点击，锁定“置顶后列表卡死”的回归边界。
        composeRule.onNodeWithText("Still clickable").performClick()
        composeRule.runOnIdle { assertEquals("session-2", selectedKey.get()) }
    }

    @Test
    fun drawerExposesArchiveAndRestoresThroughTheExistingMutation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val restored = AtomicReference<String>()
        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationListDrawerContent(
                    items = emptyList(),
                    archivedItems = listOf(ConversationListItem("archived", "Archived sample", "", false, archived = true)),
                    selectedKey = null,
                    onSelect = {},
                    onNewTopic = {},
                    onOpenSettings = {},
                    onTogglePinned = {},
                    onRename = { _, _ -> },
                    onArchive = restored::set,
                    onDelete = {},
                )
            }
        }

        // 空的活跃列表也必须能在顶栏点击归档图标进入归档页，恢复走现有 Sidebar 回调。
        composeRule.onNodeWithContentDescription(context.getString(R.string.conversation_archived_title)).performClick()
        composeRule.onNodeWithText("Archived sample").assertIsDisplayed()
        composeRule.onNodeWithText("Archived sample").performTouchInput { longClick() }
        composeRule.onNodeWithText(context.getString(R.string.conversation_unarchive)).performClick()
        composeRule.runOnIdle { assertEquals("archived", restored.get()) }
    }

    @Test
    fun drawerTogglesSearchFromTopBarAndFiltersConversations() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val searchHint = context.getString(R.string.conversation_search_hint)
        val items = listOf(
            ConversationListItem("alpha", "Alpha topic", "First preview", false),
            ConversationListItem("beta", "Beta topic", "Second preview", false, workspaceName = "Research lab"),
        )
        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationListDrawerContent(
                    items = items,
                    selectedKey = null,
                    onSelect = {},
                    onNewTopic = {},
                    onOpenSettings = {},
                    onTogglePinned = {},
                    onRename = { _, _ -> },
                    onArchive = {},
                    onDelete = {},
                )
            }
        }

        // 初始状态搜索框收起，列表项直接呈现在顶栏下方。
        composeRule.onAllNodesWithText(searchHint).assertCountEquals(0)
        composeRule.onNodeWithText("Alpha topic").assertIsDisplayed()
        composeRule.onNodeWithText("Beta topic").assertIsDisplayed()

        // 点击顶栏搜索图标后输入框应直接聚焦。performTextInput 本身可能聚焦，所以先断言焦点。
        composeRule.onNodeWithContentDescription(searchHint).performClick()
        val input = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText))
        input.assertIsFocused()
        // 空搜索也能直接退出，且清除和退出不会同时占用两个触控入口。
        val closeSearch = context.getString(R.string.close_conversation_search)
        composeRule.onNodeWithContentDescription(closeSearch).performTouchInput { click() }
        input.assertDoesNotExist()
        composeRule.onNodeWithText("Alpha topic").assertIsDisplayed()
        composeRule.onNodeWithText("Beta topic").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(searchHint).performClick()
        input.assertIsFocused()
        // 筛选结果显示实际命中的简介，名称不含查询词时仍能看出对应关系。
        input.performTextInput("First")
        composeRule.onNodeWithText("Alpha topic").assertIsDisplayed()
        composeRule.onAllNodesWithText("Beta topic").assertCountEquals(0)
        composeRule.onNodeWithText("First preview", useUnmergedTree = true).assertIsDisplayed()

        // 无匹配时也只有输入框里的清除按钮。实际触摸后应收起搜索并恢复完整列表。
        input.performTextInput("NoMatch")
        composeRule.onNodeWithText(context.getString(R.string.conversation_no_results)).assertIsDisplayed()
        val clearSearch = context.getString(R.string.clear_search)
        composeRule.onAllNodesWithContentDescription(clearSearch).assertCountEquals(1)
        composeRule.onNodeWithContentDescription(searchHint).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(clearSearch).performTouchInput { click() }
        input.assertDoesNotExist()
        composeRule.onNodeWithText("Alpha topic").assertIsDisplayed()
        composeRule.onNodeWithText("Beta topic").assertIsDisplayed()

        // 重新打开时会再次聚焦空搜索，命中结果的清除按钮也走同一条恢复路径。
        composeRule.onNodeWithContentDescription(searchHint).performClick()
        input.assertIsFocused().performTextInput("Research")
        composeRule.onNodeWithText("Beta topic").assertIsDisplayed()
        composeRule.onNodeWithText("Research lab", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onAllNodesWithText("Alpha topic").assertCountEquals(0)
        composeRule.onNodeWithContentDescription(clearSearch).performClick()
        input.assertDoesNotExist()
        composeRule.onNodeWithContentDescription(searchHint).assertIsDisplayed()
        composeRule.onNodeWithText("Alpha topic").assertIsDisplayed()
    }

    @Test
    fun moreMenuTogglesQuickSwitchPinIndependentlyOfSidebarPin() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sidebarPin = AtomicReference<String?>(null)
        val opened = AtomicReference<String?>(null)
        val item = ConversationListItem("sample", "Shortcut sample", "", pinned = false)
        var shortcutPinnedKeys by mutableStateOf(emptyList<String>())
        composeRule.setContent {
            NanobotTheme {
                ConversationListDrawerContent(
                    items = listOf(item),
                    selectedKey = null,
                    onSelect = { opened.set(it.key) },
                    onNewTopic = {},
                    onOpenSettings = {},
                    onTogglePinned = { sidebarPin.set(it) },
                    onRename = { _, _ -> },
                    onArchive = {},
                    onDelete = {},
                    shortcutPinnedKeys = shortcutPinnedKeys,
                    onSetShortcutPinned = { key, pinned ->
                        shortcutPinnedKeys = if (pinned) listOf(key) else emptyList()
                    },
                )
            }
        }

        // 快捷固定直接从更多菜单访问，既不会进入会话也不会调用服务器侧栏置顶。
        val more = composeRule.onNodeWithContentDescription(context.getString(R.string.topic_actions))
        more.performClick()
        composeRule.onNodeWithText(context.getString(R.string.pin_shortcut)).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(item.key), shortcutPinnedKeys)
            assertEquals(null, sidebarPin.get())
            assertEquals(null, opened.get())
        }
        more.performClick()
        composeRule.onNodeWithText(context.getString(R.string.unpin_shortcut)).performClick()
        composeRule.runOnIdle {
            assertTrue(shortcutPinnedKeys.isEmpty())
            assertEquals(null, sidebarPin.get())
            assertEquals(null, opened.get())
        }
    }

    @Test
    fun pendingConversationDisablesMutationMenu() {
        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ConversationListDrawerContent(
                    items = listOf(
                        ConversationListItem(
                            key = "session-pending",
                            title = "Pending conversation",
                            preview = "Waiting",
                            pinned = false,
                            pending = true,
                        ),
                    ),
                    selectedKey = "session-pending",
                    onOpenSettings = {},
                    onSelect = {},
                    onNewTopic = {},
                    onTogglePinned = {},
                    onRename = { _, _ -> },
                    onArchive = {},
                    onDelete = {},
                )
            }
        }

        // 写操作进行中仍可浏览会话，长按管理动作在语义树中不可用，避免重复提交。
        composeRule.onNodeWithText("Pending conversation")
            .assertHasClickAction()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
    }
}
