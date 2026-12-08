package com.nanobot.android

import com.nanobot.android.core.persistence.ComposerDraftStore
import com.nanobot.android.core.persistence.StartupCacheStore
import com.nanobot.android.feature.apps.AppsRepository
import com.nanobot.android.feature.automations.AutomationsRepository
import com.nanobot.android.feature.channels.ChannelsRepository
import com.nanobot.android.feature.chat.ChatRepository
import com.nanobot.android.feature.security.SecurityRepository
import com.nanobot.android.feature.settings.SettingsRepository
import com.nanobot.android.feature.sidebar.SidebarRepository
import com.nanobot.android.feature.skills.SkillsRepository
import com.nanobot.android.feature.workspaces.data.WorkspacesRepository
import com.nanobot.android.core.transport.NanobotTransport
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 在应用组合根协调本地恢复、远端加载和认证范围退出。
 *
 * 这里刻意使用显式依赖和固定调用顺序，而不是为单次 logout 引入跨模块契约、
 * Hilt multibinding 或通用生命周期框架。Repository 继续各自负责提升请求代次，
 * 本协调器只负责保证退出登录时不会遗漏某个 feature 的内存快照。
 */
@Singleton
class GatewaySessionLifecycle @Inject constructor(
    private val transport: NanobotTransport,
    private val chatRepository: ChatRepository,
    private val channelsRepository: ChannelsRepository,
    private val sidebarRepository: SidebarRepository,
    private val appsRepository: AppsRepository,
    private val skillsRepository: SkillsRepository,
    private val automationsRepository: AutomationsRepository,
    private val securityRepository: SecurityRepository,
    private val workspacesRepository: WorkspacesRepository,
    private val settingsRepository: SettingsRepository,
    private val composerDraftStore: ComposerDraftStore,
    private val startupCacheStore: StartupCacheStore,
) {
    /**
     * 在认证状态进入 Ready 后启动需要 Token 的会话级加载。
     *
     * 当前只有 Chat 的 Composer 目录需要显式入口；其他 feature 仍由各自页面触发刷新。
     * 把调用保留在 app 组合根，避免 feature:auth 反向依赖 feature:chat。
     */
    val sidebarState = sidebarRepository.state

    suspend fun refreshSessions() = sidebarRepository.refresh()

    suspend fun onLocalSessionAvailable(profileId: String) {
        // 本地阶段只恢复无副作用的缓存，不能触发任何需要 Token 的 HTTP 或 WebSocket 操作。
        sidebarRepository.restoreCached(profileId)
    }

    suspend fun onAuthenticated(sessionEpoch: Long) {
        chatRepository.onAuthenticated(sessionEpoch)
        sidebarRepository.refresh()
    }

    /**
     * 删除与当前认证主体绑定的持久化 Composer Draft。
     *
     * 该操作必须在认证仓库真正 logout 前完成：数据库中的消息正文、引用和附件 data URL 都属于
     * 当前账号的本地私有数据，若保留到下一账号会造成跨账号内容泄漏。方法保持 suspend，避免在
     * 主线程使用 runBlocking；调用方通过 finally 保证即使数据库清理失败也仍会完成认证注销。
     */
    suspend fun loadSessionSelection(profileId: String): String? =
        startupCacheStore.loadSelection(profileId)

    suspend fun saveSessionSelection(profileId: String, selectedSessionKey: String?) {
        startupCacheStore.saveSelection(profileId, selectedSessionKey)
    }

    suspend fun clearPersistedSession(profileId: String?) {
        if (profileId == null) return
        // 重新配置后新身份可能已经开始保存，清理只允许触及离开身份的命名空间。
        composerDraftStore.deleteProfile(profileId)
        startupCacheStore.deleteProfile(profileId)
    }

    /** 切换 Gateway 或离开 Ready 时同步失效业务状态，避免旧订阅进入下一条连接。 */
    fun deactivate() {
        resetAll()
        transport.clearAttachments()
        transport.close()
    }

    /**
     * 同步使旧会话的全部业务状态失效。
     *
     * reset() 不能被异步调度：认证注销开始前必须先提升所有 Repository 的会话代次，
     * 否则 logout 前已经发出的慢请求可能在新账号登录后把旧账号数据写回 StateFlow。
     */
    fun resetAll() {
        chatRepository.reset()
        channelsRepository.reset()
        sidebarRepository.reset()
        appsRepository.reset()
        skillsRepository.reset()
        automationsRepository.reset()
        securityRepository.reset()
        workspacesRepository.reset()
        settingsRepository.reset()
    }
}
