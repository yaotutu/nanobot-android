package com.nanobot.android.core.network

import javax.inject.Inject
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** 语音与会话使用同一 Gateway 地址和身份，MiniMax 密钥只由语音服务持有。 */
class GatewayVoiceClient @Inject constructor(private val api: GatewayApiClient) {
    suspend fun transcribe(dataUrl: String): String =
        request("/api/voice/transcribe", mapOf("data_url" to dataUrl), 95).getValue("text")

    /** 唤醒只提交活跃语音窗口，服务端返回关键词在该窗口中的结束位置。 */
    suspend fun wakeEndMs(dataUrl: String): Long? =
        request("/api/voice/wake", mapOf("data_url" to dataUrl), 5)["end_ms"]
            ?.toLongOrNull()?.takeIf { it >= 0 }

    suspend fun synthesize(text: String): String =
        request("/api/voice/speech", mapOf("text" to text), 95).getValue("audio_base64")

    private suspend fun request(path: String, body: Map<String, String>, timeout: Long): Map<String, String> =
        api.request(
            path = path,
            deserializer = fields,
            method = "POST",
            body = api.encode(body, fields),
            timeoutSeconds = timeout,
        )

    private companion object {
        val fields = MapSerializer(String.serializer(), String.serializer())
    }
}
