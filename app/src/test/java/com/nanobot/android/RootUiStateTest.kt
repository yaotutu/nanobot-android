package com.nanobot.android

import com.nanobot.android.navigation.AppDestination
import com.nanobot.android.navigation.RootUiState
import com.nanobot.android.navigation.initializeRootUiState
import com.nanobot.android.navigation.navigateBackState
import com.nanobot.android.navigation.readRootUiState
import com.nanobot.android.navigation.writeRootUiState
import androidx.compose.material3.DrawerValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import com.nanobot.android.feature.settings.SETTINGS_SECTION_OVERVIEW
import com.nanobot.android.feature.settings.SETTINGS_SECTION_SYSTEM
import org.junit.Assert.assertEquals
import org.junit.Test

class RootUiStateTest {
    @Test
    fun conversationPaneRequiresExpandedWidthAndUsableHeight() {
        // 窄窗口和低矮横屏都保留抽屉，避免会话侧栏压缩聊天或遮住输入区。
        assertEquals(false, showsConversationPane(839.dp, 900.dp))
        assertEquals(false, showsConversationPane(960.dp, 479.dp))
        assertEquals(true, showsConversationPane(840.dp, 480.dp))
        assertEquals(true, showsConversationPane(960.dp, 600.dp))
    }

    @Test
    fun conversationReminderIgnoresUnanchoredDrawerOnlyInWideChat() {
        // 双栏没有抽屉锚点，Material 仍可能返回 Open 作为移动目标。
        assertEquals(
            true,
            showsConversationReminder(AppDestination.CHAT, false, DrawerValue.Closed, DrawerValue.Open),
        )
        // 窄窗从抽屉开始展开就让出界面，也要等关闭动作真正结束才恢复。
        assertEquals(
            false,
            showsConversationReminder(AppDestination.CHAT, true, DrawerValue.Closed, DrawerValue.Open),
        )
        assertEquals(
            false,
            showsConversationReminder(AppDestination.CHAT, true, DrawerValue.Open, DrawerValue.Closed),
        )
        assertEquals(
            true,
            showsConversationReminder(AppDestination.CHAT, true, DrawerValue.Closed, DrawerValue.Closed),
        )
        assertEquals(
            false,
            showsConversationReminder(AppDestination.SETTINGS, false, DrawerValue.Closed, DrawerValue.Closed),
        )
    }

    @Test
    fun defaultsToNewConversationWhenNoStateWasSaved() {
        assertEquals(RootUiState(), SavedStateHandle().initializeRootUiState(processToken = "process"))
    }

    @Test
    fun processRestartOpensNewConversationEvenWithAnExistingTask() {
        val restoredTask = SavedStateHandle()
        restoredTask.initializeRootUiState(processToken = "previous-process")
        restoredTask.writeRootUiState(
            RootUiState(selectedKey = "websocket:old", destination = AppDestination.SETTINGS),
        )

        // 系统可以把旧任务栈交给新进程，旧的会话和设置页面都不能覆盖新建页。
        assertEquals(RootUiState(), restoredTask.initializeRootUiState(processToken = "new-process"))
        assertEquals(RootUiState(), restoredTask.readRootUiState())
    }

    @Test
    fun taskRecreatedInSameProcessRestoresNavigationAndDraftGuard() {
        val task = SavedStateHandle()
        task.initializeRootUiState(processToken = "same-process")
        val current = RootUiState(selectedKey = "websocket:created", draftingNewTopic = true)
        task.writeRootUiState(current)

        // Activity 重建仍可恢复首发确认中的会话，不触发冷启动的重置。
        assertEquals(current, task.initializeRootUiState(processToken = "same-process"))
    }

    @Test
    fun restoresRootDestinationSessionSettingsSectionAndReturnTarget() {
        val restored = SavedStateHandle(
            mapOf(
                "root.selectedKey" to "websocket:restored",
                "root.destination" to AppDestination.SETTINGS.name,
                "root.draftingNewTopic" to true,
                "root.settingsSection" to SETTINGS_SECTION_SYSTEM,
                "root.returnDestination" to AppDestination.SETTINGS.name,
            ),
        ).readRootUiState()

        assertEquals("websocket:restored", restored.selectedKey)
        assertEquals(AppDestination.SETTINGS, restored.destination)
        assertEquals(true, restored.draftingNewTopic)
        assertEquals(SETTINGS_SECTION_SYSTEM, restored.settingsSection)
        assertEquals(AppDestination.SETTINGS, restored.returnDestination)
    }

    @Test
    fun retiredSettingsDetailRestoresTheSettingsHome() {
        // Android 重建活动可能带回旧设置详情。根状态在恢复时归一化，返回键直接离开设置首页。
        val restored = SavedStateHandle(
            mapOf(
                "root.destination" to AppDestination.SETTINGS.name,
                "root.settingsSection" to "Image",
                "root.returnDestination" to AppDestination.SETTINGS.name,
            ),
        ).readRootUiState()

        assertEquals(AppDestination.SETTINGS, restored.destination)
        assertEquals(SETTINGS_SECTION_OVERVIEW, restored.settingsSection)
        assertEquals(AppDestination.CHAT, restored.navigateBackState().destination)
    }

    @Test
    fun settingsDetailOpenedFromHomeReturnsToSettingsHomeFirst() {
        val restoredDetail = RootUiState(
            destination = AppDestination.SETTINGS,
            settingsSection = SETTINGS_SECTION_SYSTEM,
            returnDestination = AppDestination.SETTINGS,
        )

        assertEquals(
            RootUiState(
                destination = AppDestination.SETTINGS,
                settingsSection = SETTINGS_SECTION_OVERVIEW,
                returnDestination = AppDestination.CHAT,
            ),
            restoredDetail.navigateBackState(),
        )
    }

    @Test
    fun retiredManagementDestinationsRestoreSettingsHome() {
        // 旧任务栈可能仍保存独立管理页面及上一个设置详情，恢复时统一回设置首页。
        listOf("WORKSPACES", "APPS", "SKILLS", "AUTOMATIONS", "CHANNELS", "SECURITY").forEach { route ->
            val restored = SavedStateHandle(
                mapOf(
                    "root.destination" to route,
                    "root.settingsSection" to SETTINGS_SECTION_SYSTEM,
                    "root.returnDestination" to AppDestination.SETTINGS.name,
                ),
            ).readRootUiState()

            assertEquals(RootUiState(destination = AppDestination.SETTINGS), restored)
            assertEquals(RootUiState(), restored.navigateBackState())
        }
    }

    @Test
    fun retiredConversationDestinationReturnsToChatWithSelectionAndDraft() {
        // 旧独立列表由 Chat 内的会话抽屉接替，保留会话选择和新主题保护。
        val restored = SavedStateHandle(
            mapOf(
                "root.destination" to "CONVERSATIONS",
                "root.selectedKey" to "websocket:restored",
                "root.draftingNewTopic" to true,
            ),
        ).readRootUiState()

        assertEquals(RootUiState(selectedKey = "websocket:restored", draftingNewTopic = true), restored)
    }

    @Test
    fun settingsShortcutOpenedFromChatReturnsDirectlyToChat() {
        val gateway = RootUiState(
            destination = AppDestination.SETTINGS,
            settingsSection = SETTINGS_SECTION_SYSTEM,
            returnDestination = AppDestination.CHAT,
        )

        assertEquals(
            gateway.copy(destination = AppDestination.CHAT),
            gateway.navigateBackState(),
        )
    }

    @Test
    fun invalidSavedDestinationAndReturnTargetFallBackToChat() {
        val restored = SavedStateHandle(
            mapOf(
                "root.destination" to "REMOVED_DESTINATION",
                "root.settingsSection" to "",
                "root.returnDestination" to "REMOVED_DESTINATION",
            ),
        ).readRootUiState()

        assertEquals(AppDestination.CHAT, restored.destination)
        assertEquals(SETTINGS_SECTION_OVERVIEW, restored.settingsSection)
        assertEquals(AppDestination.CHAT, restored.returnDestination)
    }

    @Test
    fun legacyNonPageReturnTargetFallsBackToChat() {
        val restored = SavedStateHandle(
            mapOf("root.returnDestination" to "APPS"),
        ).readRootUiState()

        // 旧版本或损坏状态可能保存任意 destination；新导航只允许 Chat/Settings
        // 作为返回目标，避免恢复后生成兄弟 feature 之间的循环返回。
        assertEquals(AppDestination.CHAT, restored.returnDestination)
    }

    @Test
    fun backFromWideSettingsReturnsToChatWithoutChangingSelection() {
        // 双栏中分类列表始终可见，返回不应显示另一页设置或清空正在编辑的会话。
        val state = RootUiState(
            destination = AppDestination.SETTINGS,
            returnDestination = AppDestination.SETTINGS,
            settingsSection = SETTINGS_SECTION_SYSTEM,
            selectedKey = "session-a",
        )
        assertEquals(
            state.copy(destination = AppDestination.CHAT, returnDestination = AppDestination.CHAT),
            state.navigateBackState(skipSettingsOverview = true),
        )
    }

    @Test
    fun backOnChatDoesNotMutateSessionOrDraftState() {
        val chat = RootUiState(
            selectedKey = "websocket:active",
            draftingNewTopic = true,
        )

        assertEquals(chat, chat.navigateBackState())
    }
}
