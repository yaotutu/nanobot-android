package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.ui.ChatTopStatusBar
import com.nanobot.android.feature.chat.ui.SESSION_INFO_TABLET_TAG
import com.nanobot.android.feature.chat.ui.SessionInfoSheet
import com.nanobot.android.feature.chat.ui.usesExpandedSessionInfo
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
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
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import com.nanobot.android.core.transport.TransportStatus
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 验证只读标题、独立详情入口以及连接状态提示的布局和无障碍语义。 */
@RunWith(AndroidJUnit4::class)
class ChatTopStatusBarUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun sessionDetailsArrangeMetadataAndJobsForWindowWidth() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val closeCount = AtomicInteger(0)
        val modelOpenCount = AtomicInteger(0)
        val renameCount = AtomicInteger(0)
        val recoveryCount = AtomicInteger(0)
        val networkAvailable = mutableStateOf(true)
        val transportStatus = mutableStateOf(TransportStatus.OPEN)
        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                SessionInfoSheet(
                    title = "Test conversation",
                    sessionKey = "websocket:fixture",
                    workspaceName = "Test workspace",
                    modelName = "Test model",
                    transportStatus = transportStatus.value,
                    networkAvailable = networkAvailable.value,
                    hasPromptNavigator = false,
                    hasWorkspaceAccess = true,
                    renamePending = false,
                    renameFailed = false,
                    loadJobs = { emptyList() },
                    visible = true,
                    onRename = { renameCount.incrementAndGet() },
                    onClearRenameError = {},
                    onOpenPromptNavigator = {},
                    onOpenModel = { modelOpenCount.incrementAndGet() },
                    onOpenWorkspaceAccess = {},
                    onClose = { closeCount.incrementAndGet() },
                    onOpenConnectionSettings = { recoveryCount.incrementAndGet() },
                )
            }
        }

        // 标题入口在两套容器保持关闭语义；宽窗把自动任务放右侧，避免底部弹层占满会话区。
        // 详情里的当前模型行负责打开选择器，宽窄布局共用同一个点击回调。
        val modelRow = composeRule.onNodeWithText(context.getString(R.string.session_info_model))
            .assertIsDisplayed().assertHasClickAction()
        val model = modelRow.fetchSemanticsNode().boundsInRoot
        modelRow.performClick()
        composeRule.runOnIdle { assertEquals(1, modelOpenCount.get()) }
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
        // 状态行仅在需要排障时可点。设备离线与传输错误重叠时，仍显示设备离线。
        val connection = composeRule.onNodeWithText(context.getString(R.string.session_info_connection))
        connection.assertHasNoClickAction()
        composeRule.runOnIdle { transportStatus.value = TransportStatus.RECONNECTING }
        connection.assertHasNoClickAction()
        composeRule.runOnIdle { transportStatus.value = TransportStatus.CLOSED }
        connection.assertHasClickAction()
        composeRule.runOnIdle { networkAvailable.value = false }
        composeRule.onNodeWithText(context.getString(R.string.connection_status_offline)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.connection_status_disconnected)).assertDoesNotExist()
        connection.performClick()
        composeRule.runOnIdle {
            assertEquals(1, recoveryCount.get())
            networkAvailable.value = true
            transportStatus.value = TransportStatus.OPEN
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
        // 标题栏只承载独立详情，模型行在详情里才出现。
        composeRule.onNodeWithText(context.getString(R.string.session_info_model)).assertDoesNotExist()
        // 全局设置已移入会话抽屉，聊天标题栏不再暴露重复入口。
        composeRule.onAllNodesWithContentDescription(context.getString(R.string.system_settings)).assertCountEquals(0)
        composeRule.runOnIdle {
            assertEquals(1, sessionInfoOpenCount.get())
            assertEquals(1, drawerOpenCount.get())
        }

        // 正常连接时收起短提示，独立的详情入口仍可查看完整状态。
        composeRule.onNodeWithText(context.getString(R.string.connection_status_connected)).assertDoesNotExist()
        // 顶部不应再把会话标题下面撑出 Workspace 或状态文字第二行。
        composeRule.onAllNodesWithText(context.getString(R.string.session_info_workspace))
            .assertCountEquals(0)
    }

    @Test
    fun connectionLabelsKeepTopBarHeightAndActionsInPlace() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val longTitle = "这是一个用于验证顶部栏在窄屏中仍然稳定显示操作入口的超长会话标题"
        val connection = mutableStateOf(TransportStatus.OPEN to true)
        val detailsCount = AtomicInteger(0)
        var warningColor = Color.Unspecified
        var errorColor = Color.Unspecified
        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                warningColor = NanobotThemeDefaults.statusColors.warning
                errorColor = MaterialTheme.colorScheme.error
                ChatTopStatusBar(
                    title = longTitle,
                    transportStatus = connection.value.first,
                    networkAvailable = connection.value.second,
                    onOpenDrawer = {},
                    onOpenSessionInfo = { detailsCount.incrementAndGet() },
                    modifier = Modifier.width(320.dp).testTag("chat_test_top_bar"),
                )
            }
        }

        val title = composeRule.onNodeWithText(longTitle).assertIsDisplayed()
        val menu = composeRule.onNodeWithContentDescription(context.getString(R.string.open_navigation))
            .assertIsDisplayed().assertHasClickAction()
        val details = composeRule.onNodeWithContentDescription(context.getString(R.string.session_info_title))
            .assertIsDisplayed().assertHasClickAction()
        val titleBounds = title.fetchSemanticsNode().boundsInRoot
        val detailsBounds = details.fetchSemanticsNode().boundsInRoot
        val bar = composeRule.onNodeWithTag("chat_test_top_bar")
        val barBounds = bar.fetchSemanticsNode().boundsInRoot

        // 用窄窗和长标题验证同一行中的空间分配。提示只影响标题可用宽度，按钮和栏高保持不变。
        val cases = listOf(
            Triple(TransportStatus.CONNECTING, true, R.string.chat_top_status_connecting),
            Triple(TransportStatus.RECONNECTING, true, R.string.chat_top_status_reconnecting),
            Triple(TransportStatus.CLOSED, true, R.string.chat_top_status_disconnected),
            Triple(TransportStatus.RECONNECTING, false, R.string.chat_top_status_offline),
        )
        for ((status, online, labelRes) in cases) {
            composeRule.runOnIdle { connection.value = status to online }
            val statusText = composeRule.onNodeWithText(context.getString(labelRes))
                .assertIsDisplayed().assertHasNoClickAction()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            // 读取实际应用的字色，覆盖重连遇到设备离线时优先显示红色的情况。
            val layouts = mutableListOf<TextLayoutResult>()
            statusText.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                assertTrue(action(layouts))
            }
            val expectedColor = if (online && status != TransportStatus.CLOSED) warningColor else errorColor
            assertEquals(expectedColor, layouts.single().layoutInput.style.color)
            val statusBounds = statusText.fetchSemanticsNode().boundsInRoot
            val currentTitleBounds = title.fetchSemanticsNode().boundsInRoot
            assertTrue(currentTitleBounds.right <= statusBounds.left)
            assertTrue(statusBounds.right <= detailsBounds.left)
            assertTrue(statusBounds.center.y in titleBounds.top..titleBounds.bottom)
            assertEquals(titleBounds.top, currentTitleBounds.top)
            assertEquals(detailsBounds, details.fetchSemanticsNode().boundsInRoot)
            assertEquals(barBounds, bar.fetchSemanticsNode().boundsInRoot)
            menu.assertIsDisplayed()
        }
        details.performClick()
        composeRule.runOnIdle {
            assertEquals(1, detailsCount.get())
            connection.value = TransportStatus.OPEN to true
        }
        // 恢复连接后让出提示占用的横向空间，标题恢复原来的测量宽度。
        composeRule.onNodeWithText(context.getString(R.string.chat_top_status_offline)).assertDoesNotExist()
        assertEquals(titleBounds, title.fetchSemanticsNode().boundsInRoot)
    }
}
