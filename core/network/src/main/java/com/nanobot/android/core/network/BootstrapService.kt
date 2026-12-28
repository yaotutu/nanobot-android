package com.nanobot.android.core.network

import com.nanobot.android.core.model.BootstrapResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android 使用 Gateway WebUI 协议 v1。与服务端 client_contract 一致，先校验区间，
 * 再检查双方是否共享本协议以及 Gateway 是否声明核心能力。
 */
fun BootstrapResponse.requireCompatibleWebUi() {
    val identity = terminal ?: return
    val contract = identity.webui
    val issue = when {
        contract == null || contract.minProtocol < 1 || contract.maxProtocol < contract.minProtocol ->
            WebUiCompatibilityIssue.INVALID_CONTRACT
        contract.minProtocol > ANDROID_WEBUI_PROTOCOL -> WebUiCompatibilityIssue.UPDATE_ANDROID
        contract.maxProtocol < ANDROID_WEBUI_PROTOCOL || "webui.core.v1" !in contract.capabilities ->
            WebUiCompatibilityIssue.UPDATE_GATEWAY
        else -> return
    }
    throw GatewayException.IncompatibleWebUi(issue)
}

private const val ANDROID_WEBUI_PROTOCOL = 1

@Singleton
class BootstrapService @Inject constructor(
    @param:RestClient client: OkHttpClient,
    private val json: Json,
) {
    // Bootstrap Secret 使用自定义头，必须拒绝所有重定向，防止凭据离开配置入口。
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    suspend fun fetch(baseUrl: String, secret: String): BootstrapResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/').plus("/webui/bootstrap").toHttpUrl())
            .header("Accept", "application/json")
            .apply { if (secret.isNotBlank()) header("X-Nanobot-Auth", secret) }
            .get()
            .build()
        try {
            client.newCall(request).await().use { response ->
                if (response.code == 401 || response.code == 403) throw GatewayException.AuthenticationRequired("bootstrap failed: HTTP ${response.code}")
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw GatewayException.Http(response.code, text.trim().ifBlank { "HTTP ${response.code}" })
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.isNotBlank() && "application/json" !in contentType) {
                    val normalized = text.trimStart().lowercase()
                    if (normalized.startsWith("<!doctype") || normalized.startsWith("<html")) throw GatewayException.HtmlResponse()
                    throw GatewayException.NonJsonResponse()
                }
                val payload = try { json.decodeFromString<BootstrapResponse>(text) }
                catch (error: Exception) { throw GatewayException.InvalidPayload(error) }
                if (payload.token.isBlank() || payload.apiToken.isBlank() || payload.wsPath.isBlank()) throw GatewayException.AuthenticationRequired("bootstrap response missing credentials")
                return@withContext payload
            }
        } catch (error: GatewayException) { throw error }
        catch (error: InterruptedIOException) {
            // OkHttp 的超时可能表现为 SocketTimeoutException 或其他 InterruptedIOException；
            // 两者都属于请求超时，必须与 GatewayApiClient 保持一致的错误语义。
            throw GatewayException.Timeout(error)
        }
        catch (error: IOException) { throw GatewayException.Network(error) }
    }

    fun deriveWebSocketUrl(baseUrl: String, payload: BootstrapResponse): String {
        // Bootstrap 只决定网关上的路径和一次性令牌。绝对 ws_url 可能指向代理的内部监听地址，
        // Android 必须沿用 REST 的主机和端口，避免把这次连接的令牌发送到其他入口。
        val path = if (payload.wsPath.startsWith('/')) payload.wsPath else "/${payload.wsPath}"
        return baseUrl.toHttpUrl().newBuilder()
            .encodedPath(path)
            .addQueryParameter("token", payload.token)
            .build()
            .toString()
    }
}
