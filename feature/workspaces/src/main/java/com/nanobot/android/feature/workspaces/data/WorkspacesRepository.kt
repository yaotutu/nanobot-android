package com.nanobot.android.feature.workspaces.data

import com.nanobot.android.core.model.WorkspacesPayload
import com.nanobot.android.core.network.GatewayApiClient
import com.nanobot.android.core.network.GatewayRead
import com.nanobot.android.core.workspace.WorkspaceAccessProvider
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface WorkspacesRepository {
    val state: StateFlow<WorkspacesUiState>

    /** 清理当前会话的工作区快照，并使在途 refresh 失效。 */
    fun reset()

    suspend fun refresh()
}

data class WorkspacesUiState(
    val payload: WorkspacesPayload? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

@Singleton
class DefaultWorkspacesRepository @Inject constructor(
    private val api: GatewayApiClient,
) : WorkspacesRepository, WorkspaceAccessProvider {
    private val mutableState = MutableStateFlow(WorkspacesUiState())
    override val state: StateFlow<WorkspacesUiState> = mutableState.asStateFlow()
    // 对外只暴露工作区访问快照，避免其他 feature 依赖本 feature 的 UI 状态模型。
    private val mutableWorkspaces = MutableStateFlow<WorkspacesPayload?>(null)
    override val workspaces: StateFlow<WorkspacesPayload?> = mutableWorkspaces.asStateFlow()
    private val sessionGeneration = AtomicLong(0L)
    private val refreshGeneration = AtomicLong(0L)

    override fun reset() {
        // 旧请求返回后同时检查 session 和 refresh 代次，确保 logout 后不会恢复旧数据。
        sessionGeneration.incrementAndGet()
        refreshGeneration.incrementAndGet()
        mutableState.value = WorkspacesUiState()
        mutableWorkspaces.value = null
    }

    override suspend fun refresh() {
        val expectedSession = sessionGeneration.get()
        val generation = refreshGeneration.incrementAndGet()
        val old = mutableState.value
        if (sessionGeneration.get() != expectedSession || refreshGeneration.get() != generation) return
        mutableState.value = old.copy(loading = true, error = null)
        try {
            val payload = api.read<WorkspacesPayload>(GatewayRead.WORKSPACES)
            if (sessionGeneration.get() == expectedSession && refreshGeneration.get() == generation) {
                mutableState.value = mutableState.value.copy(
                    payload = payload,
                    loading = false,
                    error = null,
                )
                mutableWorkspaces.value = payload
            }
        } catch (error: CancellationException) {
            if (sessionGeneration.get() == expectedSession && refreshGeneration.get() == generation) {
                mutableState.value = old
            }
            throw error
        } catch (error: Exception) {
            if (sessionGeneration.get() == expectedSession && refreshGeneration.get() == generation) {
                mutableState.value = old.copy(
                    loading = false,
                    error = error.message ?: "workspaces_refresh_failed",
                )
            }
        }
    }
}
