package com.nanobot.android.navigation

import androidx.lifecycle.SavedStateHandle
import com.nanobot.android.feature.settings.SETTINGS_SECTION_OVERVIEW
import com.nanobot.android.feature.settings.resolveSettingsSection
import java.util.UUID

/** 根页面标识也写入已保存的任务栈，旧标识由读取逻辑兼容。 */
internal enum class AppDestination { CHAT, SETTINGS }

/** 根导航负责页面返回和同一进程内的任务栈恢复。 */
internal data class RootUiState(
    val selectedKey: String? = null,
    val destination: AppDestination = AppDestination.CHAT,
    val draftingNewTopic: Boolean = false,
    val settingsSection: String = SETTINGS_SECTION_OVERVIEW,
    /**
     * 当前非聊天页面的返回目标。
     *
     * 设置首页打开的详情需要回到 Settings，而聊天页的连接排障入口
     * 需要直接回到 Chat。把来源写入 SavedStateHandle，保证同一进程内重建 Activity 时返回行为不漂移。
     */
    val returnDestination: AppDestination = AppDestination.CHAT,
) {
    val sessionSelection: SessionSelection
        get() = SessionSelection(selectedKey, draftingNewTopic)
}

/** Gateway 切换只清除服务端作用域的会话选择，保留用户所在 Settings 页面。 */
internal fun RootUiState.clearGatewayScopedSelection(): RootUiState = copy(
    selectedKey = null,
    draftingNewTopic = false,
)

private const val ROOT_SELECTED_KEY = "root.selectedKey"
private const val ROOT_DESTINATION = "root.destination"
private const val ROOT_DRAFTING_NEW_TOPIC = "root.draftingNewTopic"
private const val ROOT_SETTINGS_SECTION = "root.settingsSection"
private const val ROOT_RETURN_DESTINATION = "root.returnDestination"
private const val ROOT_PROCESS_TOKEN = "root.processToken"
private val rootProcessToken = UUID.randomUUID().toString()

/**
 * Android 冷启动也可能带回旧任务栈。只恢复同一进程保存的导航，确保杀进程后从桌面进入时
 * 直接显示新建会话。进程标识仅限任务状态使用，草稿和显式的小组件跳转由各自的入口恢复。
 */
internal fun SavedStateHandle.initializeRootUiState(processToken: String = rootProcessToken): RootUiState {
    if (get<String>(ROOT_PROCESS_TOKEN) == processToken) return readRootUiState()

    this[ROOT_PROCESS_TOKEN] = processToken
    return RootUiState().also { writeRootUiState(it) }
}

internal fun SavedStateHandle.readRootUiState(): RootUiState {
    val savedDestination = get<String>(ROOT_DESTINATION)
    val retiredSettingsChild =
        savedDestination in setOf("WORKSPACES", "APPS", "SKILLS", "AUTOMATIONS", "CHANNELS", "SECURITY")
    // 兼容旧页面标识：管理页面回到设置首页，旧会话列表回到保有原选择的聊天。
    val destination = if (retiredSettingsChild || savedDestination == AppDestination.SETTINGS.name) {
        AppDestination.SETTINGS
    } else {
        AppDestination.CHAT
    }
    val settingsSection = if (retiredSettingsChild) SETTINGS_SECTION_OVERVIEW else
        resolveSettingsSection(get<String>(ROOT_SETTINGS_SECTION))
    // 回到首页时消除已失效的详情返回栈，下一次返回直接进入聊天。
    val returnDestination = if (destination == AppDestination.SETTINGS && settingsSection != SETTINGS_SECTION_OVERVIEW &&
        get<String>(ROOT_RETURN_DESTINATION) == AppDestination.SETTINGS.name
    ) {
        AppDestination.SETTINGS
    } else {
        AppDestination.CHAT
    }

    return RootUiState(
        selectedKey = get(ROOT_SELECTED_KEY),
        destination = destination,
        draftingNewTopic = get<Boolean>(ROOT_DRAFTING_NEW_TOPIC) ?: false,
        settingsSection = settingsSection,
        returnDestination = returnDestination,
    )
}

/**
 * 计算根页面返回状态，保持实现为纯函数，便于锁定进程恢复后的导航语义。
 *
 * - Settings 内部详情以 Settings 自身作为 returnDestination，第一次返回只回首页；
 * - 从 Chat 直接打开的设置详情以 Chat 为来源，不额外经过 Settings Home。
 */
internal fun RootUiState.navigateBackState(skipSettingsOverview: Boolean = false): RootUiState = when {
    destination == AppDestination.CHAT -> this
    !skipSettingsOverview && returnDestination == AppDestination.SETTINGS ->
        copy(
            settingsSection = SETTINGS_SECTION_OVERVIEW,
            returnDestination = AppDestination.CHAT,
        )
    else ->
        copy(
            destination = AppDestination.CHAT,
            returnDestination = AppDestination.CHAT,
        )
}

internal fun SavedStateHandle.writeRootUiState(value: RootUiState) {
    this[ROOT_SELECTED_KEY] = value.selectedKey
    this[ROOT_DESTINATION] = value.destination.name
    this[ROOT_DRAFTING_NEW_TOPIC] = value.draftingNewTopic
    this[ROOT_SETTINGS_SECTION] = value.settingsSection
    this[ROOT_RETURN_DESTINATION] = value.returnDestination.name
}
