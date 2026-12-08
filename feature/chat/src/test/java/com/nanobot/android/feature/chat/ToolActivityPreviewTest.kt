package com.nanobot.android.feature.chat

import com.nanobot.android.core.model.ToolProgressEvent
import com.nanobot.android.feature.chat.ui.activityPreview
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ToolActivityPreviewTest {
    @Test
    fun shellPreviewRetainsCommandAndCountsScriptLinesAfterRedaction() {
        val tool = ToolProgressEvent(
            name = "exec",
            arguments = buildJsonObject {
                put("command", "TOKEN='fixture-secret' sh -c '\nprintf test\nprintf done\n'")
            },
        )
        val preview = tool.activityPreview("shell")
        // 只显示首行，启动参数可辨认，但不会透出测试凭据或后续脚本正文。
        assertEquals("TOKEN=•••• sh -c '", preview.target)
        assertEquals(4, preview.scriptLines)
        assertFalse(preview.target.orEmpty().contains("fixture-secret"))
    }

    @Test
    fun webPreviewKeepsHostAndPathAndDropsRequestCredentials() {
        val tool = ToolProgressEvent(
            name = "web_fetch",
            arguments = JsonPrimitive("""{"url":"https://qa:fixture@api.github.com/search/code?q=fixture#test"}"""),
        )
        val preview = tool.activityPreview("web")
        assertEquals("api.github.com/search/code", preview.target)
        assertEquals("api.github.com", preview.webHost)
    }

    @Test
    fun genericToolUsesStructuredTargetWithoutShowingRawArguments() {
        val tool = ToolProgressEvent(
            name = "search_files",
            arguments = buildJsonObject {
                put("glob", "src/*.kt")
                put("private_payload", "fixture")
            },
        )
        assertEquals("src/*.kt", tool.activityPreview("search").target)
    }
}
