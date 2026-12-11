package com.nanobot.android.feature.chat.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import com.nanobot.android.core.designsystem.NanobotContentColors

/**
 * 与 WebUI CodeBlock 的性能保护预算一致：超大文本或纯文本块直接跳过分词着色，
 * 避免长日志在流式刷新时阻塞主线程排版。
 */
internal const val MAX_SYNTAX_HIGHLIGHT_CHARS = 16_000

private val PLAIN_LANGUAGES = setOf("text", "plain", "plaintext", "txt", "raw")
private val HASH_COMMENT_LANGUAGES = setOf(
    "bash", "sh", "zsh", "shell", "console",
    "python", "py", "yaml", "yml", "toml",
    "ruby", "rb", "perl", "r", "dockerfile", "makefile", "ini", "conf", "env",
)
private val SHELL_LANGUAGES = setOf("bash", "sh", "zsh", "shell", "console")
private val SQL_LANGUAGES = setOf("sql", "sqlite", "postgres", "postgresql", "mysql")
private val YAML_LANGUAGES = setOf("yaml", "yml")
private val C_DIRECTIVE_WORDS = setOf("include", "define", "ifdef", "ifndef", "endif", "pragma", "if", "else", "elif")

private val CODE_KEYWORDS = setOf(
    // Kotlin / Java / Rust / Go / Swift 常见关键字
    "fun", "val", "var", "class", "interface", "object", "enum", "struct", "trait", "impl",
    "data", "sealed", "internal", "private", "public", "protected", "override", "open", "abstract",
    "suspend", "inline", "companion", "lateinit", "package", "import", "export", "from", "as",
    "is", "in", "by", "where", "type", "typealias", "fn", "let", "mut", "pub", "mod", "use",
    "func", "defer", "go", "chan", "select", "match",
    // 控制流与布尔/空值字面量
    "if", "else", "when", "switch", "case", "default", "for", "while", "do", "break", "continue",
    "return", "throw", "try", "catch", "finally", "async", "await", "yield",
    "true", "false", "null", "nil", "none", "None", "True", "False", "undefined",
    // TS / JS / Python / C / C++
    "const", "function", "new", "this", "super", "extends", "implements", "typeof", "instanceof",
    "def", "lambda", "with", "pass", "raise", "except", "elif", "global", "nonlocal", "assert",
    "void", "static", "final", "const_cast", "namespace", "template", "typename",
    // Shell & SQL 高频关键字
    "echo", "export", "local", "then", "fi", "esac", "done", "cd", "curl", "grep",
    "SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE",
    "JOIN", "LEFT", "RIGHT", "INNER", "ON", "GROUP", "ORDER", "BY", "LIMIT", "AS", "AND", "OR", "NOT",
    "select", "from", "where", "insert", "into", "values", "update", "delete", "join", "order", "group", "limit", "and", "or", "not",
)

/**
 * 零外部依赖的单趟线性语法高亮器（时间复杂度 O(N)，无回溯正则）。
 *
 * 使用 WebUI `tokens.css` 的五种语义色（注释、字符串、关键字、函数/类型、属性/数字）着色；
 * 流式阶段未闭合的字符串或块注释会安全延伸至当前文本末尾，不会抛出异常或闪跳。
 */
internal fun highlightCodeSyntax(
    code: String,
    language: String?,
    colors: NanobotContentColors,
): AnnotatedString {
    val lang = language?.trim()?.lowercase().orEmpty()
    if (code.isEmpty() || code.length > MAX_SYNTAX_HIGHLIGHT_CHARS || lang in PLAIN_LANGUAGES) {
        return AnnotatedString(code)
    }
    val preferHashComment = lang in HASH_COMMENT_LANGUAGES || lang.isEmpty()
    val isShell = lang in SHELL_LANGUAGES
    val isSql = lang in SQL_LANGUAGES
    val isYaml = lang in YAML_LANGUAGES

    return buildAnnotatedString {
        append(code)
        var i = 0
        val n = code.length
        while (i < n) {
            val ch = code[i]
            val lineStart = i == 0 || code[i - 1] == '\n'

            // 1. 块注释 /* ... */
            if (ch == '/' && i + 1 < n && code[i + 1] == '*') {
                val end = findBlockCommentEnd(code, i + 2)
                addStyle(SpanStyle(color = colors.codeComment), i, end)
                i = end
                continue
            }

            // 2. 单行注释：//、SQL --、脚本/YAML/常规行首 #（排除 C 预处理指令与颜色十六进制值）
            if ((ch == '/' && i + 1 < n && code[i + 1] == '/') ||
                (isSql && ch == '-' && i + 1 < n && code[i + 1] == '-') ||
                (preferHashComment && ch == '#' && isLikelyHashComment(code, i, lineStart))
            ) {
                val end = findLineEnd(code, i)
                addStyle(SpanStyle(color = colors.codeComment), i, end)
                i = end
                continue
            }

            // 3. 字符串字面量（含三引号多行串、反引号模板串及 JSON `"key":` 键名识别）
            if (ch == '"' || ch == '\'' || ch == '`') {
                val end = findStringEnd(code, i, ch)
                val spanColor = if (ch == '"' && isJsonPropertyKey(code, end)) {
                    colors.codeProperty
                } else {
                    colors.codeString
                }
                addStyle(SpanStyle(color = spanColor), i, end)
                i = end
                continue
            }

            // 4. 注解/装饰器 @Identifier
            if (ch == '@' && i + 1 < n && isIdentStart(code[i + 1])) {
                val end = scanIdentifierEnd(code, i + 1)
                addStyle(SpanStyle(color = colors.codeFunction), i, end)
                i = end
                continue
            }

            // 5. Shell 参数（如 --verbose、-n）
            if (isShell && ch == '-' && (i == 0 || code[i - 1].isWhitespace()) &&
                i + 1 < n && (code[i + 1] == '-' || code[i + 1].isLetter())
            ) {
                val end = scanShellFlagEnd(code, i + 1)
                addStyle(SpanStyle(color = colors.codeProperty), i, end)
                i = end
                continue
            }

            // 6. 数字字面量
            if (ch.isDigit() && (i == 0 || !isIdentPart(code[i - 1]))) {
                val end = scanNumberEnd(code, i)
                addStyle(SpanStyle(color = colors.codeProperty), i, end)
                i = end
                continue
            }

            // 7. 标识符：区分 YAML 键名、关键字、函数调用、类型名
            if (isIdentStart(ch)) {
                val end = scanIdentifierEnd(code, i)
                val word = code.substring(i, end)
                val spanColor = when {
                    isYaml && isYamlKey(code, i, end) -> colors.codeProperty
                    word in CODE_KEYWORDS -> colors.codeKeyword
                    isCallSite(code, end) -> colors.codeFunction
                    isPascalCaseType(word) -> colors.codeFunction
                    else -> null
                }
                if (spanColor != null) {
                    addStyle(SpanStyle(color = spanColor), i, end)
                }
                i = end
                continue
            }

            i++
        }
    }
}

private fun findLineEnd(text: String, start: Int): Int {
    var cursor = start
    while (cursor < text.length && text[cursor] != '\n') cursor++
    return cursor
}

private fun findBlockCommentEnd(text: String, start: Int): Int {
    var cursor = start
    while (cursor + 1 < text.length) {
        if (text[cursor] == '*' && text[cursor + 1] == '/') return cursor + 2
        cursor++
    }
    return text.length
}

private fun isLikelyHashComment(text: String, index: Int, lineStart: Boolean): Boolean {
    if (!lineStart && !text[index - 1].isWhitespace()) return false
    if (index + 1 < text.length && isIdentStart(text[index + 1])) {
        val wordEnd = scanIdentifierEnd(text, index + 1)
        if (text.substring(index + 1, wordEnd) in C_DIRECTIVE_WORDS) return false
    }
    return true
}

private fun findStringEnd(text: String, start: Int, quote: Char): Int {
    val n = text.length
    // 支持 Kotlin / Python 三引号多行字符串 """...""" 或 '''...'''。
    val triple = quote != '`' && start + 2 < n && text[start + 1] == quote && text[start + 2] == quote
    var cursor = if (triple) start + 3 else start + 1
    while (cursor < n) {
        val current = text[cursor]
        if (current == '\\') {
            cursor = (cursor + 2).coerceAtMost(n)
            continue
        }
        if (triple) {
            if (current == quote && cursor + 2 < n && text[cursor + 1] == quote && text[cursor + 2] == quote) {
                return cursor + 3
            }
        } else {
            if (current == quote) return cursor + 1
            if (current == '\n' && quote != '`') return cursor
        }
        cursor++
    }
    return n
}

private fun isJsonPropertyKey(text: String, afterQuoteIndex: Int): Boolean {
    var cursor = afterQuoteIndex
    while (cursor < text.length && (text[cursor] == ' ' || text[cursor] == '\t')) cursor++
    return cursor < text.length && text[cursor] == ':'
}

private fun isYamlKey(text: String, identStart: Int, identEnd: Int): Boolean {
    var lineCursor = identStart
    while (lineCursor > 0 && text[lineCursor - 1] != '\n') {
        if (!text[lineCursor - 1].isWhitespace() && text[lineCursor - 1] != '-') return false
        lineCursor--
    }
    var cursor = identEnd
    while (cursor < text.length && (text[cursor] == ' ' || text[cursor] == '\t')) cursor++
    return cursor < text.length && text[cursor] == ':'
}

private fun isCallSite(text: String, identEnd: Int): Boolean {
    var cursor = identEnd
    while (cursor < text.length && (text[cursor] == ' ' || text[cursor] == '\t')) cursor++
    return cursor < text.length && text[cursor] == '('
}

private fun isPascalCaseType(word: String): Boolean {
    if (word.length < 2 || !word[0].isUpperCase()) return false
    return word.any { it.isLowerCase() }
}

private fun scanNumberEnd(text: String, start: Int): Int {
    var cursor = start
    while (cursor < text.length) {
        val c = text[cursor]
        if (c.isLetterOrDigit() || c == '.' || c == '_') cursor++ else break
    }
    return cursor
}

private fun scanShellFlagEnd(text: String, start: Int): Int {
    var cursor = start
    while (cursor < text.length) {
        val c = text[cursor]
        if (c.isLetterOrDigit() || c == '-' || c == '_') cursor++ else break
    }
    return cursor
}

private fun scanIdentifierEnd(text: String, start: Int): Int {
    var cursor = start
    while (cursor < text.length && isIdentPart(text[cursor])) cursor++
    return cursor
}

private fun isIdentStart(c: Char): Boolean = c.isLetter() || c == '_' || c == '$'

private fun isIdentPart(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '$'
