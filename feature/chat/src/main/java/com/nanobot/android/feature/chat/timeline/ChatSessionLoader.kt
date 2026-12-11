package com.nanobot.android.feature.chat.timeline

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
        return try {
            if (latest && generation != null) {
                val cached = latestCache?.takeIf { it.sessionKey == sessionKey && it.generation == generation }
                val response = api.readThread(sessionKey, before, latest, cached?.response)
                if (cached != null && response === cached.response) return cached.projected
                val (hydrated, complete) = hydrateTraceDetails(sessionKey, response.value)
                val projected = hydrated.projectMessages()
                // 部分详情失败时保留基本历史，但下次刷新不能用 304 固定住缺失的轨迹。
                latestCache = if (complete) LatestThread(sessionKey, generation, response, projected) else null
                projected
            } else {
                hydrateTraceDetails(sessionKey, api.readThread(sessionKey, before, latest).value).first.projectMessages()
            }
        } catch (error: GatewayException.Http) {
            // WebUI 用 404 表示该会话尚无可读取的规范线程；其他 HTTP 错误必须继续上抛。
            if (error.status != 404) throw error
            if (latest && generation != null) latestCache = null
            null
        }
    }

    /** 保留原事件位置，用详情替换摘要；同时限制长页的在途读取数。 */
    private suspend fun hydrateTraceDetails(
        sessionKey: String,
        page: WebUiThreadPayload,
    ): Pair<WebUiThreadPayload, Boolean> = coroutineScope {
        val refs = page.events.mapNotNull(::traceDetailRef).distinct()
        if (refs.isEmpty()) return@coroutineScope page to true
        val permits = Semaphore(4)
        val details = refs.map { ref ->
            async {
                permits.withPermit {
                    val resolved = try {
                        (api.readThreadTraceDetail(sessionKey, ref)["events"] as? JsonArray)
                            ?.filterIsInstance<JsonObject>()?.takeIf { it.isNotEmpty() }
                    } catch (error: GatewayException) {
                        if (error is GatewayException.AuthenticationRequired) throw error
                        null
                    }
                    ref to resolved
                }
            }
        }.awaitAll().toMap()
        val events = page.events.flatMap { event -> details[traceDetailRef(event)] ?: listOf(event) }
        page.copy(events = events) to details.values.none { it == null }
    }

    private fun traceDetailRef(event: JsonObject): String? =
        ((event["trace_detail"] as? JsonObject)?.get("ref") as? JsonPrimitive)
            ?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)

    private data class LatestThread(
        val sessionKey: String,
        val generation: Long,
        val response: ConditionalGatewayResponse<WebUiThreadPayload>,
        val projected: WebUiThreadPayload,
    )

    suspend fun loadAutomations(sessionKey: String): List<SessionAutomationJob> =
        api.readSessionAutomations(sessionKey).jobs
}
