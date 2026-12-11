package com.nanobot.android.feature.chat.ui

import com.nanobot.android.core.model.ToolProgressEvent
import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal data class ToolActivityPreview(
    val callKey: String,
    val name: String?,
    val target: String? = null,
    val scriptLines: Int = 0,
    val webHost: String? = null,
)

internal fun ToolProgressEvent.activityName(): String? =
    ((function as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
        ?: name?.takeIf(String::isNotBlank)

internal fun ToolProgressEvent.activityPreview(key: String): ToolActivityPreview {
    val name = activityName()
    val payload = (function as? JsonObject)?.get("arguments") ?: arguments
    val args = when (payload) {
        is JsonObject -> payload
        is JsonPrimitive -> if (payload.isString) {
            runCatching { Json.parseToJsonElement(payload.content) as? JsonObject }.getOrNull()
        } else null
        else -> null
    }
    fun argument(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
        (args?.get(key) as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)
            ?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
    }

    val url = argument("url", "uri")?.let(::publicActivityUrl)
    val command = argument("command", "cmd").takeIf { name.isCommandTool() }
    val lines = command?.lineSequence()?.map(String::trim)?.filter(String::isNotBlank)?.toList().orEmpty()
    val target = when {
        command != null -> redactActivityDetail(command).lineSequence().firstOrNull()?.trim()
        url != null -> url.first + url.second.trimEnd('/')
        else -> argument("ui_summary", "path", "file_path", "pattern", "glob", "query", "q", "action", "session_id")
            ?.let(::redactActivityDetail)?.lineSequence()?.firstOrNull()
    }
    return ToolActivityPreview(key, name, target?.takeIf(String::isNotBlank)?.let(::compactHeading), lines.size, url?.first)
}

private val CommandTools = setOf("exec", "exec_command", "execute_command", "run_command", "run_shell", "shell", "terminal")
internal fun String?.isCommandTool(): Boolean = this?.lowercase() in CommandTools

private fun publicActivityUrl(value: String): Pair<String, String>? {
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", true) && !uri.scheme.equals("http", true)) return null
    val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
    // 预览从不请求网页，只显示公网域名与路径；查询、认证及 fragment 可能携带凭据，直接丢弃。
    if (!host.matches(Regex("[a-z0-9.-]+\\.[a-z][a-z0-9-]*")) ||
        host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".lan") ||
        host.endsWith(".localhost") || host.endsWith(".home")
    ) return null
    return host to redactActivityDetail(uri.rawPath.orEmpty())
}

private val SecretAssignment = Regex(
    """(?i)\b([\w.-]*(?:token|secret|password|passwd|api[_-]?key|authorization|credential|auth)[\w.-]*)(\s*[:=]\s*)("(?:\\.|[^"\\])*"|'[^']*'|[^\s;&,}]+)""",
)
private val SecretOption = Regex(
    """(?i)(--(?:[\w-]*token|[\w-]*password|api-?key|secret|(?:proxy-)?user)|(?<!\S)-u)(\s+|=)("(?:\\.|[^"\\])*"|'[^']*'|[^\s;]+)""",
)
private val AuthorizationValue = Regex("""(?i)\b(Bearer|Basic)\s+[a-z0-9._~+/=-]+""")
private val KnownCredential = Regex("""(?i)\b(?:gh[pousr]_[a-z0-9_]{8,}|github_pat_[a-z0-9_]{8,}|sk-[a-z0-9_-]{8,}|xox[baprs]-[a-z0-9-]{8,}|AKIA[A-Z0-9]{16})\b""")
private val UrlAuth = Regex("""(?i)(https?://)[^/@\s]+@""")
private val UrlQuery = Regex("""(?i)(https?://[^\s'"?#]+)[?#][^\s'"]*""")
private val HomePath = Regex("""/(?:Users|home)/[^/\s"']+""")
private val Whitespace = Regex("""\s+""")

internal fun redactActivityDetail(text: String): String {
    // 先在完整原文上掩码，再分行和裁剪，防止先截断带引号的密钥而让后半段漏到摘要里。
    var value = UrlAuth.replace(text) { it.groupValues[1] }
    value = UrlQuery.replace(value) { it.groupValues[1] }
    value = AuthorizationValue.replace(value) { "${it.groupValues[1]} ••••" }
    value = SecretOption.replace(value) { "${it.groupValues[1]}${it.groupValues[2]}••••" }
    value = SecretAssignment.replace(value) { "${it.groupValues[1]}${it.groupValues[2]}••••" }
    value = KnownCredential.replace(value, "••••")
    return HomePath.replace(value, "~")
}

private fun compactHeading(value: String): String {
    val compact = value.trim().replace(Whitespace, " ")
    return if (compact.length <= 92) compact else compact.take(56) + "…" + compact.takeLast(35)
}


internal data class ActivitySearchSource(val title: String, val host: String)

private val SearchTitle = Regex("""^\s*\d+[.)]\s+(.+)$""")
private val SearchMarkdownLink = Regex("""^\s*(?:\d+[.)]\s*)?\[([^]]+)]\((https?://[^)]+)\)\s*$""")
private val SearchUrl = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

/** 搜索回执支持 Gateway 的结构化结果与编号文本；只显示可读标题与经过清理的来源域名。 */
internal fun ToolProgressEvent.searchSources(): List<ActivitySearchSource> {
    if (activityName() !in setOf("web_search", "x_search")) return emptyList()
    val structured = when (val payload = result) {
        is JsonArray -> payload
        is JsonObject -> listOf("results", "items", "sources", "data").firstNotNullOfOrNull { payload[it] as? JsonArray }
        else -> null
    }
    val candidates = mutableListOf<Pair<String, String>>()
    structured.orEmpty().forEach { raw ->
        val item = raw as? JsonObject ?: return@forEach
        fun field(keys: List<String>) = keys.firstNotNullOfOrNull { (item[it] as? JsonPrimitive)?.contentOrNull }
        val url = field(listOf("url", "href", "link", "uri")) ?: return@forEach
        candidates += field(listOf("title", "name", "label")).orEmpty() to url
    }
    val text = when (val payload = result) {
        is JsonPrimitive -> payload.contentOrNull
        is JsonObject -> listOf("content", "text", "result").firstNotNullOfOrNull {
            (payload[it] as? JsonPrimitive)?.contentOrNull
        }
        else -> null
    }
    var title: String? = null
    text?.lineSequence()?.forEach { line ->
        val link = SearchMarkdownLink.matchEntire(line)
        val numbered = SearchTitle.matchEntire(line)
        when {
            link != null -> {
                candidates += link.groupValues[1] to link.groupValues[2]
                title = null
            }
            numbered != null -> {
                val candidate = numbered.groupValues[1]
                val url = SearchUrl.find(candidate)
                if (url == null) title = candidate else {
                    candidates += candidate.substringBefore(url.value).trimEnd(' ', ':', '|', '-') to url.value
                    title = null
                }
            }
            title != null -> SearchUrl.find(line)?.let {
                candidates += title.orEmpty() to it.value.trimEnd(')', ',', '.', ';')
                title = null
            }
        }
    }
    val seen = mutableSetOf<Pair<String, String>>()
    return candidates.mapNotNull { (heading, url) ->
        val address = publicActivityUrl(url) ?: return@mapNotNull null
        if (!seen.add(address)) return@mapNotNull null
        val display = redactActivityDetail(heading).trim().removeSurrounding("**").ifBlank { address.first }
        ActivitySearchSource(display, address.first)
    }.take(8)
}
