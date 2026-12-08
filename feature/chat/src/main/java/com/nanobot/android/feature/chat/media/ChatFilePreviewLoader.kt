package com.nanobot.android.feature.chat.media

import com.nanobot.android.core.network.GatewayApiClient
import com.nanobot.android.feature.chat.ChatUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 预览请求与会话切换共用写锁，核对代次与提交结果必须是同一个操作。 */
internal class ChatFilePreviewLoader(
    private val api: GatewayApiClient,
    private val scope: CoroutineScope,
    private val stateLock: Any,
    private val state: MutableStateFlow<ChatUiState>,
) {
    private var generation = 0L

    fun invalidate() {
        synchronized(stateLock) { generation += 1L }
    }

    fun open(path: String) {
        val (key, request) = synchronized(stateLock) {
            val key = state.value.sessionKey?.takeIf(String::isNotBlank)
            generation += 1L
            state.update {
                it.copy(filePreview = null, filePreviewLoading = key != null,
                    filePreviewError = if (key == null) "chat_session_required" else null)
            }
            if (key == null) return
            key to generation
        }
        scope.launch {
            val result = try {
                Result.success(api.readFilePreview(key, path))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
            synchronized(stateLock) {
                if (generation != request || state.value.sessionKey != key) return@synchronized
                state.update {
                    it.copy(filePreview = result.getOrNull(), filePreviewLoading = false,
                        filePreviewError = result.exceptionOrNull()?.let { error -> error.message ?: "file_preview_failed" })
                }
            }
        }
    }

    fun close() {
        synchronized(stateLock) {
            generation += 1L
            state.update { it.copy(filePreview = null, filePreviewLoading = false, filePreviewError = null) }
        }
    }
}
