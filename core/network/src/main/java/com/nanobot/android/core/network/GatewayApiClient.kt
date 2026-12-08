package com.nanobot.android.core.network

import com.nanobot.android.core.model.SessionDeleteResult
import com.nanobot.android.core.model.SidebarStatePayload
import com.nanobot.android.core.model.SettingsPayload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.io.IOException
import java.io.InterruptedIOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GatewayApiClient @Inject constructor(
    @param:RestClient client: OkHttpClient,
    private val json: Json,
    private val endpointProvider: GatewayEndpointProvider,
    private val credentialProvider: ApiCredentialProvider,
    private val mutationTransport: GatewayMutationTransport = GatewayMutationTransport { _, _, _, _ ->
        throw GatewayException.AuthenticationRequired("gateway_socket_unavailable")
    },
) {
    // 业务 REST 与 Gateway 地址绑定，不得跟随跨地址或同地址的隐式跳转。
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /** 所有 WebUI 写入统一编码为原生 JSON 并经已认证 Socket 发送，断线时由传输层报告结果。 */
    suspend fun <T> mutate(
        operation: GatewayMutation,
        deserializer: DeserializationStrategy<T>,
        values: Map<String, Any?> = emptyMap(),
    ): T = mutateAt(captureEndpoint(), operation, deserializer, values)

    private suspend fun <T> mutateAt(
        endpoint: Endpoint,
        operation: GatewayMutation,
        deserializer: DeserializationStrategy<T>,
        values: Map<String, Any?>,
        stillCurrent: () -> Boolean = { true },
    ): T {
        val request = JsonObject(values.filterValues { it != null }.mapValues { (_, value) -> value.toGatewayJson() })
        val result = mutationTransport.send(operation.action, request, operation.timeoutMs) { isCurrent(endpoint) && stillCurrent() }
        requireCurrent(endpoint)
        check(stillCurrent()) { "session_changed" }
        return try {
            json.decodeFromJsonElement(deserializer, result)
        } catch (error: kotlinx.serialization.SerializationException) {
            throw GatewayException.InvalidPayload(error)
        }
    }

    suspend inline fun <reified T> mutate(operation: GatewayMutation, values: Map<String, Any?> = emptyMap()): T =
        mutate(operation, serializer(), values)

    suspend inline fun <reified T> read(operation: GatewayRead, values: Map<String, Any?> = emptyMap()): T =
        read(operation, serializer(), values)

    suspend fun <T> read(
        operation: GatewayRead, deserializer: DeserializationStrategy<T>, values: Map<String, Any?>,
    ): T = request(operation.path, deserializer, query = values)

    /** 设置页与工作区共用同一写入契约；工作区只修改默认模式，省略局域网访问字段。 */
    suspend fun updateNetworkSafety(mode: String, allowLocalServices: Boolean? = null): SettingsPayload =
        mutate(
            GatewayMutation.SETTINGS_NETWORK_SAFETY_UPDATE,
            mapOf(
                "webui_default_access_mode" to mode,
                "webui_allow_local_service_access" to allowLocalServices,
            ),
        )

    /** 会话键是原始业务标识，删除选项仅在调用方主动勾选时发送。 */
    suspend fun deleteSession(key: String, deleteAutomations: Boolean): SessionDeleteResult =
        mutate(GatewayMutation.SESSION_DELETE, mapOf(
            "key" to key,
            "delete_automations" to true.takeIf { deleteAutomations },
        ))

    /** 归档由会话目录维护，收到回执后调用方才能更新当前可见会话。 */
    suspend fun setSessionArchived(key: String, archived: Boolean) {
        mutate<JsonElement>(GatewayMutation.SESSIONS_ARCHIVE, mapOf("keys" to listOf(key), "archived" to archived))
    }

    /** Sidebar 的读快照仍走 HTTP，所有写入共用 Gateway 定义的对象载荷。 */
    suspend fun updateSidebarPreferences(
        previous: SidebarStatePayload,
        proposed: SidebarStatePayload,
        stillCurrent: () -> Boolean,
        removeSessionKey: String? = null,
    ): SidebarStatePayload {
        // Gateway 覆盖整个偏好对象。读取原始对象后仅应用本次差异，保留 WebUI 布局、
        // 自定义顺序，以及 Android 不使用的其他字段。
        check(stillCurrent()) { "session_changed" }
        val endpoint = captureEndpoint()
        val latest = read<JsonObject>(GatewayRead.SIDEBAR_STATE)
        requireCurrent(endpoint)
        val serializer = SidebarStatePayload.serializer()
        val fullJson = Json(json) { encodeDefaults = true }
        val before = fullJson.encodeToJsonElement(serializer, previous).jsonObject - "archived_keys" - "updated_at"
        val after = fullJson.encodeToJsonElement(serializer, proposed).jsonObject - "archived_keys" - "updated_at"
        val updated = latest.toMutableMap()
        after.forEach { (field, value) ->
            val old = before[field]
            if (old == value) return@forEach
            if (old is JsonObject && value is JsonObject) {
                val remote = (updated[field] as? JsonObject).orEmpty().toMutableMap()
                (old.keys + value.keys).forEach { key ->
                    if (old[key] != value[key]) value[key]?.let { remote[key] = it } ?: remote.remove(key)
                }
                updated[field] = JsonObject(remote)
            } else if (field == "pinned_keys" && old is JsonArray && value is JsonArray) {
                // 只应用当前设备增删的置顶项，保留其他设备刚写入的会话。
                val remote = (updated[field] as? JsonArray).orEmpty()
                updated[field] = JsonArray(((remote - (old - value).toSet()) + (value - old.toSet())).distinct())
            } else {
                updated[field] = value
            }
        }
        if (removeSessionKey != null) {
            (updated["pinned_keys"] as? JsonArray)?.let { pins ->
                updated["pinned_keys"] = JsonArray(pins.filterNot { it == JsonPrimitive(removeSessionKey) })
            }
            listOf("title_overrides", "tags_by_key").forEach { field ->
                (updated[field] as? JsonObject)?.let { entries -> updated[field] = JsonObject(entries - removeSessionKey) }
            }
        }
        // HTTP 读取和 Socket 写入之间可能退出登录，旧会话的写入必须在此终止。
        check(stillCurrent()) { "session_changed" }
        requireCurrent(endpoint)
        return mutateAt(
            endpoint,
            GatewayMutation.SIDEBAR_UPDATE,
            serializer,
            mapOf("state" to JsonObject(updated - "archived_keys")),
            stillCurrent,
        )
    }

    /** 会话标识和技能名必须作为单一路由段编码，业务调用方传原始值。 */
    suspend fun readThread(
        sessionKey: String,
        query: Map<String, Any?>,
        previous: ConditionalGatewayResponse<com.nanobot.android.core.model.WebUiThreadPayload>? = null,
    ): ConditionalGatewayResponse<com.nanobot.android.core.model.WebUiThreadPayload> =
        getConditional(sessionPath(sessionKey, "webui-thread"), com.nanobot.android.core.model.WebUiThreadPayload.serializer(), query, previous)

    suspend fun readSessionAutomations(sessionKey: String): com.nanobot.android.core.model.AutomationsPayload =
        get(sessionPath(sessionKey, "automations"))

    suspend fun readFilePreview(sessionKey: String, filePath: String): com.nanobot.android.core.model.FilePreviewPayload =
        get(sessionPath(sessionKey, "file-preview"), mapOf("path" to filePath))

    suspend fun readSkill(name: String): com.nanobot.android.core.model.SkillDetail =
        get("/api/webui/skills/${name.gatewayPathSegment()}")

    private fun sessionPath(key: String, resource: String): String = "/api/sessions/${key.gatewayPathSegment()}/$resource"

    private fun String.gatewayPathSegment(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")

    private fun Any?.toGatewayJson(): JsonElement = when (this) {
        null -> JsonNull
        is JsonElement -> this
        is String -> JsonPrimitive(this)
        is Number -> JsonPrimitive(this)
        is Boolean -> JsonPrimitive(this)
        is List<*> -> JsonArray(map { it.toGatewayJson() })
        is Map<*, *> -> JsonObject(entries.associate { (key, value) -> (key as String) to value.toGatewayJson() })
        else -> error("unsupported_gateway_value")
    }

    private data class Endpoint(val baseUrl: String, val generation: Long)

    private fun captureEndpoint(): Endpoint {
        val generation = endpointProvider.requestGeneration
        val endpoint = Endpoint(endpointProvider.baseUrl.trimEnd('/'), generation)
        requireCurrent(endpoint)
        return endpoint
    }

    private fun isCurrent(endpoint: Endpoint): Boolean =
        endpointProvider.requestGeneration == endpoint.generation && endpointProvider.baseUrl.trimEnd('/') == endpoint.baseUrl

    private fun requireCurrent(endpoint: Endpoint) {
        if (!isCurrent(endpoint)) throw GatewayException.AuthenticationRequired("gateway_session_changed")
    }

    internal suspend fun <T> request(
        path: String,
        deserializer: DeserializationStrategy<T>,
        method: String = "GET",
        query: Map<String, Any?> = emptyMap(),
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): T = requestResponse(path, method, query, body, headers) { decodeResponse(it, deserializer) }

    /**
     * 条件读取只接受本查询对应的上次有效正文。304 复用原值，保留运行状态、分页和投影元数据。
     */
    internal suspend fun <T> getConditional(
        path: String,
        deserializer: DeserializationStrategy<T>,
        query: Map<String, Any?>,
        previous: ConditionalGatewayResponse<T>?,
    ): ConditionalGatewayResponse<T> {
        val headers = previous?.etag?.let { mapOf("If-None-Match" to it) }.orEmpty()
        return requestResponse(path, "GET", query, null, headers) { response ->
            if (response.code == 304 && previous?.etag != null) previous
            else ConditionalGatewayResponse(decodeResponse(response, deserializer), response.etag)
        }
    }

    /** 普通请求和条件读取共用同一次凭据刷新及错误映射。 */
    private suspend fun <T> requestResponse(
        path: String,
        method: String,
        query: Map<String, Any?>,
        body: String?,
        headers: Map<String, String>,
        decode: (RawResponse) -> T,
    ): T = withContext(Dispatchers.IO) {
        try {
            val endpoint = captureEndpoint()
            val initialToken = credentialProvider.tokenForRequest().requireUsableToken()
            requireCurrent(endpoint)
            val firstAttempt = execute(
                endpoint = endpoint,
                path = path,
                method = method,
                query = query,
                body = body,
                headers = headers,
                apiToken = initialToken,
            )

            requireCurrent(endpoint)
            if (firstAttempt.code == 401 && isGatewayUnauthorized(firstAttempt.body)) {
                // 服务端重启会清空纯内存 Token Store，即使客户端本地 TTL 尚未到期，也会收到
                // Gateway 自身的 Unauthorized。这里只对这一种明确语义刷新，避免把 Provider OAuth
                // 等业务接口返回的 401 错误地当作登录会话失效。
                val refreshedToken = credentialProvider
                    .tokenAfterUnauthorized(initialToken)
                    .requireUsableToken()
                requireCurrent(endpoint)
                val secondAttempt = execute(
                    endpoint = endpoint,
                    path = path,
                    method = method,
                    query = query,
                    body = body,
                    headers = headers,
                    apiToken = refreshedToken,
                )
                requireCurrent(endpoint)
                if (secondAttempt.code == 401 && isGatewayUnauthorized(secondAttempt.body)) {
                    // 自动恢复严格限制为一次。第二次仍被 Gateway 拒绝时终止重试，防止服务端异常
                    // 或错误 Secret 形成无限 Bootstrap/REST 循环。
                    throw GatewayException.AuthenticationRequired("gateway token rejected after refresh")
                }
                return@withContext decode(secondAttempt)
            }

            return@withContext decode(firstAttempt)
        } catch (error: CancellationException) {
            throw error
        } catch (error: GatewayException) {
            throw error
        } catch (error: InterruptedIOException) {
            currentCoroutineContext().ensureActive()
            throw GatewayException.Timeout(error)
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            throw GatewayException.Network(error)
        }
    }

    private suspend fun execute(
        endpoint: Endpoint,
        path: String,
        method: String,
        query: Map<String, Any?>,
        body: String?,
        headers: Map<String, String>,
        apiToken: String,
    ): RawResponse {
        val urlBuilder = (endpoint.baseUrl + path).toHttpUrl().newBuilder()
        query.forEach { (key, value) ->
            // null 表示调用方没有提供该字段；空字符串则是有意清空服务端值，必须保留为
            // `key=`，否则逐字段 patch 无法清除已有配置。
            if (value != null) urlBuilder.addQueryParameter(key, value.toString())
        }

        val requestBuilder = Request.Builder()
            .url(urlBuilder.build())
            .header("Accept", "application/json")
        headers.forEach(requestBuilder::header)
        // Authorization 必须最后写入。业务调用方可以附加协议头，但不能覆盖凭据系统为本次
        // 请求选出的 Token，否则会绕过 TTL/401 恢复边界并重新制造陈旧 Token 问题。
        requestBuilder.header("Authorization", "Bearer $apiToken")

        val requestBody = body?.toRequestBody(JSON_MEDIA_TYPE)
        if (body != null) requestBuilder.header("Content-Type", "application/json")
        requestBuilder.method(
            method,
            when {
                method == "GET" || method == "HEAD" -> null
                requestBody != null -> requestBody
                else -> EMPTY_BODY
            },
        )

        requireCurrent(endpoint)
        return client.newCall(requestBuilder.build()).consumeResponse { response ->
            RawResponse(
                code = response.code,
                contentType = response.header("Content-Type").orEmpty(),
                body = response.body?.string().orEmpty(),
                etag = response.header("ETag"),
            )
        }
    }

    private fun <T> decodeResponse(
        response: RawResponse,
        deserializer: DeserializationStrategy<T>,
    ): T {
        if (!response.isSuccessful) {
            // 401/403 不再笼统映射为“登录失效”。403 在设置、安全等接口中有真实业务含义；
            // 非 Gateway Unauthorized 的 401（例如 OAuth login failed）同样必须保留原状态码。
            throw GatewayException.Http(
                response.code,
                response.body.trim().ifBlank { "HTTP ${response.code}" },
            )
        }
        val contentType = response.contentType.lowercase()
        if (contentType.isNotBlank() && "application/json" !in contentType) {
            val normalized = response.body.trimStart().lowercase()
            if (normalized.startsWith("<!doctype") || normalized.startsWith("<html")) {
                throw GatewayException.HtmlResponse()
            }
            throw GatewayException.NonJsonResponse()
        }
        return try {
            json.decodeFromString(deserializer, response.body)
        } catch (error: Exception) {
            throw GatewayException.InvalidPayload(error)
        }
    }

    /**
     * 服务端 Gateway 鉴权失败的契约是 JSON `{"error":"Unauthorized"}`。
     *
     * 这里只接受字段值或兼容纯文本严格等于 `Unauthorized`，不做 contains/忽略大小写匹配，
     * 避免把第三方 OAuth、Provider 或业务正文中偶然出现的 unauthorized 单词误判为短期 Token 失效。
     */
    private fun isGatewayUnauthorized(body: String): Boolean {
        val normalized = body.trim()
        if (normalized == GATEWAY_UNAUTHORIZED) return true
        return runCatching {
            json.parseToJsonElement(normalized)
                .jsonObject["error"]
                ?.jsonPrimitive
                ?.contentOrNull == GATEWAY_UNAUTHORIZED
        }.getOrDefault(false)
    }

    internal suspend inline fun <reified T> get(path: String, query: Map<String, Any?> = emptyMap()): T =
        request(path, serializer(), query = query)

    internal suspend inline fun <reified T, reified B> post(path: String, body: B): T =
        request(path, serializer(), method = "POST", body = encode(body, serializer()))

    /** 将已有线模型作为操作参数中的 JSON 对象发送，保留其序列化字段名。 */
    fun <B> payload(value: B, serializer: SerializationStrategy<B>): JsonElement =
        json.encodeToJsonElement(serializer, value)

    fun <B> encode(value: B, serializer: SerializationStrategy<B>): String =
        json.encodeToString(serializer, value)

    /**
     * 把 Gateway 返回的相对媒体路径补齐为 Android 图片/系统 Intent 可消费的绝对 URL。
     *
     * 这里只拼接公开的 base URL，不附加或暴露 API Token。`data:`、`content:` 与 `file:` URI
     * 已经是完整资源标识，必须原样保留；HTTP(S) 地址也不能被当前 Gateway origin 覆盖。
     */
    fun resolveUrl(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isBlank()) return trimmed
        if (
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("data:", ignoreCase = true) ||
                trimmed.startsWith("content:", ignoreCase = true) ||
                trimmed.startsWith("file:", ignoreCase = true)
        ) {
            return trimmed
        }
        val base = endpointProvider.baseUrl.trimEnd('/')
        return if (trimmed.startsWith('/')) "$base$trimmed" else "$base/$trimmed"
    }

    private data class RawResponse(
        val code: Int,
        val contentType: String,
        val body: String,
        val etag: String?,
    ) {
        val isSuccessful: Boolean get() = code in 200..299
    }

    private fun String.requireUsableToken(): String =
        takeIf(String::isNotBlank) ?: throw GatewayException.AuthenticationRequired("empty api token")

    companion object {
        private const val GATEWAY_UNAUTHORIZED = "Unauthorized"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val EMPTY_BODY = ByteArray(0).toRequestBody(null)
    }
}

/** 规范快照及其 HTTP 验证器，调用方按请求身份保管。 */
data class ConditionalGatewayResponse<T>(val value: T, val etag: String?)
