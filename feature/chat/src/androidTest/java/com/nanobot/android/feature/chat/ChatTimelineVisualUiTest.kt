package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.media.TimelinePlaybackCoordinator
import com.nanobot.android.feature.chat.media.MessageMediaBlock
import com.nanobot.android.feature.chat.ui.AgentActivityCluster
import com.nanobot.android.feature.chat.ui.AssistantTimelineMessage
import com.nanobot.android.feature.chat.ui.MarkdownDocument
import com.nanobot.android.feature.chat.ui.UserTimelineMessage
import com.nanobot.android.feature.chat.timeline.ChatTimelineItem
import com.nanobot.android.feature.chat.timeline.UserMessageDeliveryState
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.model.ToolProgressEvent
import com.nanobot.android.core.model.UiMediaAttachment
import com.nanobot.android.core.model.UiMessage
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 在设备上组合渲染本轮精修涉及的生产时间轴组件。
 *
 * 测试数据全部在内存中构造，不读取真实会话、登录凭据或 Gateway；截图只包含固定示例文本，用于核对
 * 长 Prompt 气泡宽度、Markdown 标题层级和已完成 Activity 的视觉权重，不承担像素级快照断言。
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalFoundationApi::class)
class ChatTimelineVisualUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun timelineImageUsesLocalPixelsUntilSignedImageCanBeDisplayed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val localColor = android.graphics.Color.BLUE
        val remoteColor = android.graphics.Color.GREEN
        val localBytes = ByteArrayOutputStream().apply { writeSolidPng(this, localColor) }.toByteArray()
        val localUrl = "data:image/png;base64," + android.util.Base64.encodeToString(localBytes, android.util.Base64.NO_WRAP)
        val media = UiMediaAttachment(kind = "image", url = localUrl, name = "preview-qa.png")
        val source = mutableStateOf(media)
        val signedImage = File.createTempFile("timeline-image-qa-", ".png", context.cacheDir)
        try {
            signedImage.outputStream().use { writeSolidPng(it, remoteColor) }
            composeRule.setContent {
                NanobotTheme {
                    MessageMediaBlock(
                        message = UiMessage("local:preview", "user", "", createdAt = 0, media = listOf(source.value)),
                        resolveUrl = { url ->
                            // 用同一进程的文件模拟签名地址的读取结果，避免网络波动影响像素断言。
                            when (url) {
                                "/api/media/missing/preview.png" -> "${signedImage.toURI()}.missing"
                                "/api/media/ready/preview.png" -> signedImage.toURI().toString()
                                else -> url
                            }
                        },
                        playbackCoordinator = remember { TimelinePlaybackCoordinator() },
                    )
                }
            }
            val preview = hasContentDescription("preview-qa.png")
            val thumbnail = composeRule.onNode(preview and !hasAnyAncestor(isDialog()))
            val fullscreen = composeRule.onNode(preview and hasAnyAncestor(isDialog()))
            fun assertCenterColor(node: androidx.compose.ui.test.SemanticsNodeInteraction, color: Int) {
                composeRule.waitUntil(5_000) {
                    val rendered = node.captureToImage().asAndroidBitmap()
                    rendered.getPixel(rendered.width / 2, rendered.height / 2) == color
                }
            }
            fun performImageAction(labelId: Int) {
                val label = context.getString(labelId)
                val actions = fullscreen.fetchSemanticsNode().config[SemanticsActions.CustomActions]
                composeRule.runOnIdle { assertTrue(actions.single { it.label == label }.action()) }
            }

            assertCenterColor(thumbnail, localColor)
            thumbnail.performClick()
            assertCenterColor(fullscreen, localColor)
            // 大图已经打开时更新同一附件。远端读取失败仍应保留本地画面，重新打开也能回退。
            composeRule.runOnIdle {
                source.value = media.copy(url = "/api/media/missing/preview.png", localPreviewUrl = localUrl)
            }
            assertCenterColor(fullscreen, localColor)
            pressBack()
            thumbnail.performClick()
            assertCenterColor(fullscreen, localColor)
            // 跟随图片节点提供读屏操作。签名图成功替换本地图时，打开的窗口应保留缩放状态。
            performImageAction(R.string.media_image_zoom_in)
            composeRule.runOnIdle { source.value = source.value.copy(url = "/api/media/ready/preview.png") }
            assertCenterColor(fullscreen, remoteColor)
            performImageAction(R.string.media_image_zoom_reset)
            pressBack()
            assertCenterColor(thumbnail, remoteColor)
        } finally {
            signedImage.delete()
        }
    }

    /** 单色图片让断言直接验证已绘制的像素，避免只凭一直存在的无障碍描述误判加载成功。 */
    private fun writeSolidPng(output: java.io.OutputStream, color: Int) {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun polishedTimelineComponentsRenderTogether() {
        val userPrompt =
            "请检查这个 Android 聊天页面的状态转换、错误边界和长文本排版，并给出可以直接验证的改进建议。"
        val headingOne = "聊天页面的第二轮精修"
        val headingTwo = "视觉层级与阅读节奏"
        val darkTheme = mutableStateOf(false)

        composeRule.setContent {
            NanobotTheme(darkTheme = darkTheme.value, dynamicColor = false) {
                val playbackCoordinator = remember { TimelinePlaybackCoordinator() }
                Column(
                    modifier =
                        Modifier.fillMaxSize()
                            .background(androidx.compose.material3.MaterialTheme.colorScheme.background)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 20.dp)
                            .testTag(TIMELINE_VISUAL_TEST_ROOT),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    UserTimelineMessage(
                        message =
                            UiMessage(
                                id = "visual-user",
                                role = "user",
                                content = userPrompt,
                                createdAt = 1L,
                            ),
                        deliveryState = UserMessageDeliveryState.SENT,
                        resolveUrl = { it },
                        playbackCoordinator = playbackCoordinator,
                        onQuote = {},
                        onFork = null,
                        onRetry = null,
                        highlighted = false,
                    )
                    MarkdownDocument(
                        markdown =
                            """
                            # $headingOne
                            Assistant 正文保持平面文档流，标题只负责组织内容，不应压过页面标题。

                            ## $headingTwo
                            长中文标题应减少突兀换行，同时保留 H1、H2 与正文之间的清晰层级。
                            """.trimIndent(),
                        resolveUrl = { it },
                    )
                    AgentActivityCluster(
                        item =
                            ChatTimelineItem.AgentActivity(
                                key = "activity:visual-completed",
                                messages =
                                    listOf(
                                        UiMessage(
                                            id = "visual-tool",
                                            role = "assistant",
                                            content = "",
                                            kind = "trace",
                                            createdAt = 2L,
                                            toolEvents =
                                                listOf(
                                                    ToolProgressEvent(
                                                        phase = "completed",
                                                        name = "inspect_ui",
                                                    )
                                                ),
                                        )
                                    ),
                                turnId = "visual-turn",
                                turnLatencyMs = 3_200L,
                                startedAtMs = null,
                                isStreaming = false,
                            ),
                        onOpenRecord = {},
                    )
                }
            }
        }

        composeRule.onNode(hasTestTag(TIMELINE_VISUAL_TEST_ROOT)).assertIsDisplayed()
        composeRule.onNodeWithText(userPrompt).assertIsDisplayed()
        composeRule.onNodeWithText(headingOne).assertIsDisplayed()
        composeRule.onNodeWithText(headingTwo).assertIsDisplayed()
        saveRootScreenshot(TIMELINE_VISUAL_LIGHT_SCREENSHOT)

        // 同一批生产组件直接切换暗色主题，确认透明完成态不会消失在背景中，用户 tonal 气泡也不会
        // 因固定浅色值失去对比度。测试仍不读取任何真实会话或外部状态。
        composeRule.runOnIdle { darkTheme.value = true }
        saveRootScreenshot(TIMELINE_VISUAL_DARK_SCREENSHOT)
    }

    @Test
    fun longCodePreviewExpandsAndKeepsCopyReachable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val code = (1..20).joinToString("\n") { line -> "value_$line = $line" }
        composeRule.setContent {
            NanobotTheme {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                    MarkdownDocument(markdown = "```python\n$code\n```", resolveUrl = { it })
                }
            }
        }

        // 折叠代码只占预览空间，复制仍可用；展开后可以滚到末行，收起可恢复阅读位置附近的布局。
        composeRule.onNodeWithContentDescription(context.getString(R.string.copy)).assertIsDisplayed()
        composeRule.onNodeWithText("value_20 = 20", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.expand)).performScrollTo().performClick()
        composeRule.onNodeWithText(context.getString(R.string.collapse)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("value_20 = 20", substring = true).assertExists()
    }

    @Test
    fun longPressShowsSelectionAndMessageActionsInTheSameMenu() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val clipboard = requireNotNull(context.getSystemService(ClipboardManager::class.java))
        val userText = (1..16).joinToString("\n") { "User sample line $it" }
        val assistantText = "## Sample reply\n\nCopy **this Markdown** exactly.\n\n```\nsnackbox\n```"
        val quoteClicked = mutableStateOf(false)
        val toolbar = RecordingSelectionToolbar()
        composeRule.setContent {
            NanobotTheme {
                val playback = remember { TimelinePlaybackCoordinator() }
                CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides toolbar) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        UserTimelineMessage(
                            message = UiMessage("copy-user", "user", userText, createdAt = 1L),
                            deliveryState = UserMessageDeliveryState.SENT,
                            resolveUrl = { it },
                            playbackCoordinator = playback,
                            onQuote = { quoteClicked.value = true },
                            onFork = null,
                            onRetry = null,
                            highlighted = false,
                        )
                        AssistantTimelineMessage(
                            message = UiMessage("copy-assistant", "assistant", assistantText, createdAt = 2L),
                            forkIndex = null,
                            resolveUrl = { it },
                            playbackCoordinator = playback,
                            onQuote = {},
                            onFork = {},
                        )
                    }
                }
            }
        }

        val previousClip = composeRule.runOnIdle { clipboard.primaryClip }
        try {
            val copyLabel = context.getString(R.string.copy_entire_message)
            val quoteLabel = context.getString(R.string.quote_action)
            val fullMessageLabel = context.getString(R.string.view_full_message)
            val selectionCopyLabel = context.getString(android.R.string.copy)
            val popups = composeRule.onAllNodes(isPopup())
            val userBody = composeRule.onNodeWithText("User sample line 1", substring = true)
            val assistantBody = composeRule.onNodeWithText("Copy this Markdown exactly.")
            composeRule.onNodeWithContentDescription(copyLabel).assertDoesNotExist()
            composeRule.onNodeWithContentDescription(context.getString(R.string.more_actions)).assertDoesNotExist()

            // 长按产生选区和同一份菜单数据。折叠气泡的整条复制必须包含预览之外的末行。
            composeRule.onNodeWithText(context.getString(R.string.expand)).performScrollTo().assertIsDisplayed()
            userBody.performTouchInput { longClick() }
            popups.assertCountEquals(2)
            composeRule.runOnIdle {
                assertTrue(toolbar.labels().containsAll(listOf(selectionCopyLabel, copyLabel, quoteLabel, fullMessageLabel)))
                toolbar.click(copyLabel)
                assertTrue(clipboard.primaryClip?.getItemAt(0)?.text == userText)
            }
            popups.assertCountEquals(0)

            assistantBody.performScrollTo().performTouchInput { longClick() }
            composeRule.runOnIdle {
                toolbar.click(copyLabel)
                assertTrue(clipboard.primaryClip?.getItemAt(0)?.text == assistantText)
            }
            popups.assertCountEquals(0)

            // 代码单独选字，但代码独有的全文操作与当前消息操作仍都在同一份菜单里。
            composeRule.onNodeWithText("snackbox").performScrollTo().performTouchInput { longClick() }
            popups.assertCountEquals(2)
            composeRule.runOnIdle {
                assertTrue(toolbar.labels().containsAll(listOf(copyLabel, fullMessageLabel, context.getString(R.string.view_full_code))))
            }
            // 系统返回优先释放当前选区，不触发承载聊天的 Activity 返回。
            pressBack()
            popups.assertCountEquals(0)
            userBody.performScrollTo().performTouchInput { longClick() }
            composeRule.runOnIdle {
                toolbar.click(quoteLabel)
                assertTrue(quoteClicked.value)
            }
            popups.assertCountEquals(0)
        } finally {
            // 剪贴板属于整台设备，回归用例只留下进入测试前的内容。
            composeRule.runOnIdle {
                if (previousClip != null) clipboard.setPrimaryClip(previousClip)
                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) clipboard.clearPrimaryClip()
            }
        }
    }

    /** 保留真实长按和选区，只记录传给 Android 浮动工具栏的数据，避免测试依赖厂商菜单布局。 */
    private class RecordingSelectionToolbar : TextContextMenuProvider {
        private var activeMenu: TextContextMenuDataProvider? = null
        private var closed: CompletableDeferred<Unit>? = null

        override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
            val dismissed = CompletableDeferred<Unit>()
            activeMenu = dataProvider
            closed = dismissed
            try {
                dismissed.await()
            } finally {
                activeMenu = null
                closed = null
            }
        }

        fun labels() = items().map(TextContextMenuItem::label)

        fun click(label: String) {
            val dismissed = checkNotNull(closed)
            items().single { it.label == label }.onClick(object : TextContextMenuSession {
                override fun close() {
                    dismissed.complete(Unit)
                }
            })
        }

        private fun items() = checkNotNull(activeMenu).data().components.filterIsInstance<TextContextMenuItem>()
    }

    /** 输出到测试应用私有目录，避免截图进入仓库或携带真实用户数据。 */
    private fun saveRootScreenshot(fileName: String) {
        composeRule.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val outputDir = requireNotNull(context.getExternalFilesDir(null))
        val outputFile = File(outputDir, fileName)
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        outputFile.outputStream().use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                "Failed to encode timeline visual screenshot"
            }
        }
    }

    private companion object {
        const val TIMELINE_VISUAL_TEST_ROOT = "timeline_visual_test_root"
        const val TIMELINE_VISUAL_LIGHT_SCREENSHOT = "timeline-visual-polish-light.png"
        const val TIMELINE_VISUAL_DARK_SCREENSHOT = "timeline-visual-polish-dark.png"
    }
}
