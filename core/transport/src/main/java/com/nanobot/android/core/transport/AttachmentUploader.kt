package com.nanobot.android.core.transport

import com.nanobot.android.core.model.OutboundMedia
import com.nanobot.android.core.model.UploadedMedia
import com.nanobot.android.core.network.await
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** 使用当前 Socket 下发的独立令牌上传附件，连接代次及引用有效性由调用方管理。 */
internal class AttachmentUploader(baseClient: OkHttpClient, private val json: Json) {
    private val client by lazy {
        baseClient.newBuilder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(315, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .readTimeout(300, TimeUnit.SECONDS)
            .build()
    }

    suspend fun upload(url: HttpUrl, token: String, entry: OutboundMedia): UploadedMedia {
        // 草稿保留 data URL 供本地预览。请求体只发送解码后的二进制，令牌只放在授权头。
        val (header, base64) = entry.dataUrl.split(',', limit = 2).also {
            require(it.size == 2) { "attachment_invalid_payload" }
        }
        require(header.startsWith("data:") && header.endsWith(";base64")) { "attachment_invalid_payload" }
        val mime = header.removePrefix("data:").removeSuffix(";base64").toMediaType()
        val bytes = Base64.decode(base64)
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $token")
            .apply {
                entry.name?.let {
                    header("X-Attachment-Name", URLEncoder.encode(it, Charsets.UTF_8.name()).replace("+", "%20"))
                }
            }
            .post(bytes.toRequestBody(mime))
            .build()
        val reference = client.newCall(request).await().use { response ->
            check(response.isSuccessful) { "attachment_upload_failed_${response.code}" }
            json.decodeFromString<UploadedMedia>(response.body?.string().orEmpty()).reference
        }
        check(reference.isNotBlank()) { "attachment_invalid_payload" }
        return UploadedMedia(reference, entry.name)
    }
}
