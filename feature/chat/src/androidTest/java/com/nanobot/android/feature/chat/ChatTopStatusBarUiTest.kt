package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.ui.ChatTopStatusBar
import com.nanobot.android.feature.chat.ui.SESSION_INFO_TABLET_TAG
import com.nanobot.android.feature.chat.ui.SessionInfoSheet
import com.nanobot.android.feature.chat.ui.usesExpandedSessionInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.transport.TransportStatus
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
        val renameCount = AtomicInteger(0)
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
                    onRename = { renameCount.incrementAndGet() },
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
        // 清空必须留在同一个编辑框，且不能发起重命名；重新输入后保存才恢复可用。
        composeRule.onNodeWithContentDescription(context.getString(R.string.close)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(context.getString(R.string.rename_topic)).performClick()
        composeRule.onNodeWithContentDescription(context.getString(R.string.session_info_clear_title)).performClick()
        val editor = composeRule.onNode(hasSetTextAction())
        editor.assertTextEquals("")
        val save = composeRule.onNodeWithContentDescription(context.getString(R.string.save))
        save.assertIsNotEnabled()
        editor.performTextInput("New title")
        editor.assertTextEquals("New title")
        save.assertIsEnabled()
        composeRule.runOnIdle { assertEquals(0, renameCount.get()) }
        composeRule.onNodeWithText(context.getString(R.string.close)).performClick()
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
    fun connectingUsesReadableStatusAndLongTitleKeepsActionsReachable() {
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
            composeRule.onNodeWithText(context.getString(R.string.chat_status_reconnecting))

        titleNode.assertIsDisplayed()
        connectionNode.assertIsDisplayed()
        menuNode.assertIsDisplayed().assertHasClickAction()

        val titleBounds = titleNode.fetchSemanticsNode().boundsInRoot
        val connectionBounds = connectionNode.fetchSemanticsNode().boundsInRoot
        val menuBounds = menuNode.fetchSemanticsNode().boundsInRoot
        val rootBounds = composeRule.onRoot().fetchSemanticsNode().boundsInRoot
        // 连接文字位于标题下方，并保留左侧菜单的触控空间。
        check(connectionBounds.top >= titleBounds.bottom)
        check(connectionBounds.left >= menuBounds.right)
        check(menuBounds.right < rootBounds.center.x)
        check(titleBounds.left >= rootBounds.left && titleBounds.right <= rootBounds.right)
    }

    @Test
    fun offlineStatusOpensGatewaySettingsWithoutOpeningSessionInfo() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val recoveryCount = AtomicInteger(0)
        val detailsCount = AtomicInteger(0)
        composeRule.setContent {
            NanobotTheme {
                ChatTopStatusBar(
                    title = "Test conversation",
                    transportStatus = TransportStatus.CLOSED,
                    networkAvailable = false,
                    onOpenDrawer = {},
                    onOpenSessionInfo = { detailsCount.incrementAndGet() },
                    onOpenConnectionSettings = { recoveryCount.incrementAndGet() },
                )
            }
        }
        // 离线提示整行可点击，与右侧会话详情独立；连接错误标签不会同时出现。
        composeRule.onNodeWithText(context.getString(R.string.connection_status_disconnected)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.connection_status_offline))
            .assertIsDisplayed().assertHasClickAction().performClick()
        composeRule.runOnIdle {
            assertEquals(1, recoveryCount.get())
            assertEquals(0, detailsCount.get())
        }
    }
}
