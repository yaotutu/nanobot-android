package com.nanobot.android

import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import com.nanobot.android.feature.settings.SETTINGS_SECTION_MODELS
import com.nanobot.android.feature.settings.SETTINGS_SECTION_OVERVIEW
import com.nanobot.android.feature.settings.SETTINGS_SECTION_SYSTEM
import com.nanobot.android.standby.isStandbyVoiceTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun defaultsToChatWhenNoStateWasSaved() {
        assertEquals(RootUiState(), SavedStateHandle().readRootUiState())
    }

    @Test
    fun restoresRootDestinationSessionSettingsSectionAndReturnTarget() {
        val restored = SavedStateHandle(
            mapOf(
                "root.selectedKey" to "websocket:restored",
                "root.destination" to AppDestination.SETTINGS.name,
                "root.draftingNewTopic" to true,
                "root.settingsSection" to "Image",
                "root.returnDestination" to AppDestination.SETTINGS.name,
            ),
        ).readRootUiState()

        assertEquals("websocket:restored", restored.selectedKey)
        assertEquals(AppDestination.SETTINGS, restored.destination)
        assertEquals(true, restored.draftingNewTopic)
        assertEquals("Image", restored.settingsSection)
        assertEquals(AppDestination.SETTINGS, restored.returnDestination)
    }

    @Test
    fun standbyRestoresAndReturnsToTheSameConversation() {
        // 待机只替换根页面，进程恢复和返回都不能清除用户原先的会话或新主题状态。
        val restored = SavedStateHandle(
            mapOf(
                "root.destination" to AppDestination.STANDBY.name,
                "root.selectedKey" to "webui:conversation",
                "root.draftingNewTopic" to true,
            ),
        ).readRootUiState()
        assertEquals(AppDestination.STANDBY, restored.destination)
        assertEquals(restored.copy(destination = AppDestination.CHAT), restored.navigateBackState())
    }

    @Test
    fun pinnedStandbyOverridesRestoredNavigationWithoutReplacingChatSelection() {
        // 冷启动、恢复设置路径和小组件切换选择后，固定待机都仍是可见页面。
        for (destination in AppDestination.entries) {
            val restored = RootUiState(destination = destination, selectedKey = "websocket:ordinary")
            assertEquals(AppDestination.STANDBY, restored.effectiveDestination(standbyMode = true))
            assertEquals(destination, restored.effectiveDestination(standbyMode = false))
            assertEquals("websocket:ordinary", restored.selectedKey)
        }
    }

    @Test
    fun voiceCaptureRequiresDedicatedIdAndMatchingSessionKey() {
        // ChatViewModel 尚未完成切换，或缺少身份绑定时，语音录制都不能继续。
        assertFalse(isStandbyVoiceTarget(null, "ordinary", "websocket:ordinary"))
        assertFalse(isStandbyVoiceTarget("voice", "ordinary", "websocket:ordinary"))
        assertFalse(isStandbyVoiceTarget("voice", "voice", "websocket:ordinary"))
        assertTrue(isStandbyVoiceTarget("voice", "voice", "websocket:voice"))
    }

    @Test
    fun settingsDetailOpenedFromHomeReturnsToSettingsHomeFirst() {
        val restoredDetail = RootUiState(
            destination = AppDestination.SETTINGS,
            settingsSection = SETTINGS_SECTION_MODELS,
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
        val models = RootUiState(
            destination = AppDestination.SETTINGS,
            settingsSection = SETTINGS_SECTION_MODELS,
            returnDestination = AppDestination.CHAT,
        )

        assertEquals(
            models.copy(destination = AppDestination.CHAT),
            models.navigateBackState(),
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
            settingsSection = SETTINGS_SECTION_MODELS,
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
