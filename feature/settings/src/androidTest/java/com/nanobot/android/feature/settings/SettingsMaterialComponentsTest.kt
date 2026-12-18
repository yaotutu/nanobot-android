package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.network.GitHubReleaseAsset
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 验证 Settings 已迁移到 Material 3 的共享交互组件。
 *
 * 测试只在本地 Compose Host Activity 中渲染组件，不创建 SettingsViewModel、不读取凭据，
 * 也不会连接真实 Gateway；它锁定的是原生组件提供的开关、单选、按钮和点击语义。
 */
@RunWith(AndroidJUnit4::class)
class SettingsMaterialComponentsTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun settingsHomeKeepsMobileActionsAndDoesNotExposeServerAdministration() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val actions = mutableListOf<String>()
        var connectionStatus by mutableStateOf("Connected")
        var networkAvailable by mutableStateOf(true)
        // 首页测试只记录回调，不触发重连、更新下载或退出等真实操作。
        composeRule.setMaterialContent {
            // 模拟正式页面列表的竖向排布，防止测试宿主将多个分组叠在同一点击区域。
            Column {
                SettingsHomePage(
                    connectionStatus = connectionStatus,
                    networkAvailable = networkAvailable,
                    gatewayEndpoint = "",
                    onReconnect = { actions.add("reconnect") },
                    onManageGateway = { actions.add("gateway") },
                    onOpenAppearance = { actions.add("appearance") },
                    onOpenConversationShortcuts = null,
                    appUpdateState = AppUpdateUiState(AppUpdateBuildInfo("1.0.0", 1, AppReleaseChannel.DEV)),
                    onOpenAppUpdate = { actions.add("update") },
                    onLogout = { actions.add("logout") },
                )
            }
        }
        // 首页版本摘要与更新弹窗使用同一套翻译后的测试版名称。
        composeRule.onNodeWithText(
            resources.getString(R.string.settings_current_app_version, "1.0.0",
                resources.getString(R.string.settings_update_channel_dev)),
        ).assertIsDisplayed()
        // 整行承载管理动作，地址和状态由同一行展示，重连接口仍独立。
        listOf(R.string.settings_gateway_connection, R.string.settings_appearance, R.string.settings_check_app_update)
            .forEach { composeRule.onNodeWithText(resources.getString(it)).performClick() }
        // 退出只能在确认后生效，取消会返回设置并保留原有登录状态。
        val logoutLabel = resources.getString(R.string.settings_log_out)
        val openLogout = composeRule.onNode(hasText(logoutLabel) and !hasAnyAncestor(isDialog()))
        openLogout.performClick()
        composeRule.onNodeWithText(resources.getString(R.string.settings_log_out_confirmation)).assertIsDisplayed()
        composeRule.onNodeWithText(resources.getString(R.string.settings_cancel)).performClick()
        composeRule.runOnIdle { assertEquals(listOf("gateway", "appearance", "update"), actions) }
        openLogout.performClick()
        composeRule.onNode(hasText(logoutLabel) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        composeRule.runOnIdle { assertEquals(listOf("gateway", "appearance", "update", "logout"), actions) }
        listOf(R.string.settings_apps, R.string.settings_models_providers, R.string.settings_channels, R.string.settings_workspaces)
            .forEach { composeRule.onNodeWithText(resources.getString(it)).assertDoesNotExist() }

        // 正常和自动重连中无需额外操作；只有连接失败后才在首页露出恢复入口。
        val reconnect = composeRule.onNodeWithText(resources.getString(R.string.settings_reconnect))
        reconnect.assertDoesNotExist()
        composeRule.runOnIdle { connectionStatus = "Reconnecting" }
        reconnect.assertDoesNotExist()
        composeRule.runOnIdle { connectionStatus = "Connection error" }
        reconnect.assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals("reconnect", actions.last()) }
        // 同一 WebSocket 错误在设备离线时不能给出无效的重连动作。
        composeRule.runOnIdle { networkAvailable = false }
        composeRule.onNodeWithText(resources.getString(R.string.settings_connection_offline)).assertIsDisplayed()
        reconnect.assertDoesNotExist()
    }

    @Test
    fun updateDialogKeepsProgressAndRecoveryVisible() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val closeCount = AtomicInteger(0)
        val retryCount = AtomicInteger(0)
        val update = AppUpdateInfo(
            "1.1.0",
            AppReleaseChannel.DEV,
            "",
            GitHubReleaseAsset("fixture.apk", "", 1_024L),
            2,
        )
        var status: AppUpdateStatus by mutableStateOf(AppUpdateStatus.Checking)
        composeRule.setMaterialContent {
            AppUpdateDialog(
                state = AppUpdateUiState(AppUpdateBuildInfo("1.0.0", 1, AppReleaseChannel.DEV), status),
                onDismiss = { closeCount.incrementAndGet() },
                onCheck = {},
                onDownload = {},
                onReceiveDevUpdatesChange = {},
                onGitHubTokenChange = {},
                onInstall = {},
                onRetry = { retryCount.incrementAndGet() },
            )
        }
        // 忙碌时允许收起窗口；关闭只转发界面事件，检查状态由调用方继续持有。
        composeRule.onNodeWithText(resources.getString(R.string.settings_checking_update_ellipsis)).assertIsDisplayed()
        composeRule.onNodeWithText(resources.getString(R.string.settings_update_continues_after_close)).assertIsDisplayed()
        composeRule.onNodeWithText(resources.getString(R.string.settings_close)).performClick()
        composeRule.runOnIdle {
            assertEquals(1, closeCount.get())
            assertEquals(AppUpdateStatus.Checking, status)
            status = AppUpdateStatus.Downloading(update, AppUpdateProgress(512L, 1_024L))
        }
        // 下载进入同一状态位置；关闭后仍可用原状态重新显示进度，安装动作只在下载完成后出现。
        composeRule.onNodeWithText(
            resources.getString(R.string.settings_downloading_version, update.versionName,
                resources.getString(update.channel.labelResource())),
        ).assertIsDisplayed()
        composeRule.onNodeWithText(resources.getString(R.string.settings_close)).performClick()
        composeRule.runOnIdle { status = AppUpdateStatus.Downloaded(update, "fixture.apk") }
        composeRule.onNodeWithText(resources.getString(R.string.settings_install)).assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(2, closeCount.get())
            status = AppUpdateStatus.Error("Synthetic update check failure", AppUpdateRetryAction.CHECK)
        }
        composeRule.onNodeWithText("Synthetic update check failure").assertIsDisplayed()
        composeRule.onNodeWithText(resources.getString(R.string.settings_check_for_updates)).performClick()
        composeRule.runOnIdle { assertEquals(1, retryCount.get()) }
    }

    @Test
    fun toggleSettingUsesSwitchSemanticsAndPropagatesState() {
        var checked by mutableStateOf(false)
        composeRule.setMaterialContent {
            ToggleSetting(checked = checked, onCheckedChange = { checked = it })
        }

        val switch = composeRule.onNode(isToggleable())
        switch.assertIsDisplayed().assertIsOff().performClick()
        composeRule.runOnIdle { assertEquals(true, checked) }
        switch.assertIsOn()
    }

    @Test
    fun segmentedSettingKeepsExactlyOneSelectedOption() {
        var selectedIndex by mutableIntStateOf(0)
        composeRule.setMaterialContent {
            SegmentedSetting(
                options = listOf("Light", "Dark"),
                selectedIndex = selectedIndex,
                onSelected = { selectedIndex = it },
            )
        }

        composeRule.onNodeWithText("Light").assertIsSelected()
        composeRule.onNodeWithText("Dark").performClick().assertIsSelected()
        composeRule.runOnIdle { assertEquals(1, selectedIndex) }
    }

    @Test
    fun settingsHeaderExposesTitleAndBackAction() {
        val backCount = AtomicInteger(0)
        composeRule.setMaterialContent {
            SettingsHeader(title = "Appearance", onBack = { backCount.incrementAndGet() })
        }

        composeRule.onNodeWithText("Appearance").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(localizedLabel(R.string.settings_back))
            .assertIsDisplayed()
            .assertHasClickAction()
            .performClick()
        composeRule.runOnIdle { assertEquals(1, backCount.get()) }
    }

    @Test
    fun settingsRowPreservesWholeRowClickSemanticsAndText() {
        val clickCount = AtomicInteger(0)
        composeRule.setMaterialContent {
            SettingsRow(
                icon = Icons.Outlined.Settings,
                title = "System",
                subtitle = "Gateway and runtime",
                value = "Connected",
                onClick = { clickCount.incrementAndGet() },
            )
        }

        composeRule.onNodeWithText("System")
            .assertIsDisplayed()
            .assertHasClickAction()
            .performClick()
        composeRule.onNodeWithText("Gateway and runtime").assertIsDisplayed()
        composeRule.onNodeWithText("Connected").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, clickCount.get()) }
    }

    @Test
    fun numberStepperDisablesBoundaryActionAndClampsUpdates() {
        var value by mutableIntStateOf(1)
        composeRule.setMaterialContent {
            NumberStepper(value = value, range = 1..2, onValueChange = { value = it })
        }

        composeRule.onNodeWithContentDescription(localizedLabel(R.string.settings_decrease)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(localizedLabel(R.string.settings_increase))
            .assertIsEnabled()
            .performClick()
        composeRule.runOnIdle { assertEquals(2, value) }
        composeRule.onNodeWithContentDescription(localizedLabel(R.string.settings_increase)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(localizedLabel(R.string.settings_decrease)).assertIsEnabled()
    }

    /** 用指定平板当前语言获取无障碍标签，避免英文硬编码导致中文系统误报。 */
    private fun localizedLabel(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    /** 统一关闭动态色，保证测试只验证组件语义，不受模拟器壁纸主题影响。 */
    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.setMaterialContent(
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false, content = content)
        }
    }
}
