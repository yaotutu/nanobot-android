package com.nanobotkt.feature.chat

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanobotkt.core.designsystem.NanobotTheme
import com.nanobotkt.core.transport.TransportStatus
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 验证只读标题、独立详情入口以及连接状态角标的布局和无障碍语义。 */
@RunWith(AndroidJUnit4::class)
class ChatTopStatusBarUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun sessionDetailsArrangeMetadataAndJobsForWindowWidth() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val closeCount = AtomicInteger(0)
        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                SessionInfoSheet(
                    title = "Test conversation",
                    sessionKey = "websocket:fixture",
                    workspaceName = "Test workspace",
                    modelName = "Test model",
                    transportStatus = TransportStatus.OPEN,
                    hasPromptNavigator = false,
                    hasWorkspaceAccess = true,
                    renamePending = false,
                    renameFailed = false,
                    loadJobs = { emptyList() },
                    visible = true,
                    onRename = {},
                    onClearRenameError = {},
                    onOpenPromptNavigator = {},
                    onOpenModel = {},
                    onOpenWorkspaceAccess = {},
                    onClose = { closeCount.incrementAndGet() },
                )
            }
        }

        // 标题入口在两套容器保持关闭语义；宽窗把自动任务放右侧，避免底部弹层占满会话区。
        val model = composeRule.onNodeWithText(context.getString(R.string.session_info_model))
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val jobs = composeRule.onNodeWithText(context.getString(R.string.session_info_automations))
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val window = context.resources.configuration
        val tablet = composeRule.onNodeWithTag(SESSION_INFO_TABLET_TAG)
        if (usesExpandedSessionInfo(window.screenWidthDp, window.screenHeightDp)) {
            tablet.assertIsDisplayed()
            assertTrue(jobs.left > model.right)
        } else {
            tablet.assertDoesNotExist()
            assertTrue(jobs.top > model.bottom)
        }
        composeRule.onNodeWithContentDescription(context.getString(R.string.close)).performClick()
        composeRule.runOnIdle { assertEquals(1, closeCount.get()) }
    }

    @Test
    fun titleIsReadOnlyAndSeparateActionsOpenSessionInfoAndDrawer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sessionInfoOpenCount = AtomicInteger(0)
        val drawerOpenCount = AtomicInteger(0)

        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ChatTopStatusBar(
                    title = "Test conversation",
                    transportStatus = TransportStatus.OPEN,
                    onOpenDrawer = { drawerOpenCount.incrementAndGet() },
                    onOpenSessionInfo = { sessionInfoOpenCount.incrementAndGet() },
                )
            }
        }

        val titleNode = composeRule.onNodeWithText("Test conversation")
        val menuNode = composeRule.onNodeWithContentDescription(context.getString(R.string.open_navigation))
        val infoNode = composeRule.onNodeWithContentDescription(context.getString(R.string.session_info_title))
        titleNode.assertIsDisplayed().assertHasNoClickAction()
        menuNode.assertIsDisplayed().assertHasClickAction().performClick()
        infoNode.assertIsDisplayed().assertHasClickAction().performClick()
        // 全局设置已移入会话抽屉，聊天标题栏不再暴露重复入口。
        composeRule.onAllNodesWithContentDescription(context.getString(R.string.system_settings)).assertCountEquals(0)
        composeRule.runOnIdle {
            assertEquals(1, sessionInfoOpenCount.get())
            assertEquals(1, drawerOpenCount.get())
        }

        // 正常连接属于无需用户处理的成功状态，顶部既不显示绿色标记，也不占据 actions 宽度。
        composeRule
            .onAllNodesWithContentDescription(context.getString(R.string.connection_status_connected))
            .assertCountEquals(0)
        // 顶部不应再把会话标题下面撑出 Workspace 或状态文字第二行。
        composeRule.onAllNodesWithText(context.getString(R.string.session_info_workspace))
            .assertCountEquals(0)
    }

    @Test
    fun connectingUsesAccessibleAnimatedStatusDotAndLongTitleKeepsActionsReachable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val longTitle = "这是一个用于验证顶部栏在窄屏中仍然稳定显示操作入口的超长会话标题"

        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ChatTopStatusBar(
                    title = longTitle,
                    transportStatus = TransportStatus.RECONNECTING,
                    onOpenDrawer = {},
                    onOpenSessionInfo = {},
                )
            }
        }

        val titleNode = composeRule.onNodeWithText(longTitle)
        val menuNode = composeRule.onNodeWithContentDescription(context.getString(R.string.open_navigation))
        val connectionNode =
            composeRule.onNodeWithContentDescription(context.getString(R.string.connection_status_connecting))

        titleNode.assertIsDisplayed()
        connectionNode.assertIsDisplayed()
        menuNode.assertIsDisplayed().assertHasClickAction()

        val titleBounds = titleNode.fetchSemanticsNode().boundsInRoot
        val connectionBounds = connectionNode.fetchSemanticsNode().boundsInRoot
        val menuBounds = menuNode.fetchSemanticsNode().boundsInRoot
        val rootBounds = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        // Badge 的语义边界应明显小于标准操作按钮，并附着在标题右侧，而不是成为独立 action。
        // Menu 已迁移到左侧 navigationIcon，因此不能再沿用旧设置按钮位于右侧时的左右关系断言。
        check(connectionBounds.width < menuBounds.width / 2f)
        check(connectionBounds.center.x > titleBounds.center.x)
        check(menuBounds.right < rootBounds.center.x)
        check(titleBounds.left >= rootBounds.left && titleBounds.right <= rootBounds.right)
    }
}
