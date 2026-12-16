package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.model.NEW_TOPIC_WORKSPACE_SELECTOR_TEST_TAG
import com.nanobot.android.feature.chat.model.NewTopicWorkspaceSelector
import com.nanobot.android.feature.chat.model.WORKSPACE_DIRECTORY_PANE_TEST_TAG
import com.nanobot.android.feature.chat.model.WORKSPACE_LOCATIONS_PANE_TEST_TAG
import com.nanobot.android.feature.chat.model.usesExpandedWorkspacePicker
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.model.DefaultAccessMode
import com.nanobot.android.core.model.WorkspaceAccessMode
import com.nanobot.android.core.model.WorkspaceControls
import com.nanobot.android.core.model.WorkspaceDirectories
import com.nanobot.android.core.model.WorkspaceDirectory
import com.nanobot.android.core.model.WorkspaceScope
import com.nanobot.android.core.model.WorkspacesPayload
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkspaceSelectionUiTest {
    @get:Rule val composeRule = createComposeRule()
    private val defaultScope = WorkspaceScope("/srv/default", "Default", WorkspaceAccessMode.RESTRICTED)
    private val catalog = WorkspacesPayload(1, DefaultAccessMode.DEFAULT, defaultScope, WorkspaceControls(true, false))
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun selectorAcceptsServerPathWithoutAnyHistory() {
        var selected: WorkspaceScope? = null
        composeRule.setContent {
            NanobotTheme {
                NewTopicWorkspaceSelector(defaultScope, catalog, enabled = true, onSelect = { selected = it })
            }
        }

        // 即使没有历史候选，也能编辑服务器目录；相对路径不能提交。
        composeRule.onNodeWithTag(NEW_TOPIC_WORKSPACE_SELECTOR_TEST_TAG).assertHasClickAction().performClick()
        val path = composeRule.onNodeWithText(context.getString(R.string.workspace_manual_path))
        val apply = composeRule.onNodeWithText(context.getString(R.string.workspace_use_path))
        path.performTextReplacement("relative")
        apply.assertIsNotEnabled()
        path.performTextReplacement("/srv/new")
        apply.performClick()
        composeRule.runOnIdle { assertEquals("/srv/new", selected?.projectPath) }
    }

    @Test
    fun directoryListOpensImmediatelyAndNavigationDoesNotConfirm() {
        var selected: WorkspaceScope? = null
        val child = WorkspaceDirectory("/srv/default/child", "Child directory")
        val sub = WorkspaceDirectory("/srv/default/child/sub", "Subdirectory")
        val browsingCatalog = catalog.copy(controls = WorkspaceControls(true, false, canBrowseDirectories = true))
        composeRule.setContent {
            NanobotTheme {
                NewTopicWorkspaceSelector(
                    defaultScope,
                    browsingCatalog,
                    enabled = true,
                    onSelect = { selected = it },
                    browseWorkspace = { path, _ ->
                        // 用本地固定目录模拟两页；点击目录只载入其内容，确认前不得回调。
                        if (path == child.path) WorkspaceDirectories(child.path, defaultScope.projectPath, listOf(sub))
                        else WorkspaceDirectories(defaultScope.projectPath, "/srv", listOf(child))
                    },
                )
            }
        }

        composeRule.onNodeWithTag(NEW_TOPIC_WORKSPACE_SELECTOR_TEST_TAG).performClick()
        // 双栏让快捷位置与目录同时可见；窄窗继续从工具栏按需打开快捷位置。
        val window = context.resources.configuration
        val locations = composeRule.onNodeWithTag(WORKSPACE_LOCATIONS_PANE_TEST_TAG)
        if (usesExpandedWorkspacePicker(window.screenWidthDp, window.screenHeightDp)) {
            locations.assertIsDisplayed()
            composeRule.onNodeWithText(context.getString(R.string.workspace_default_project)).assertIsDisplayed()
        } else {
            locations.assertDoesNotExist()
        }
        composeRule.onNodeWithText(child.name).assertIsDisplayed().performClick()
        composeRule.onNodeWithText(sub.name).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(null, selected) }
        composeRule.onNodeWithText(context.getString(R.string.workspace_use_path)).performClick()
        composeRule.runOnIdle { assertEquals(child.path, selected?.projectPath) }
    }

    @Test
    fun directoryFilterDistinguishesFailureFromNoMatchesAndCanBeCleared() {
        val child = WorkspaceDirectory("/srv/default/child", "Child directory")
        val browsingCatalog = catalog.copy(controls = WorkspaceControls(true, false, canBrowseDirectories = true))
        val filteredRequests = mutableListOf<Pair<String, String>>()
        composeRule.setContent {
            NanobotTheme {
                NewTopicWorkspaceSelector(
                    defaultScope,
                    browsingCatalog,
                    enabled = true,
                    onSelect = { error("Browsing must not confirm a workspace") },
                    browseWorkspace = { path, filter ->
                        if (filter.isNotEmpty()) {
                            // 同一筛选先失败、重试后返回空结果，覆盖两种原本容易混淆的状态。
                            filteredRequests += path to filter
                            check(filteredRequests.size > 1)
                        }
                        WorkspaceDirectories(path, "/srv", if (filter.isEmpty()) listOf(child) else emptyList())
                    },
                )
            }
        }

        composeRule.onNodeWithTag(NEW_TOPIC_WORKSPACE_SELECTOR_TEST_TAG).performClick()
        val filter = context.getString(R.string.workspace_filter_directories)
        val unavailable = context.getString(R.string.workspace_directory_unavailable)
        val empty = context.getString(R.string.workspace_no_matching_directories)
        val retry = context.getString(R.string.retry_message)
        val pane = composeRule.onNodeWithTag(WORKSPACE_DIRECTORY_PANE_TEST_TAG)
        composeRule.onNodeWithText(filter).performTextReplacement("missing")
        // 等待真实防抖结束后再滚动，错误或空态可能处于停靠键盘下方的可滚动区域。
        composeRule.waitUntil(5_000) { composeRule.runOnIdle { filteredRequests.size == 1 } }
        pane.performScrollToNode(hasText(unavailable))
        composeRule.onNodeWithText(unavailable).assertIsDisplayed()
        pane.performScrollToNode(hasText(retry))
        composeRule.onNodeWithText(retry).performClick()
        composeRule.waitUntil(5_000) { composeRule.runOnIdle { filteredRequests.size == 2 } }
        pane.performScrollToNode(hasText(empty))
        composeRule.onNodeWithText(empty).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.workspace_no_directories)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(context.getString(R.string.workspace_clear_directory_filter))
            .performClick()
        pane.performScrollToNode(hasText(child.name))
        composeRule.onNodeWithText(child.name).assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(List(2) { defaultScope.projectPath to "missing" }, filteredRequests)
        }
    }

    @Test
    fun selectingDefaultRestoresGatewayScope() {
        var selected: WorkspaceScope? = null
        composeRule.setContent {
            NanobotTheme {
                NewTopicWorkspaceSelector(
                    defaultScope.copy(projectPath = "/srv/other", projectName = "Other"),
                    catalog,
                    enabled = true,
                    onSelect = { selected = it },
                )
            }
        }

        // 默认入口返回网关给出的完整范围，而不只复制目录名。
        composeRule.onNodeWithTag(NEW_TOPIC_WORKSPACE_SELECTOR_TEST_TAG).performClick()
        composeRule.onNodeWithText(context.getString(R.string.workspace_use_default)).performClick()
        composeRule.runOnIdle { assertEquals(defaultScope, selected) }
    }

    @Test
    fun unavailableCapabilityDisplaysScopeWithoutSelector() {
        composeRule.setContent {
            NanobotTheme {
                NewTopicWorkspaceSelector(defaultScope, catalog.copy(controls = WorkspaceControls(false, false)), true, {})
            }
        }

        // 已知目录仍可见，但网关未开放切换时不给出无效的点击入口。
        composeRule.onNodeWithText(context.getString(R.string.current_workspace, "Default")).assertIsDisplayed()
        composeRule.onNodeWithTag(NEW_TOPIC_WORKSPACE_SELECTOR_TEST_TAG).assertDoesNotExist()
    }
}
