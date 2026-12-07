package com.nanobot.android

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nanobot.android.core.persistence.ThemePreference
import com.nanobot.android.core.persistence.UserPreferences
import com.nanobot.android.core.persistence.UserPreferencesRepository
import com.nanobot.android.core.transport.NanobotTransport
import com.nanobot.android.core.transport.TransportState
import com.nanobot.android.feature.auth.AuthSessionRepository
import com.nanobot.android.feature.auth.AuthState
import com.nanobot.android.feature.auth.GatewayConfigurationError
import com.nanobot.android.feature.auth.GatewayConfigurationResult
import com.nanobot.android.feature.auth.GatewayConnectionState
import com.nanobot.android.feature.auth.GatewayConnectionConfig
import com.nanobot.android.feature.settings.SETTINGS_SECTION_STANDBY
import com.nanobot.android.feature.settings.SETTINGS_SECTION_OVERVIEW
import com.nanobot.android.widget.WidgetConversation
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

internal enum class AppDestination { CHAT, SETTINGS, STANDBY }

/**
 * Settings 中完整 Gateway 重配操作的 app 级状态。
 *
 * Settings feature 只消费是否提交、错误和成功代次，不读取 Auth feature 的会话状态。
 * [successGeneration] 即使地址未变化也会递增，用于清空 Secret 输入，避免把“同地址换整套配置”
 * 错误地当成无变化。Secret 本身绝不进入这个状态对象。
 */
internal data class GatewayReconfigurationUiState(
    val submitting: Boolean = false,
    val error: GatewayConfigurationError? = null,
    val successGeneration: Long = 0L,
)

/** 将结构化重配结果归约为不含 Secret 的 UI 状态。 */
internal fun GatewayReconfigurationUiState.afterGatewayReconfiguration(
    result: GatewayConfigurationResult,
): GatewayReconfigurationUiState = when (result) {
    is GatewayConfigurationResult.Success -> GatewayReconfigurationUiState(
        // 不依赖 URL 是否改变；同地址替换完整配置也必须产生新的成功信号。
        successGeneration = successGeneration + 1L,
    )
    is GatewayConfigurationResult.Failure -> copy(
        submitting = false,
        error = result.error,
    )
}

internal data class RootUiState(
    val selectedKey: String? = null,
    val destination: AppDestination = AppDestination.CHAT,
    val draftingNewTopic: Boolean = false,
    val settingsSection: String = SETTINGS_SECTION_OVERVIEW,
    /**
     * 当前非聊天页面的返回目标。
     *
     * Settings Home 打开的独立 feature 页面需要回到 Settings，而聊天页的模型快捷入口
     * 需要直接回到 Chat。把来源写入 SavedStateHandle，保证系统回收进程后返回行为不漂移。
     */
    val returnDestination: AppDestination = AppDestination.CHAT,
)

/** Gateway 切换只清除服务端作用域的会话选择，保留用户所在 Settings 页面。 */
internal fun RootUiState.clearGatewayScopedSelection(): RootUiState = copy(
    selectedKey = null,
    draftingNewTopic = false,
)

/** 设备偏好优先于任务栈恢复和小组件跳转，普通会话选择仍保存在任务栈。 */
internal fun RootUiState.effectiveDestination(standbyMode: Boolean): AppDestination =
    if (standbyMode) AppDestination.STANDBY else destination

/** 只有同一个认证周期可以使用本轮加载的会话。 */
internal data class VoiceConversation(
    val epoch: Long,
    val dedicatedChatId: String? = null,
    val overrideChatId: String? = null,
    val failed: Boolean = false,
    val savingBinding: Boolean = false,
) {
    // 明确绑定不可用时也保留用户选择，由待机界面提示，避免意外改发到另一个窗口。
    val chatId: String? get() = overrideChatId ?: dedicatedChatId
}

private const val ROOT_SELECTED_KEY = "root.selectedKey"
private const val ROOT_DESTINATION = "root.destination"
private const val ROOT_DRAFTING_NEW_TOPIC = "root.draftingNewTopic"
private const val ROOT_SETTINGS_SECTION = "root.settingsSection"
private const val ROOT_RETURN_DESTINATION = "root.returnDestination"

internal fun SavedStateHandle.readRootUiState(): RootUiState {
    val savedDestination = get<String>(ROOT_DESTINATION)
    val retiredSettingsChild =
        savedDestination in setOf("WORKSPACES", "APPS", "SKILLS", "AUTOMATIONS", "CHANNELS", "SECURITY")
    // 升级后仍可能恢复旧任务栈。管理页面回到设置首页；旧会话列表回到保有原选择的聊天。
    val destination = when {
        retiredSettingsChild || savedDestination == AppDestination.SETTINGS.name -> AppDestination.SETTINGS
        // 旋转和进程恢复继续显示用户主动进入的待机页；普通冷启动仍进聊天。
        savedDestination == AppDestination.STANDBY.name -> AppDestination.STANDBY
        else -> AppDestination.CHAT
    }
    val settingsSection = if (retiredSettingsChild) SETTINGS_SECTION_OVERVIEW else
        get<String>(ROOT_SETTINGS_SECTION)?.takeIf(String::isNotBlank) ?: SETTINGS_SECTION_OVERVIEW
    val returnDestination = if (!retiredSettingsChild && get<String>(ROOT_RETURN_DESTINATION) == AppDestination.SETTINGS.name) {
        AppDestination.SETTINGS
    } else {
        AppDestination.CHAT
    }

    return RootUiState(
        selectedKey = get(ROOT_SELECTED_KEY),
        destination = destination,
        draftingNewTopic = get<Boolean>(ROOT_DRAFTING_NEW_TOPIC) ?: false,
        settingsSection = settingsSection,
        returnDestination = returnDestination,
    )
}

/**
 * 计算根页面返回状态，保持实现为纯函数，便于锁定进程恢复后的导航语义。
 *
 * - Settings 内部详情以 Settings 自身作为 returnDestination，第一次返回只回首页；
 * - 从 Chat 直接打开的设置详情以 Chat 为来源，不额外经过 Settings Home。
 */
internal fun RootUiState.navigateBackState(skipSettingsOverview: Boolean = false): RootUiState = when {
    destination == AppDestination.CHAT -> this
    !skipSettingsOverview && returnDestination == AppDestination.SETTINGS ->
        copy(
            settingsSection = SETTINGS_SECTION_OVERVIEW,
            returnDestination = AppDestination.CHAT,
        )
    else ->
        copy(
            destination = AppDestination.CHAT,
            returnDestination = AppDestination.CHAT,
        )
}

/**
 * 执行退出登录时的同步清理，并把持久化消息清理和认证注销排到同步失效之后。
 *
 * 将这段编排单独抽成无 Android 依赖的函数，既保持 AppViewModel 的真实执行顺序，
 * 也让单元测试能够稳定验证“旧账号状态先失效、认证注销后触发”的不变量，避免为了
 * 测试而 mock 具体的 Android Repository 和 WebSocket Transport 实现。
 */
internal fun scheduleLogoutCleanup(
    scope: CoroutineScope,
    resetRootUiState: () -> Unit,
    resetSessionState: () -> Unit,
    clearAttachments: () -> Unit,
    closeTransport: () -> Unit,
    clearComposerDrafts: suspend () -> Unit,
    logout: suspend () -> Unit,
) {
    resetRootUiState()
    resetSessionState()
    clearAttachments()
    closeTransport()
    scope.launch {
        try {
            // Draft 含正文、引用和完整附件载荷，必须在切换认证主体前删除。
            clearComposerDrafts()
        } catch (error: Exception) {
            // 数据库故障不能让 logout 协程异常退出并把用户永久困在旧登录态；协程取消仍须
            // 保留结构化并发语义，由 finally 尝试完成认证仓库清理后继续向上传播。
            if (error is CancellationException) throw error
        } finally {
            // 无论本地消息删除成功或失败，认证仓库都必须清理 secret/bootstrap。
            logout()
        }
    }
}

/** 只有 profile 与 epoch 仍属于同一 Ready 会话时，才允许把异步读取的最近选择写回 Root。 */
internal fun RootUiState.restorePersistedSelectionIfCurrent(
    expectedAuth: AuthState.Ready,
    currentAuth: AuthState,
    persistedSelection: String?,
): RootUiState {
    if (!currentAuth.matchesReadySession(expectedAuth)) return this
    if (selectedKey != null || draftingNewTopic || persistedSelection == null) return this
    return copy(selectedKey = persistedSelection, draftingNewTopic = false)
}

/** profileId 与 sessionEpoch 共同定义一次可恢复的本地身份边界。 */
private fun AuthState.matchesReadySession(expected: AuthState.Ready): Boolean =
    this is AuthState.Ready && sessionEpoch == expected.sessionEpoch && profileId == expected.profileId

private fun SavedStateHandle.writeRootUiState(value: RootUiState) {
    this[ROOT_SELECTED_KEY] = value.selectedKey
    this[ROOT_DESTINATION] = value.destination.name
    this[ROOT_DRAFTING_NEW_TOPIC] = value.draftingNewTopic
    this[ROOT_SETTINGS_SECTION] = value.settingsSection
    this[ROOT_RETURN_DESTINATION] = value.returnDestination.name
}

@HiltViewModel
class AppViewModel @Inject constructor(
    private val authRepository: AuthSessionRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val transport: NanobotTransport,
    private val savedStateHandle: SavedStateHandle,
    private val sessionCleanup: SessionCleanup,
) : ViewModel() {
    val authState: StateFlow<AuthState> = authRepository.state
    val preferences: StateFlow<UserPreferences?> = preferencesRepository.preferences.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        null,
    )
    val transportState: StateFlow<TransportState> = transport.state

    /**
     * 当前认证会话真正使用的 Gateway 入口。
     *
     * Settings 摘要必须展示客户端连接入口，而不能展示服务端 payload 中的内部监听地址；
     * 后者可能是 127.0.0.1 等仅对服务端进程有意义的地址，会误导 Android 端排障。
     */
    val gatewayServerUrl: String
        get() = authRepository.baseUrl

    private val mutableRootUiState = MutableStateFlow(savedStateHandle.readRootUiState())
    internal val rootUiState: StateFlow<RootUiState> = mutableRootUiState.asStateFlow()

    // 请求在认证或 Sidebar 恢复期间可以跨旋转、跨进程重建保留，消费后即从任务状态移除。
    private val pendingWidgetState = MutableStateFlow(
        savedStateHandle.get<ArrayList<String>>("root.widgetConversation")
            ?.takeIf { it.size == 2 }
            ?.let { WidgetConversation(it[0], it[1]) },
    )
    internal val pendingWidgetConversation = pendingWidgetState.asStateFlow()
    private val restoredSidebarEpochState = MutableStateFlow<Long?>(null)
    internal val restoredSidebarEpoch = restoredSidebarEpochState.asStateFlow()

    internal fun requestWidgetConversation(target: WidgetConversation) {
        savedStateHandle["root.widgetConversation"] = arrayListOf(target.profileId, target.sessionKey)
        pendingWidgetState.value = target
    }

    internal fun consumeWidgetConversation(target: WidgetConversation, expected: AuthState.Ready, open: Boolean): Boolean {
        // 同一帧的旧 Compose effect 不得覆盖新的桌面点击或切换之后的认证身份。
        if (pendingWidgetState.value != target || !authState.value.matchesReadySession(expected)) return false
        savedStateHandle.remove<ArrayList<String>>("root.widgetConversation")
        pendingWidgetState.value = null
        if (open && target.profileId == expected.profileId) {
            updateRootUiState {
                copy(selectedKey = target.sessionKey, draftingNewTopic = false,
                    destination = AppDestination.CHAT, returnDestination = AppDestination.CHAT)
            }
        }
        return true
    }

    // 重新配置操作属于 app 组合根编排：它同时跨越 Auth、Root 会话状态和 Transport。
    // 这里只保存非敏感结果；Secret 从 Settings 回调直接传入一次性协程，绝不进入 StateFlow。
    private val mutableGatewayReconfiguration = MutableStateFlow(GatewayReconfigurationUiState())
    internal val gatewayReconfiguration: StateFlow<GatewayReconfigurationUiState> =
        mutableGatewayReconfiguration.asStateFlow()

    /**
     * 最近选择的 Room 写入与 logout/重配清理共用同一把锁。
     *
     * 仅靠 profileId 虽能阻止跨账号读取，却不能阻止“旧写入晚于 deleteProfile 完成”后重新留下
     * 已退出账号的选择记录。代次先废止尚未开始的写入，Mutex 再等待已经进入数据库调用的写入完成，
     * 随后的 profile 清理因此一定是该账号最后一次持久化操作。
     */
    private val selectionPersistenceMutex = Mutex()
    private val selectionPersistenceGeneration = AtomicLong(0L)

    init {
        authRepository.start()
        viewModelScope.launch {
            var restoredEpoch: Long? = null
            var authenticatedEpoch: Long? = null
            var hadReadySession = false
            authRepository.state.collectLatest { state ->
                if (state is AuthState.Ready) {
                    hadReadySession = true
                    if (restoredEpoch != state.sessionEpoch) {
                        // collectLatest 允许 CONNECTING→ONLINE 或账号切换立即取消旧恢复；只有缓存和选择
                        // 都恢复完成且认证身份仍相同时才登记 epoch，取消后的 ONLINE 状态会重新执行本地阶段。
                        sessionCleanup.onLocalSessionAvailable(state.profileId)
                        restorePersistedSelection(state)
                        if (authState.value.matchesReadySession(state)) {
                            restoredEpoch = state.sessionEpoch
                            // 只有当前身份的本地恢复结束，桌面入口才能读取共享 Sidebar 中的会话。
                            restoredSidebarEpochState.value = state.sessionEpoch
                        }
                    }
                    if (state.connection == GatewayConnectionState.ONLINE) {
                        if (authenticatedEpoch != state.sessionEpoch) {
                            sessionCleanup.onAuthenticated(state.sessionEpoch)
                            if (authState.value.matchesReadySession(state)) authenticatedEpoch = state.sessionEpoch
                        }
                        if (authState.value.matchesReadySession(state)) transport.connect()
                    } else {
                        // CONNECTING/OFFLINE 仍保留缓存 Root，但严格禁止提前建立实时连接。
                        transport.close()
                    }
                } else {
                    if (hadReadySession) {
                        // 认证拒绝、手工进入重新配置页和 logout 都属于离开当前身份边界。除清空
                        // Repository 外还要清掉内存中的旧选择，否则新 profile 若复用相同 sessionKey，
                        // Root 会跳过自己的最近选择恢复并短暂打开旧账号的会话标识。
                        invalidateSelectionPersistence()
                        updateRootUiState(persistSelection = false, RootUiState::clearGatewayScopedSelection)
                        sessionCleanup.resetAll()
                        transport.clearAttachments()
                        hadReadySession = false
                    }
                    restoredSidebarEpochState.value = null
                    restoredEpoch = null
                    authenticatedEpoch = null
                    transport.close()
                }
            }
        }
        viewModelScope.launch {
            preferencesRepository.preferences
                .map { preferences -> preferences.languageTag }
                .distinctUntilChanged()
                .collectLatest(::applyApplicationLocale)
        }
    }

    /** 初次使用必须提交完整地址和 Secret，不再保留只输入密码的入口。 */
    fun connectGateway(config: GatewayConnectionConfig) = viewModelScope.launch {
        authRepository.connect(config)
    }

    fun retry() = viewModelScope.launch { authRepository.retry() }

    /** 临时连接失败时进入完整配置页；现有持久化配置仍保留，可由用户改完后整体替换。 */
    fun editGatewayConfiguration() = authRepository.editConfiguration()

    /**
     * Settings 中验证并替换完整 Gateway 配置。
     *
     * 候选验证失败时 CredentialManager 保证不调用清理回调，因此旧 Gateway、旧会话和
     * WebSocket 全部继续工作。只有候选已经验证并原子持久化成功后，才同步清理旧会话，
     * 随后激活新配置并发布新的 Ready epoch。
     */
    fun reconfigureGateway(serverUrl: String, bootstrapSecret: String) {
        if (mutableGatewayReconfiguration.value.submitting) return
        mutableGatewayReconfiguration.value = mutableGatewayReconfiguration.value.copy(
            submitting = true,
            error = null,
        )
        viewModelScope.launch {
            val oldProfileId = (authState.value as? AuthState.Ready)?.profileId
            try {
                val result = authRepository.reconfigure(
                    config = GatewayConnectionConfig(serverUrl, bootstrapSecret),
                    beforeActivation = ::resetGatewayScopedStatePreservingNavigation,
                )
                mutableGatewayReconfiguration.value =
                    mutableGatewayReconfiguration.value.afterGatewayReconfiguration(result)
                if (result is GatewayConfigurationResult.Success && oldProfileId != null) {
                    // 新 profile 已激活后再按旧 profileId 删除缓存；先等待已进入 Room 的旧选择写入，
                    // 防止 deleteProfile 完成后又被迟到协程重新创建旧账号记录。
                    runCatching { clearPersistedSessionAfterSelectionWrites(oldProfileId) }
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                // ViewModel 销毁时无需再向已经离开的页面发布结果，但仍保持协程取消语义。
                throw error
            } catch (error: Exception) {
                // Repository 的预期失败都应返回结构化结果；这里兜住组合根或未来实现中的
                // 非预期异常，避免 Settings 永久停留在 submitting=true。状态不保存 Secret。
                mutableGatewayReconfiguration.value = mutableGatewayReconfiguration.value.copy(
                    submitting = false,
                    error = GatewayConfigurationError.Unknown(error.message),
                )
            } finally {
                // 协程正常结束、异常结束都必须解除提交锁。成功分支已经创建默认状态，这里不会
                // 改变 successGeneration；失败分支也只补强 submitting 不变量。
                if (mutableGatewayReconfiguration.value.submitting) {
                    mutableGatewayReconfiguration.value = mutableGatewayReconfiguration.value.copy(
                        submitting = false,
                    )
                }
            }
        }
    }

    fun logout() {
        val oldProfileId = (authState.value as? AuthState.Ready)?.profileId
        invalidateSelectionPersistence()
        scheduleLogoutCleanup(
            scope = viewModelScope,
            resetRootUiState = ::resetRootUiState,
            // app 组合根显式清理所有登录态 Repository，避免为一次 logout 引入
            // 独立契约模块或隐式 multibinding。
            resetSessionState = sessionCleanup::resetAll,
            // Logout 会改变认证主体；除了关闭连接，还必须清掉旧账号的 chat attach
            // 登记，避免新账号建立 WebSocket 时自动恢复旧账号的会话。
            clearAttachments = transport::clearAttachments,
            closeTransport = transport::close,
            clearComposerDrafts = { clearPersistedSessionAfterSelectionWrites(oldProfileId) },
            logout = authRepository::logout,
        )
    }
    /** Settings 的手工重连只替换当前登录会话的 Socket，不得借此激活已注销会话。 */
    fun reconnect() = transport.reconnect()
    fun toggleTheme() = viewModelScope.launch {
        val next = if (preferences.value?.theme == ThemePreference.DARK) {
            ThemePreference.LIGHT
        } else {
            ThemePreference.DARK
        }
        preferencesRepository.setTheme(next)
    }
    fun onForeground() = transport.resume()
    fun onBackground() = transport.onBackground()
    fun setNetworkAvailable(available: Boolean) = transport.setNetworkAvailable(available)

    private val voiceConversationMutex = Mutex()
    private val mutableVoiceConversation = MutableStateFlow<VoiceConversation?>(null)
    internal val voiceConversation = mutableVoiceConversation.asStateFlow()

    internal fun prepareVoiceConversation(expected: AuthState.Ready, create: Boolean) = viewModelScope.launch {
        // 在 ViewModel 内串行执行，旋转或退出页面时仍保存已收到的会话 ID，避免重复创建。
        voiceConversationMutex.withLock {
            if (!authState.value.matchesReadySession(expected)) return@withLock
            val existing = mutableVoiceConversation.value?.takeIf { it.epoch == expected.sessionEpoch }
            if (existing?.chatId != null || (!create && existing != null)) return@withLock
            mutableVoiceConversation.value = VoiceConversation(expected.sessionEpoch)
            try {
                val overrideId = preferencesRepository.readVoiceChatOverride(expected.profileId)
                var chatId = preferencesRepository.readVoiceChatId(expected.profileId)
                if (overrideId == null && chatId == null && create && authState.value.matchesReadySession(expected)) {
                    chatId = transport.newChat()
                    // 服务器确认后先写入原身份的绑定，随后才允许录音使用它。
                    preferencesRepository.saveVoiceChatId(expected.profileId, chatId)
                }
                if (authState.value.matchesReadySession(expected)) {
                    mutableVoiceConversation.value = VoiceConversation(expected.sessionEpoch, chatId, overrideId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (authState.value.matchesReadySession(expected)) {
                    mutableVoiceConversation.value = VoiceConversation(expected.sessionEpoch, failed = true)
                }
            }
        }
    }

    internal fun selectStandbyConversation(expected: AuthState.Ready, chatId: String?) = viewModelScope.launch {
        // 与自动创建串行，快速切换时不会让先前的 new_chat 回执覆盖用户刚保存的选择。
        voiceConversationMutex.withLock {
            if (!authState.value.matchesReadySession(expected)) return@withLock
            val previous = mutableVoiceConversation.value?.takeIf { it.epoch == expected.sessionEpoch }
                ?: VoiceConversation(expected.sessionEpoch)
            // 如果保存期间启用了待机，暂停语音入口，避免用上一份绑定发送。
            mutableVoiceConversation.value = previous.copy(savingBinding = true, failed = false)
            try {
                val dedicatedId = preferencesRepository.readVoiceChatId(expected.profileId)
                preferencesRepository.setVoiceChatOverride(expected.profileId, chatId)
                if (authState.value.matchesReadySession(expected)) {
                    mutableVoiceConversation.value = VoiceConversation(expected.sessionEpoch, dedicatedId, chatId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (authState.value.matchesReadySession(expected)) {
                    mutableVoiceConversation.value = previous.copy(failed = true, savingBinding = false)
                }
            }
        }
    }

    internal fun disableStandbyMode() = viewModelScope.launch {
        // 先确定离开后的页面，再解除根导航覆盖，避免闪回临时待机页或聊天页。
        openSettings(SETTINGS_SECTION_STANDBY)
        preferencesRepository.setStandbyMode(false)
    }

    /** 临时进入待机；返回时恢复原聊天选择和草稿。 */
    internal fun openStandby() = updateRootUiState {
        copy(destination = AppDestination.STANDBY, returnDestination = AppDestination.CHAT)
    }

    /** 从聊天页直接进入 Settings Home 或某个快捷设置，返回时仍回到聊天页。 */
    internal fun openSettings(section: String = SETTINGS_SECTION_OVERVIEW) {
        updateRootUiState {
            copy(
                destination = AppDestination.SETTINGS,
                settingsSection = section,
                returnDestination = AppDestination.CHAT,
            )
        }
    }

    /** 从 Settings Home 进入内部设置详情；返回键先回到 Settings Home。 */
    internal fun openSettingsSection(section: String) {
        updateRootUiState {
            copy(
                destination = AppDestination.SETTINGS,
                settingsSection = section,
                returnDestination = AppDestination.SETTINGS,
            )
        }
    }

    /** 设置详情之间的内部跳转保留最初进入来源。 */
    internal fun setSettingsSection(section: String) {
        updateRootUiState { copy(settingsSection = section) }
    }

    /** 依据持久化的来源执行系统返回和页面返回，形成 Chat → Settings → Child 的稳定层级。 */
    internal fun navigateBack(skipSettingsOverview: Boolean) = updateRootUiState {
        // 宽屏分类与详情同屏；返回直接离开设置，但不改变会话或草稿。
        navigateBackState(skipSettingsOverview)
    }

    internal fun selectSession(key: String) = updateRootUiState {
        copy(selectedKey = key, draftingNewTopic = false)
    }

    internal fun beginNewTopic() = updateRootUiState {
        // 新主题由聊天抽屉发起；同一次更新清理选择并进入聊天，避免中间导航态。
        copy(
            selectedKey = null,
            draftingNewTopic = true,
            destination = AppDestination.CHAT,
            returnDestination = AppDestination.CHAT,
        )
    }

    internal fun updateSessionSelection(selection: SessionSelection) = updateRootUiState {
        copy(
            selectedKey = selection.selectedKey,
            draftingNewTopic = selection.draftingNewTopic,
        )
    }

    /**
     * 完整 Gateway 替换成功前清理所有旧服务端作用域状态，同时保留当前 Settings 导航位置。
     *
     * 与 logout 不同，用户正在 Gateway Manage 页面等待结果；强制跳回 Chat 会丢失操作反馈。
     * 因此只清除会话选择和 drafting guard，再同步清理 feature 仓库、附件登记和旧 Socket。
     * 此函数故意不启动协程，确保 CredentialManager 激活新配置前清理顺序已经完成。
     */
    private fun resetGatewayScopedStatePreservingNavigation() {
        invalidateSelectionPersistence()
        updateRootUiState(persistSelection = false, RootUiState::clearGatewayScopedSelection)
        sessionCleanup.resetAll()
        transport.clearAttachments()
        transport.close()
    }

    private fun resetRootUiState() {
        val reset = RootUiState()
        mutableRootUiState.value = reset
        savedStateHandle.writeRootUiState(reset)
    }

    private inline fun updateRootUiState(
        persistSelection: Boolean = true,
        transform: RootUiState.() -> RootUiState,
    ) {
        val updated = mutableRootUiState.value.transform()
        if (updated == mutableRootUiState.value) return
        mutableRootUiState.value = updated
        savedStateHandle.writeRootUiState(updated)
        val profileId = (authState.value as? AuthState.Ready)?.profileId
        if (persistSelection && profileId != null && !updated.draftingNewTopic) {
            val expectedGeneration = selectionPersistenceGeneration.get()
            viewModelScope.launch {
                selectionPersistenceMutex.withLock {
                    val currentProfileId = (authState.value as? AuthState.Ready)?.profileId
                    if (
                        selectionPersistenceGeneration.get() == expectedGeneration &&
                        currentProfileId == profileId
                    ) {
                        try {
                            sessionCleanup.saveSessionSelection(profileId, updated.selectedKey)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // 最近选择只是启动加速元数据；写入失败不能影响当前会话，但协程取消必须透传。
                        }
                    }
                }
            }
        }
    }

    private suspend fun restorePersistedSelection(expectedAuth: AuthState.Ready) {
        val currentRoot = mutableRootUiState.value
        val selected = if (currentRoot.selectedKey == null && !currentRoot.draftingNewTopic) {
            sessionCleanup.loadSessionSelection(expectedAuth.profileId)
        } else {
            null
        }
        updateRootUiState(persistSelection = false) {
            restorePersistedSelectionIfCurrent(expectedAuth, authState.value, selected)
        }
    }

    /** 废止尚未进入 Room 的选择写入；已经持锁的写入由后续清理等待完成。 */
    private fun invalidateSelectionPersistence() {
        selectionPersistenceGeneration.incrementAndGet()
    }

    /** profile 清理与选择写入串行，保证清理完成后不会重新出现旧账号的最近选择。 */
    private suspend fun clearPersistedSessionAfterSelectionWrites(profileId: String?) {
        selectionPersistenceMutex.withLock {
            sessionCleanup.clearPersistedSession(profileId)
        }
    }

    private fun applyApplicationLocale(languageTag: String?) {
        val requested = LocaleListCompat.forLanguageTags(languageTag.orEmpty())
        if (AppCompatDelegate.getApplicationLocales().toLanguageTags() != requested.toLanguageTags()) {
            AppCompatDelegate.setApplicationLocales(requested)
        }
    }
}
