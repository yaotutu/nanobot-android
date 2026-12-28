package com.nanobot.android.feature.settings

import com.nanobot.android.core.model.SettingsPayload
import com.nanobot.android.core.model.VersionCheckResult
import com.nanobot.android.core.network.GatewayApiClient
import com.nanobot.android.core.network.GatewayRead
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SettingsUiState(
    val payload: SettingsPayload? = null,
    val versionCheck: VersionCheckResult? = null,
    val loading: Boolean = false,
    val pending: Set<String> = emptySet(),
    val error: String? = null,
)

interface SettingsRepository {
    val state: StateFlow<SettingsUiState>

    /** 清理当前登录会话的设置，并使所有在途设置读取和版本检查响应失效。 */
    fun reset()

    suspend fun refresh()
    suspend fun checkVersion()
}

@Singleton
class DefaultSettingsRepository @Inject constructor(
    private val api: GatewayApiClient,
) : SettingsRepository {
    private val refreshGeneration = AtomicLong(0)
    private val sessionGeneration = AtomicLong(0)
    private val versionCheckMutex = Mutex()
    private val mutable = MutableStateFlow(SettingsUiState())
    override val state: StateFlow<SettingsUiState> = mutable.asStateFlow()

    override suspend fun refresh() {
        val expectedSession = sessionGeneration.get()
        val expectedRefresh = refreshGeneration.incrementAndGet()
        val old = mutable.value
        if (!isCurrent(expectedSession, expectedRefresh)) return

        mutable.value = old.copy(loading = true, error = null)
        try {
            val settings = api.read<SettingsPayload>(GatewayRead.SETTINGS)
            updateIfCurrent(expectedSession, expectedRefresh) { current ->
                current.copy(
                    payload = settings,
                    loading = false,
                    error = null,
                )
            }
        } catch (error: CancellationException) {
            // 只有仍属于当前会话且没有被更新的 refresh 才能恢复旧状态。
            updateIfCurrent(expectedSession, expectedRefresh) { old }
            throw error
        } catch (error: Exception) {
            updateIfCurrent(expectedSession, expectedRefresh) {
                it.copy(
                    loading = false,
                    error = error.message ?: "settings_refresh_failed",
                )
            }
        }
    }

    override fun reset() {
        // 先递增 session/refresh 代次，再清空状态；旧请求返回后会被统一的
        // updateIfSession/updateIfCurrent 检查拦截，不能恢复旧账号的数据、错误或 pending。
        sessionGeneration.incrementAndGet()
        refreshGeneration.incrementAndGet()
        mutable.value = SettingsUiState()
    }

    private fun updateIfSession(
        expectedSession: Long,
        transform: (SettingsUiState) -> SettingsUiState,
    ) {
        if (isCurrent(expectedSession)) mutable.value = transform(mutable.value)
    }

    private fun updateIfCurrent(
        expectedSession: Long,
        expectedRefresh: Long,
        transform: (SettingsUiState) -> SettingsUiState,
    ) {
        if (isCurrent(expectedSession, expectedRefresh)) mutable.value = transform(mutable.value)
    }

    private fun isCurrent(expectedSession: Long, expectedRefresh: Long? = null): Boolean =
        sessionGeneration.get() == expectedSession &&
            (expectedRefresh == null || refreshGeneration.get() == expectedRefresh)

    override suspend fun checkVersion() = versionCheckMutex.withLock {
        val expectedSession = sessionGeneration.get()
        // Gateway 的版本检查是只读请求。序列化重复点击，注销后只允许当前认证代次更新结果。
        updateIfSession(expectedSession) { it.copy(pending = it.pending + "version", error = null) }
        try {
            val result = api.read<VersionCheckResult>(GatewayRead.VERSION_CHECK)
            updateIfSession(expectedSession) { it.copy(versionCheck = result) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            updateIfSession(expectedSession) { it.copy(error = error.message ?: "settings_action_failed") }
        } finally {
            updateIfSession(expectedSession) { it.copy(pending = it.pending - "version") }
        }
    }
}
