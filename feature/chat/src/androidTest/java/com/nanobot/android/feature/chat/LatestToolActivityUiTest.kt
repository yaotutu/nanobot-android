package com.nanobot.android.feature.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.model.ToolProgressEvent
import com.nanobot.android.core.model.UiMessage
import com.nanobot.android.feature.chat.timeline.ChatTimelineItem
import com.nanobot.android.feature.chat.ui.AgentActivityCluster
import com.nanobot.android.feature.chat.ui.AgentActivityRecordDialog
import com.nanobot.android.feature.chat.ui.LatestToolActivity
import kotlinx.serialization.json.JsonPrimitive
import com.nanobot.android.feature.chat.ui.ToolActivityPreview
import com.nanobot.android.feature.chat.ui.activityPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LatestToolActivityUiTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun nextCallEntersFromBelowAtConstantHeight() {
        val active = mutableStateOf(ToolActivityPreview("first", "example read"))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            NanobotTheme(dynamicColor = false) {
                LatestToolActivity(active.value, Modifier.testTag("tool-activity-viewport"))
            }
        }
        val viewport = rule.onNodeWithTag("tool-activity-viewport")
        val initial = viewport.fetchSemanticsNode().boundsInRoot
        rule.onNodeWithText("example read").assertIsDisplayed()

        // 相同调用的名称更新不启动位移。新调用只在固定视口内部滑动。
        rule.runOnIdle { active.value = ToolActivityPreview("first", "example list") }
        rule.mainClock.advanceTimeByFrame()
        val steadyTop = rule.onNodeWithText("example list").fetchSemanticsNode().boundsInRoot.top
        rule.runOnIdle { active.value = ToolActivityPreview("second", "example exec") }
        rule.mainClock.advanceTimeBy(96)
        val entering = rule.onNodeWithText("example exec").fetchSemanticsNode().boundsInRoot
        assertTrue(entering.top > steadyTop)
        assertEquals(initial.height, viewport.fetchSemanticsNode().boundsInRoot.height, 0.5f)
        rule.mainClock.advanceTimeBy(250)
        rule.onNodeWithText("example exec").assertIsDisplayed()
        assertEquals(steadyTop, rule.onNodeWithText("example exec").fetchSemanticsNode().boundsInRoot.top, 0.5f)
    }

    @Test
    fun activityRowOpensRecordDialogAndClosesWithoutExpandingTimeline() {
        val activity = ChatTimelineItem.AgentActivity(
            key = "dialog-tool-turn",
            messages = listOf(
                UiMessage(
                    id = "dialog-tool",
                    role = "assistant",
                    content = "",
                    createdAt = 1L,
                    kind = "trace",
                    toolEvents = listOf(ToolProgressEvent(name = "exec", phase = "end", result = JsonPrimitive("sample-output"))),
                ),
            ),
            turnId = "dialog-turn",
            turnLatencyMs = null,
            startedAtMs = null,
            isStreaming = false,
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        rule.setContent {
            NanobotTheme(dynamicColor = false) {
                var open by remember { mutableStateOf(false) }
                AgentActivityCluster(item = activity, onOpenRecord = { open = true })
                if (open) AgentActivityRecordDialog(activity, onDismiss = { open = false }, onPreview = {})
            }
        }
        rule.onNodeWithText("sample-output").assertDoesNotExist()
        rule.onNode(hasClickAction()).performClick()
        rule.onNodeWithText(context.getString(R.string.activity_record_title)).assertIsDisplayed()
        rule.onNodeWithText("sample-output", substring = true).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.close)).performClick()
        rule.onNodeWithText("sample-output", substring = true).assertDoesNotExist()
        rule.onNode(hasClickAction()).assertIsDisplayed()
    }

    @Test
    fun webToolShowsActionAlongsideCredentialFreeTarget() {
        val reading = ToolProgressEvent(
            name = "web_fetch",
            phase = "start",
            arguments = JsonPrimitive("""{"url":"https://api.github.com/search/code?q=fixture-only"}"""),
        ).activityPreview("web")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        rule.setContent {
            NanobotTheme(dynamicColor = false) { LatestToolActivity(reading) }
        }

        // 网址是独立文本标签，查询参数从预览中移除，也不会因渲染图标发起网络请求。
        rule.onNodeWithText(context.getString(R.string.activity_preview_web_read)).assertIsDisplayed()
        rule.onNodeWithText("api.github.com/search/code").assertIsDisplayed()
        rule.onNodeWithText("fixture-only", substring = true).assertDoesNotExist()
    }

}
