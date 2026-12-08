package com.nanobot.android.feature.chat.ui

import com.nanobot.android.core.model.ToolProgressEvent
import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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

private fun redactActivityDetail(text: String): String {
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
