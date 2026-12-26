package com.nanobot.android.feature.chat

import com.nanobot.android.core.designsystem.NanobotContentColors
import com.nanobot.android.feature.chat.ui.MAX_SYNTAX_HIGHLIGHT_CHARS
import com.nanobot.android.feature.chat.ui.MarkdownBlock
import com.nanobot.android.feature.chat.ui.highlightCodeSyntax
import com.nanobot.android.feature.chat.ui.parseMarkdownBlocks
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownDocumentTest {
    @Test
    fun `parses document blocks without executing unsupported html`() {
        val blocks =
            parseMarkdownBlocks(
                """
                # Title

                - [x] Done
                - Todo

                | Name | Value |
                | --- | ---: |
                | A | 1 |

                > quote

                <script>alert(1)</script>
                """.trimIndent()
            )

        assertTrue(blocks.first() is MarkdownBlock.Heading)
        assertTrue(blocks.any { it is MarkdownBlock.Table })
        assertTrue(blocks.any { it is MarkdownBlock.Quote })
        assertTrue(blocks.any { it is MarkdownBlock.Paragraph && it.text.contains("<script>") })
    }

    @Test
    fun `unfinished streaming code fence remains visible and marked open`() {
        val block = parseMarkdownBlocks("```kotlin\nval answer = 42").single() as MarkdownBlock.Code

        assertEquals("kotlin", block.language)
        assertEquals("val answer = 42", block.content)
        assertFalse(block.closed)
    }

    @Test
    fun `standalone markdown image becomes image block`() {
        assertEquals(
            MarkdownBlock.Image("preview", "/media/a.png"),
            parseMarkdownBlocks("![preview](/media/a.png)").single(),
        )
    }

    @Test
    fun `webui angle bracket image destination is normalized`() {
        assertEquals(
            MarkdownBlock.Image("preview", "/Users/test/photo 100300.jpg"),
            parseMarkdownBlocks("![preview](</Users/test/photo 100300.jpg>)").single(),
        )
    }

    @Test
    fun `inline markdown image becomes a separate image block`() {
        assertEquals(
            listOf(
                MarkdownBlock.Paragraph("Generated image"),
                MarkdownBlock.Image("preview", "/api/media/signature/payload.jpg"),
            ),
            parseMarkdownBlocks("Generated image ![preview](/api/media/signature/payload.jpg)"),
        )
    }

    @Test
    fun `kotlin 与 json 代码块按 WebUI 五色语义着色`() {
        val colors = NanobotContentColors(
            link = Color(0xFF207781),
            inlineHighlight = Color(0xFFAD450B),
            diffAdded = Color.Transparent,
            diffAddedForeground = Color(0xFF047857),
            diffDeleted = Color.Transparent,
            diffDeletedForeground = Color(0xFFBE123C),
            codeComment = Color(0xFF62626B),
            codeString = Color(0xFF207781),
            codeKeyword = Color(0xFFAD450B),
            codeFunction = Color(0xFF50598E),
            codeProperty = Color(0xFF69513E),
        )

        val kotlinCode = """
            // greet user
            fun greet(name: String) = println("hi")
        """.trimIndent()
        val kotlinStyled = highlightCodeSyntax(kotlinCode, "kotlin", colors)
        fun colorAt(sample: String, styled: androidx.compose.ui.text.AnnotatedString, text: String): Color? {
            val start = text.indexOf(sample)
            return styled.spanStyles.firstOrNull { it.start <= start && it.end > start }?.item?.color
        }

        // 注释内的 fun 关键字应整体归类为注释色，而不是拆成关键字色。
        assertEquals(colors.codeComment, colorAt("greet user", kotlinStyled, kotlinCode))
        assertEquals(colors.codeKeyword, colorAt("fun", kotlinStyled, kotlinCode))
        assertEquals(colors.codeFunction, colorAt("greet(", kotlinStyled, kotlinCode))
        assertEquals(colors.codeFunction, colorAt("String", kotlinStyled, kotlinCode))
        assertEquals(colors.codeString, colorAt("\"hi\"", kotlinStyled, kotlinCode))

        val jsonCode = """{"status": "ok", "count": 42, "active": true}"""
        val jsonStyled = highlightCodeSyntax(jsonCode, "json", colors)
        // JSON 键名标属性色，字符串值标青绿字符串色，数字与布尔各司其职。
        assertEquals(colors.codeProperty, colorAt("\"status\"", jsonStyled, jsonCode))
        assertEquals(colors.codeString, colorAt("\"ok\"", jsonStyled, jsonCode))
        assertEquals(colors.codeProperty, colorAt("42", jsonStyled, jsonCode))
        assertEquals(colors.codeKeyword, colorAt("true", jsonStyled, jsonCode))
    }

    @Test
    fun `超大代码块与纯文本块直接回退纯文本以保障流式性能`() {
        val colors = NanobotContentColors(
            link = Color.Black,
            inlineHighlight = Color.Black,
            diffAdded = Color.Transparent,
            diffAddedForeground = Color.Black,
            diffDeleted = Color.Transparent,
            diffDeletedForeground = Color.Black,
            codeComment = Color.Gray,
            codeString = Color.Cyan,
            codeKeyword = Color.Red,
            codeFunction = Color.Blue,
            codeProperty = Color.Magenta,
        )
        val oversized = "val x = 1\n".repeat((MAX_SYNTAX_HIGHLIGHT_CHARS / 10) + 5)
        assertTrue(highlightCodeSyntax(oversized, "kotlin", colors).spanStyles.isEmpty())
        assertTrue(highlightCodeSyntax("fun test() = true", "plain", colors).spanStyles.isEmpty())
    }
}
