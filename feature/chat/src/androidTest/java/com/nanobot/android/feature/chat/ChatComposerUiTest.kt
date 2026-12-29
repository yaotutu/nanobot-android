package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.composer.CHAT_INPUT_CONTAINER_TEST_TAG
import com.nanobot.android.feature.chat.composer.Composer
import com.nanobot.android.feature.chat.composer.ComposerLayout
import com.nanobot.android.feature.chat.composer.ComposerPrimaryActionButton
import com.nanobot.android.feature.chat.composer.ComposerUiState
import com.nanobot.android.feature.chat.composer.SlashCommandPickerHost
import com.nanobot.android.feature.chat.composer.SlashCommandPickerState
import com.nanobot.android.feature.chat.composer.canChooseSlashCommand
import com.nanobot.android.feature.chat.media.ComposerAttachment
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.model.OutboundMedia
import com.nanobot.android.core.model.SlashCommand
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 在设备上直接渲染生产 Composer 的轻量仪器测试。
 *
 * 测试刻意使用空白本地状态，不读取登录凭据、真实会话或 Gateway 数据。这样既能验证输入组件
 * 的真实 Compose 布局与交互，也不会把用户数据写入截图、UI dump 或测试日志。
 */
@RunWith(AndroidJUnit4::class)
class ChatComposerUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun composerRendersCompactControlsAndKeepsCoreActionsReachable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val composerState = mutableStateOf(ComposerUiState())
        val darkTheme = mutableStateOf(false)
        val imagePickCount = AtomicInteger(0)

        composeRule.setContent {
            NanobotTheme(darkTheme = darkTheme.value, dynamicColor = false) {
                Column(
                    modifier =
                        Modifier.fillMaxSize()
                            .background(androidx.compose.material3.MaterialTheme.colorScheme.background)
                            .testTag(COMPOSER_TEST_ROOT),
                ) {
                    // Spacer 模拟真实聊天页的时间轴，把 Composer 固定在屏幕底部，确保截图中的
                    // 尺寸关系、系统导航栏避让和实际页面一致，而不是孤立地测量一个组件。
                    Spacer(Modifier.weight(1f))
                    ComposerLayout(
                        state = composerState.value,
                        active = false,
                        commandChoices = emptyList(),
                        commandPicker = remember { SlashCommandPickerState() },
                        skills = emptyList(),
                        cliApps = emptyList(),
                        mcpPresets = emptyList(),
                        placeholder = context.getString(R.string.composer_placeholder),
                        onTextChange = { text, cursor ->
                            composerState.value =
                                composerState.value.copy(text = text, cursorPosition = cursor)
                        },
                        onSelectSkillMention = {},
                        onSelectCapabilityMention = {},
                        onSend = {},
                        onStop = {},
                        onRemoveAttachment = { index ->
                            composerState.value = composerState.value.copy(
                                attachments = composerState.value.attachments.filterIndexed { itemIndex, _ ->
                                    itemIndex != index
                                },
                            )
                        },
                        onPickImages = { imagePickCount.incrementAndGet() },
                        onPickFiles = {},
                    )
                }
            }
        }

        val attachmentDescription = context.getString(R.string.add_attachment)
        val sendDescription = context.getString(R.string.send)
        val placeholder = context.getString(R.string.composer_placeholder)
        val conversationDescription = context.getString(R.string.open_conversation_list)

        composeRule.onNode(hasTestTag(COMPOSER_TEST_ROOT)).assertIsDisplayed()
        // 会话列表已迁移到顶部 Menu 打开的 Drawer；底部输入区不再保留第二个会话入口，
        // 防止同一功能出现两个互相竞争的触控位置。
        composeRule.onAllNodesWithContentDescription(conversationDescription).assertCountEquals(0)
        composeRule.onNode(hasTestTag(CHAT_INPUT_CONTAINER_TEST_TAG)).assertIsDisplayed()
        // 可见占位由输入框统一标记；无障碍树只能从可编辑节点获得提示，不能再读一个同名文本。
        composeRule.onNodeWithContentDescription(placeholder).assertIsDisplayed()
        composeRule.onNodeWithText(placeholder).assertDoesNotExist()
        // 空草稿时发送动作保持可见但不可用；输入文字后应立即变为可发送状态。
        composeRule.onNodeWithContentDescription(sendDescription).assertIsNotEnabled()
        saveRootScreenshot(SCREENSHOT_LIGHT_EMPTY)

        val attachmentNode =
            composeRule.onNodeWithContentDescription(attachmentDescription).assertIsDisplayed()
        attachmentNode.performClick()
        // Popup 位于独立窗口，不能把它的 boundsInRoot 与主窗口中的“+”按钮直接比较；
        // 这里验证菜单真实可见且动作可达，具体锚点定位规则由 JVM 纯逻辑测试覆盖。
        val fileItem = composeRule.onNodeWithText(context.getString(R.string.attach_file)).assertIsDisplayed()
        // Popup 中的菜单项宽度必须受控，不能沿用窗口最大宽度把两项铺满平板。
        val fileItemWidthDp = fileItem.fetchSemanticsNode().boundsInRoot.width / context.resources.displayMetrics.density
        assertTrue("Attachment menu item was ${fileItemWidthDp}dp wide", fileItemWidthDp <= 281f)
        composeRule.onNodeWithText(context.getString(R.string.attach_image))
            .assertIsDisplayed()
            .performClick()
        composeRule.runOnIdle { assertEquals(1, imagePickCount.get()) }

        composeRule.onNodeWithContentDescription(placeholder).performTextInput("Simulator draft")
        composeRule.onNodeWithContentDescription(sendDescription).assertIsEnabled()
        saveRootScreenshot(SCREENSHOT_LIGHT_DRAFT)

        // 同一生产组件切换暗色主题后再次截图，验证透明底栏与描边没有依赖浅色背景。
        composeRule.runOnIdle { darkTheme.value = true }
        saveRootScreenshot(SCREENSHOT_DARK_DRAFT)

        // 构造超过首屏范围的文件和图片，区分点击文件名、预览图片、移除这三种交互。
        val imageData = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAYAAABytg0kAAAAEUlEQVR4nGP4z8DwH4QZYAwAR8oH+WdZbrcAAAAASUVORK5CYII="
        val files = (1..6).map { number ->
            val image = number == 6
            val name = "nanobot-synthetic-attachment-$number.${if (image) "png" else "txt"}"
            ComposerAttachment(
                uri = Uri.parse("content://nanobot.test/$number"),
                name = name,
                mimeType = if (image) "image/png" else "text/plain",
                bytes = if (image) 74 else 1,
                outbound = OutboundMedia(dataUrl = if (image) imageData else "data:text/plain;base64,QQ==", name = name),
            )
        }
        composeRule.runOnIdle { composerState.value = composerState.value.copy(attachments = files) }
        val allAttachments = context.resources.getQuantityString(R.plurals.composer_attachment_count, 6, 6)
        composeRule.onNodeWithContentDescription(allAttachments).assertIsDisplayed()
        composeRule.onNodeWithText(files.first().name).assertIsDisplayed().performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(files, composerState.value.attachments) }

        composeRule.onNodeWithText(files.last().name).performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNode(hasContentDescription(files.last().name) and hasAnyAncestor(isDialog())).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.close)).performClick()
        composeRule.onNodeWithContentDescription(allAttachments).assertIsDisplayed()
        val removeActions = composeRule.onAllNodesWithContentDescription(context.getString(R.string.remove_attachment))
        removeActions[files.lastIndex].performScrollTo().performClick()
        composeRule.onNodeWithContentDescription(
            context.resources.getQuantityString(R.plurals.composer_attachment_count, 5, 5),
        ).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(files.dropLast(1), composerState.value.attachments) }
    }

    @Test
    fun slashPickerStaysInsideConversationAndPreservesDraftOnCancel() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val composerState = mutableStateOf(ComposerUiState())
        val sends = AtomicInteger()
        val status = SlashCommand(
            command = "/status",
            title = "Status",
            description = "Show status",
            icon = "terminal",
            lifecycle = "side_channel",
        )
        val conversation = mutableStateOf(0)
        val chatPaneTag = "chat-pane"
        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                Row(Modifier.fillMaxSize()) {
                    // 真实宿主与侧栏同级。左侧点击切换会话时，旧状态应立即丢弃，不恢复旧文本的焦点。
                    androidx.compose.material3.TextButton(onClick = { conversation.value += 1 }) {
                        androidx.compose.material3.Text("Other conversation")
                    }
                    val picker = remember(conversation.value) { SlashCommandPickerState() }
                    val commands = listOf(status)
                    SlashCommandPickerHost(
                        state = picker,
                        commands = commands,
                        visible = picker.isOpen && composerState.value.canChooseSlashCommand(editable = true),
                        onSelect = { selected ->
                            composerState.value = composerState.value.copy(
                                text = selected.command,
                                cursorPosition = selected.command.length,
                            )
                        },
                        modifier = Modifier.weight(1f).testTag(chatPaneTag),
                    ) {
                        Spacer(Modifier.weight(1f))
                        ComposerLayout(
                            state = composerState.value,
                            active = false,
                            commandChoices = commands,
                            commandPicker = picker,
                            skills = emptyList(),
                            cliApps = emptyList(),
                            mcpPresets = emptyList(),
                            placeholder = context.getString(R.string.composer_placeholder),
                            onTextChange = { text, cursor ->
                                composerState.value = composerState.value.copy(text = text, cursorPosition = cursor)
                            },
                            onSelectSkillMention = {},
                            onSelectCapabilityMention = {},
                            onSend = { sends.incrementAndGet() },
                            onStop = {},
                            onRemoveAttachment = {},
                            onPickImages = {},
                            onPickFiles = {},
                        )
                    }
                }
            }
        }

        val input = composeRule.onNodeWithContentDescription(context.getString(R.string.composer_placeholder))
        val add = composeRule.onNodeWithContentDescription(context.getString(R.string.composer_add_options))
        val menuCommand = composeRule.onNodeWithText(context.getString(R.string.composer_commands))
        val option = composeRule.onNodeWithText(status.command)
        val close = composeRule.onNodeWithContentDescription(context.getString(R.string.close))
        // 点击打开面板不会写入触发字符；输入 "/" 后取消仍要保留字符，允许继续输入普通路径。
        add.performClick()
        menuCommand.performClick()
        option.assertIsDisplayed()
        val pane = composeRule.onNode(hasTestTag(chatPaneTag)).getUnclippedBoundsInRoot()
        val heading = composeRule.onNodeWithText(context.getString(R.string.slash_commands_label))
        assertTrue(heading.getUnclippedBoundsInRoot().left > pane.left)
        composeRule.onNodeWithText("Other conversation").performTouchInput { click() }
        option.assertDoesNotExist()
        composeRule.runOnIdle { assertEquals("", composerState.value.text) }
        input.performTextInput("/")
        option.assertIsDisplayed()
        close.performClick()
        composeRule.runOnIdle { assertEquals("/", composerState.value.text) }
        input.performTextInput("tmp/child")
        option.assertDoesNotExist()
        add.performClick()
        menuCommand.assertIsNotEnabled()
        composeRule.onNodeWithText(context.getString(R.string.attach_file)).assertIsEnabled()
        // 透过菜单之外的会话区点击关闭 Popup，再清理文本重新访问命令入口。
        composeRule.onNodeWithText("Other conversation").performTouchInput { click() }
        composeRule.runOnIdle { assertEquals("/tmp/child", composerState.value.text) }
        // 选择后只更新草稿，不走发送回调。
        input.performTextClearance()
        add.performClick()
        menuCommand.performClick()
        option.performClick()
        composeRule.runOnIdle {
            assertEquals("/status", composerState.value.text)
            assertEquals(0, sends.get())
        }
    }

    @Test
    fun stopButtonBecomesDisabledWhileStopRequestIsPending() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val stopping = mutableStateOf(false)
        val stopCount = AtomicInteger(0)

        composeRule.setContent {
            NanobotTheme(darkTheme = false, dynamicColor = false) {
                ComposerPrimaryActionButton(
                    showSendAction = false,
                    stopButton = true,
                    sendEnabled = false,
                    sending = false,
                    stopping = stopping.value,
                    controlColor = androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant,
                    sendColor = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                    sendContentColor = androidx.compose.material3.MaterialTheme.colorScheme.onPrimary,
                    onSend = {},
                    onStop = { stopCount.incrementAndGet() },
                )
            }
        }

        val stopDescription = context.getString(R.string.stop)
        composeRule.onNodeWithContentDescription(stopDescription).assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals(1, stopCount.get())
            stopping.value = true
        }
        // pending 时同一个无障碍节点保留“停止”语义，但按钮变为 disabled，视觉内容切换为 spinner。
        composeRule.onNodeWithContentDescription(stopDescription).assertIsNotEnabled()
    }

    private fun saveRootScreenshot(fileName: String) {
        composeRule.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val outputDir = requireNotNull(context.getExternalFilesDir(null))
        val outputFile = File(outputDir, fileName)
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        outputFile.outputStream().use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                "Failed to encode Composer screenshot"
            }
        }
    }

    private companion object {
        const val COMPOSER_TEST_ROOT = "composer_test_root"
        const val SCREENSHOT_LIGHT_EMPTY = "composer-light-empty.png"
        const val SCREENSHOT_LIGHT_DRAFT = "composer-light-draft.png"
        const val SCREENSHOT_DARK_DRAFT = "composer-dark-draft.png"
    }
}
