package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.timeline.projectMessages
import com.nanobot.android.core.model.SessionAutomationJob
import com.nanobot.android.core.model.WebUiThreadPayload
import com.nanobot.android.core.network.ConditionalGatewayResponse
import com.nanobot.android.core.network.GatewayApiClient
import com.nanobot.android.core.network.GatewayException

/**
 * Chat 会话只读 HTTP 数据源，集中维护 sessionKey 的 path-segment 编码和分页协议。
 * Repository 仍负责会话身份校验与时间线归并；数据源不得持有当前选中会话，避免迟到响应自行写回。
 */
internal class ChatSessionLoader(
    private val api: GatewayApiClient,
) {
    // latest 由 Repository 串行调用；分页独立读取，不能覆盖 latest 的验证器。
    private var latestCache: LatestThread? = null

    suspend fun loadThread(
        sessionKey: String,
        before: String?,
        latest: Boolean,
        generation: Long? = null,
    ): WebUiThreadPayload? {
        val query = buildMap<String, Any?> {
            put("limit", if (latest) 160 else 120)
            if (latest) put("direction", "latest")
            if (before != null) put("before", before)
        }
        return try {
            if (latest && generation != null) {
                val cached = latestCache?.takeIf { it.sessionKey == sessionKey && it.generation == generation }
                val response = api.readThread(sessionKey, query, cached?.response)
                if (cached != null && response === cached.response) return cached.projected
                val projected = response.value.projectMessages()
                latestCache = LatestThread(sessionKey, generation, response, projected)
                projected
            } else {
                api.readThread(sessionKey, query).value.projectMessages()
            }
        } catch (error: GatewayException.Http) {
            // WebUI 用 404 表示该会话尚无可读取的规范线程；其他 HTTP 错误必须继续上抛。
            if (error.status != 404) throw error
            if (latest && generation != null) latestCache = null
            null
        }
    }

    private data class LatestThread(
        val sessionKey: String,
        val generation: Long,
        val response: ConditionalGatewayResponse<WebUiThreadPayload>,
        val projected: WebUiThreadPayload,
    )

    suspend fun loadAutomations(sessionKey: String): List<SessionAutomationJob> =
        api.readSessionAutomations(sessionKey).jobs
}
