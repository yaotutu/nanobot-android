package com.nanobot.android

import com.nanobot.android.core.designsystem.supportsNanobotPanes
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.designsystem.nanobotElevatedGroupColor
import com.nanobot.android.core.model.ChatSummary
import com.nanobot.android.core.model.displayName
import com.nanobot.android.core.model.SidebarSortMode
import com.nanobot.android.core.persistence.DensityPreference
import com.nanobot.android.core.persistence.ThemePreference
import com.nanobot.android.core.persistence.UserPreferences
import com.nanobot.android.core.transport.TransportStatus
import com.nanobot.android.feature.auth.AuthScreen
import com.nanobot.android.feature.auth.AuthState
import com.nanobot.android.feature.auth.GatewayConfigurationError
import com.nanobot.android.feature.auth.GatewayConnectionState
import com.nanobot.android.feature.auth.gatewayConfigurationErrorMessage
import com.nanobot.android.feature.chat.ChatScreen
import com.nanobot.android.feature.chat.ChatViewModel
import com.nanobot.android.feature.chat.ConversationListItem
import com.nanobot.android.feature.chat.ConversationListDrawerContent
import com.nanobot.android.feature.settings.SETTINGS_SECTION_MODELS
import com.nanobot.android.feature.settings.AppUpdateStatus
import com.nanobot.android.feature.settings.SettingsScreen
import com.nanobot.android.feature.settings.SettingsViewModel
import com.nanobot.android.feature.settings.StandbyConversationChoice
import com.nanobot.android.feature.sidebar.SidebarSnapshotSource
import com.nanobot.android.feature.sidebar.SidebarUiState
import com.nanobot.android.standby.StandbyScreen
import com.nanobot.android.core.network.GatewayVoiceClient
import com.nanobot.android.widget.WidgetOpenResult
import com.nanobot.android.widget.resolveWidgetConversation
import com.nanobot.android.feature.sidebar.SidebarViewModel
import java.util.Locale
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import com.nanobot.android.core.designsystem.R as DesignR
import com.nanobot.android.feature.settings.R as SettingsR


@Composable
fun NanobotRoot(appViewModel: AppViewModel, gatewayVoice: GatewayVoiceClient) {
    val authState by appViewModel.authState.collectAsStateWithLifecycle()
    val loadedPreferences by appViewModel.preferences.collectAsStateWithLifecycle()
    val preferences = loadedPreferences ?: UserPreferences()
    val rootState by appViewModel.rootUiState.collectAsStateWithLifecycle()
    val darkTheme = when (preferences.theme) {
        ThemePreference.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
    }
    val view = LocalView.current
    // 待机舞台使用固定深色背景，系统栏图标随当前实际页面调亮，退出后恢复应用主题的对比度。
    val lightSystemBars = !darkTheme && !(authState is AuthState.Ready && rootState.effectiveDestination(preferences.standbyMode) == AppDestination.STANDBY)
    // 保持系统状态栏和导航栏可见。应用已经启用了 edge-to-edge，真正需要做的是让
    // 内容避开系统栏，而不是把系统栏隐藏后再依赖固定 dp 偏移模拟安全区域。
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = lightSystemBars
            isAppearanceLightNavigationBars = lightSystemBars
        }
    }
    NanobotTheme(
        darkTheme = darkTheme,
        compact = preferences.density == DensityPreference.COMPACT,
    ) {
        Surface(Modifier.fillMaxSize()) {
            when (val state = authState) {
                is AuthState.Booting -> LoadingScreen()
                is AuthState.Configuration -> AuthScreen(state, appViewModel::connectGateway)
                is AuthState.Unreachable -> UnreachableScreen(
                    error = state.error,
                    serverUrl = state.serverUrl,
                    onRetry = appViewModel::retry,
                    onLoginAgain = appViewModel::editGatewayConfiguration,
                )
                // 等待 DataStore 首次读取，避免开启待机模式的设备冷启动时短暂挂载聊天。
                is AuthState.Ready -> if (loadedPreferences == null) LoadingScreen()
                    else ReadyRoot(state, appViewModel, gatewayVoice, preferences)
            }
        }
    }
}

@Composable
private fun LoadingScreen() {
    // 启动过渡使用低饱和冷底色 + 品牌徽章容器，与 Auth/Settings 保持同一视觉起点。
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Surface(
                modifier = Modifier.size(72.dp),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(DesignR.drawable.nanobot_mark),
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                        tint = Color.Unspecified,
                    )
                }
            }
            CircularProgressIndicator(strokeWidth = 3.dp)
            Text(
                text = stringResource(R.string.connecting_gateway),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun UnreachableScreen(
    error: GatewayConfigurationError,
    serverUrl: String,
    onRetry: () -> Unit,
    onLoginAgain: () -> Unit,
) {
    // 不可达恢复页与认证页共用 surfaceContainerLow 底板和 28dp 居中容器，避免在平板上散成整屏孤立文字。
    Box(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = nanobotElevatedGroupColor(),
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Surface(
                    modifier = Modifier.size(64.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(DesignR.drawable.nanobot_mark),
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = Color.Unspecified,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.gateway_unreachable),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Text(
                        text = serverUrl,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                Text(
                    text = gatewayConfigurationErrorMessage(error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                // 两个恢复动作并排呈现：左侧主按钮继续使用当前地址重试，右侧次按钮进入
                // 完整登录配置。固定使用 weight 和 48dp 最小高度，窄屏与横屏都能舒适触控。
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = CircleShape,
                        onClick = onRetry,
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.retry), Modifier.padding(start = 8.dp))
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        shape = CircleShape,
                        onClick = onLoginAgain,
                    ) {
                        Text(stringResource(R.string.login_again))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadyRoot(
    authState: AuthState.Ready,
    appViewModel: AppViewModel,
    gatewayVoice: GatewayVoiceClient,
    preferences: UserPreferences,
    sidebarViewModel: SidebarViewModel = hiltViewModel(),
    chatViewModel: ChatViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel = hiltViewModel(),
) {
    val sidebar by sidebarViewModel.state.collectAsStateWithLifecycle()
    val transport by appViewModel.transportState.collectAsStateWithLifecycle()
    val rootUiState by appViewModel.rootUiState.collectAsStateWithLifecycle()
    val gatewayReconfiguration by appViewModel.gatewayReconfiguration.collectAsStateWithLifecycle()
    val selectedKey = rootUiState.selectedKey
    val standbyMode = preferences.standbyMode
    val destination = rootUiState.effectiveDestination(standbyMode)
    val voiceConversation by appViewModel.voiceConversation.collectAsStateWithLifecycle()
    val voiceBinding = voiceConversation?.takeIf { it.epoch == authState.sessionEpoch }
    val manualVoiceChatId = voiceBinding?.overrideChatId
    val manualTargetUnconfirmed = manualVoiceChatId != null &&
        sidebar.sessions.none { it.chatId == manualVoiceChatId && it.key == "websocket:$manualVoiceChatId" }
    val boundConversationMissing = manualTargetUnconfirmed && sidebar.source == SidebarSnapshotSource.REMOTE
    // 先等待侧栏确认显式绑定的身份；如果窗口已消失，停在当前页等待用户重新选择。
    val voiceChatId = voiceBinding?.chatId?.takeUnless {
        manualTargetUnconfirmed || voiceBinding?.savingBinding == true
    }
    val dedicatedVoiceChatId = voiceBinding?.dedicatedChatId
    val voiceTitle = stringResource(R.string.standby_voice_conversation)
    val gatewayReady = transport.status == TransportStatus.OPEN
    LaunchedEffect(authState.sessionEpoch, destination, gatewayReady) {
        // 平时恢复绑定以便显示历史窗口；只有进入待机且 Gateway 可用时才申请新会话。
        appViewModel.prepareVoiceConversation(authState, destination == AppDestination.STANDBY && gatewayReady)
    }
    val draftingNewTopic = rootUiState.draftingNewTopic
    // 配置尺寸跟随窗口调整，但软键盘弹出不会让输入中的两栏突然切回抽屉。
    val configuration = LocalConfiguration.current
    val wideChat = destination == AppDestination.CHAT &&
        showsConversationPane(configuration.screenWidthDp.dp, configuration.screenHeightDp.dp)
    val conversationQuery = rememberTextFieldState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val sidebarSnackbar = remember { SnackbarHostState() }
    val gatewaySnackbar = remember { SnackbarHostState() }
    val gatewayErrorMessage = authState.error?.let { gatewayConfigurationErrorMessage(it) }
        ?: stringResource(R.string.gateway_unreachable)
    val retryLabel = stringResource(R.string.retry)

    val appUpdate by settingsViewModel.appUpdateState.collectAsStateWithLifecycle()
    val availableVersion = (appUpdate.status as? AppUpdateStatus.UpdateAvailable)?.update?.versionName
    var shownUpdateVersion by rememberSaveable { mutableStateOf<String?>(null) }
    val updateActionLabel = stringResource(SettingsR.string.settings_check_for_updates)
    val updateMessage = availableVersion?.let {
        stringResource(SettingsR.string.settings_update_found, it)
    }
    // 根界面与设置页面共享更新状态。Repository 负责节流，提示每个版本只展示一次，
    // 用户打开后继续由设置页处理下载、未知来源授权和系统安装结果。
    DisposableEffect(lifecycleOwner, settingsViewModel) {
        // 首次注册及从后台回到前台都检查，短时间返回由 Repository 合并节流。
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) settingsViewModel.autoCheckAppUpdate()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(destination, availableVersion) {
        if (destination == AppDestination.CHAT && updateMessage != null &&
            availableVersion != shownUpdateVersion
        ) {
            val result = sidebarSnackbar.showSnackbar(
                message = updateMessage,
                actionLabel = updateActionLabel,
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
            shownUpdateVersion = availableVersion
            if (result == SnackbarResult.ActionPerformed) {
                appViewModel.openSettings()
                settingsViewModel.openAppUpdate()
            }
        }
    }

    val canUseDrawer = destination == AppDestination.CHAT && !wideChat
    // 抽屉只属于窄屏聊天。离开该布局时丢弃旧锚点与展开状态，返回时重新从关闭状态开始。
    val drawerState = key(canUseDrawer) { rememberDrawerState(DrawerValue.Closed) }
    val drawerScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val drawerView = LocalView.current
    val dismissIme: () -> Unit = {
        // Drawer 与聊天共用同一个窗口。打开面板本身不会让 Compose 结束输入连接，
        // 显式释放原焦点并请求收起键盘，之后侧栏搜索仍可通过自己的输入框重新打开 IME。
        focusManager.clearFocus()
        val window = (drawerView.context as? android.app.Activity)?.window
        if (window != null) {
            // IME 尚在展开时，直接更新窗口的 inset 可见性请求，避免旧输入连接的 show 覆盖收起。
            WindowCompat.getInsetsController(window, drawerView).hide(WindowInsetsCompat.Type.ime())
        } else {
            keyboard?.hide()
        }
    }
    val openDrawer: () -> Unit = {
        dismissIme()
        drawerScope.launch { drawerState.open() }
    }
    val closeDrawer: () -> Unit = {
        dismissIme()
        drawerScope.launch { drawerState.close() }
    }
    LaunchedEffect(drawerState) {
        // 抽屉自带遮罩点击和滑动关闭，不走页面的 closeDrawer 回调。只处理后续关闭目标，
        // 避免初次渲染或布局切换时把仍在编辑的输入框清焦点。
        snapshotFlow { drawerState.targetValue }.drop(1).collect { target ->
            if (target == DrawerValue.Closed) dismissIme()
        }
    }
    BackHandler(enabled = canUseDrawer && drawerState.isOpen, onBack = closeDrawer)

    DisposableEffect(authState.sessionEpoch, chatViewModel) {
        // ChatViewModel 由 Activity 持有；离开当前认证范围时清除队列快照和在途操作。
        onDispose { chatViewModel.clearQueueScope() }
    }

    DisposableEffect(lifecycleOwner, chatViewModel, destination) {
        // 设置页与后台暂停新的自动出队；已经提交的发送仍由队列等待回执。
        fun updateChatVisibility() {
            chatViewModel.setChatVisible(
                destination == AppDestination.CHAT &&
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
            )
        }
        val observer = LifecycleEventObserver { _, _ -> updateChatVisibility() }
        lifecycleOwner.lifecycle.addObserver(observer)
        updateChatVisibility()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            chatViewModel.setChatVisible(false)
        }
    }

    DisposableEffect(lifecycleOwner, chatViewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                // ReadyRoot 不会因锁屏自动离开 Composition，Activity-scoped ChatViewModel 也不会
                // onCleared；必须把 STOP 明确传入 Chat，确保后台不继续持有麦克风。
                chatViewModel.onAppBackgrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(authState.connection, gatewayErrorMessage, retryLabel) {
        // 离线只影响云端同步能力，不替换 Root 或清空缓存。使用独立 SnackbarHost 提供明确
        // 的重试入口，避免与 Sidebar 业务错误互相阻塞；连接恢复后立即撤下离线提示。
        gatewaySnackbar.currentSnackbarData?.dismiss()
        if (authState.connection == GatewayConnectionState.OFFLINE) {
            val result = gatewaySnackbar.showSnackbar(
                message = gatewayErrorMessage,
                actionLabel = retryLabel,
                duration = SnackbarDuration.Indefinite,
            )
            if (result == SnackbarResult.ActionPerformed) appViewModel.retry()
        }
    }

    LaunchedEffect(sidebar.error) {
        val error = sidebar.error ?: return@LaunchedEffect
        sidebarSnackbar.showSnackbar(error)
        sidebarViewModel.clearError()
    }
    val sortedSessions = remember(sidebar.sessions, sidebar.sidebar, dedicatedVoiceChatId, voiceTitle) {
        // 用本地化标题标出该设备的语音历史，保留用户在侧栏设置的显式别名。
        val sessions = sidebar.sessions.map { session ->
            if (session.chatId == dedicatedVoiceChatId) session.copy(title = voiceTitle) else session
        }
        sortSidebarSessions(sessions, sidebar)
    }
    val visibleSessions = remember(sortedSessions, sidebar.sidebar) {
        sortedSessions.filter { session ->
            sidebar.sidebar.view.showArchived || session.key !in sidebar.sidebar.archivedKeys
        }
    }
    val widgetTarget by appViewModel.pendingWidgetConversation.collectAsStateWithLifecycle()
    val restoredSidebarEpoch by appViewModel.restoredSidebarEpoch.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(visibleSessions, selectedKey, draftingNewTopic, sidebar, authState, widgetTarget, restoredSidebarEpoch, destination) {
        // 待机使用独立目标。保留聊天选择，待机期间也不会消费小组件跳转。
        if (destination == AppDestination.STANDBY) return@LaunchedEffect
        // 与常规会话选择共用一个 effect，避免冷启动自动选择覆盖已经验证的桌面跳转。
        val target = widgetTarget
        if (target != null) {
            when (resolveWidgetConversation(target, authState, restoredSidebarEpoch, sidebar)) {
                WidgetOpenResult.WAIT -> Unit
                WidgetOpenResult.OPEN -> {
                    if (appViewModel.consumeWidgetConversation(target, authState, open = true)) {
                        // 桌面快捷入口也会换会话，宽屏没有抽屉可代为结束旧输入连接。
                        if (canUseDrawer) closeDrawer() else dismissIme()
                    }
                }
                WidgetOpenResult.UNAVAILABLE -> {
                    if (appViewModel.consumeWidgetConversation(target, authState, open = false)) {
                        android.widget.Toast.makeText(context, R.string.widget_unavailable, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            return@LaunchedEffect
        }
        val reconciled = reconcileSessionSelection(
            visibleKeys = visibleSessions.map { it.key },
            selectedKey = selectedKey,
            draftingNewTopic = draftingNewTopic,
            sidebarLoaded = sidebar.loaded,
        )
        if (selectedKey != reconciled.selectedKey || draftingNewTopic != reconciled.draftingNewTopic) {
            appViewModel.updateSessionSelection(reconciled)
        }
    }
    val selected = visibleSessions.firstOrNull { it.key == selectedKey }
    // 新会话的候选 Workspace 只来自用户已经拥有的会话元数据；同一路径在多个会话中出现时
    // 只保留一个选项，避免把会话数量误当成 Workspace 数量。
    val requestNewConversation: () -> Unit = {
        // 新建动作只负责进入空白主题，Workspace 选择延后到 Composer，避免默认 Workspace
        // 已经满足需求时还要先打断用户一次。Composer 会在首条消息发送前捕获最终选择。
        appViewModel.beginNewTopic()
        chatViewModel.startNewTopic()
    }
    val visibleConversationChatId = selected?.chatId?.takeIf {
        destination == AppDestination.CHAT &&
            drawerState.isClosed && drawerState.targetValue == DrawerValue.Closed
    }
    DisposableEffect(lifecycleOwner, visibleConversationChatId, sidebarViewModel) {
        // 只有前台真正露出的聊天才清未读。打开抽屉、设置页或切到后台后，
        // 保留选择，但从 Sidebar 的已读判定中移除它。
        fun updateVisibleConversation() {
            sidebarViewModel.markRead(
                visibleConversationChatId.takeIf {
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                },
            )
        }

        val observer = LifecycleEventObserver { _, _ -> updateVisibleConversation() }
        lifecycleOwner.lifecycle.addObserver(observer)
        updateVisibleConversation()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            sidebarViewModel.markRead(null)
        }
    }
    // 会话栏需要活跃和归档两种展示集合。两者都来自同一份 Sidebar
    // 快照，归档只是客户端过滤，不改变服务端返回的数据或会话选择算法。
    val conversationItems = remember(sortedSessions, sidebar) {
        sortedSessions
            .filter { it.key !in sidebar.sidebar.archivedKeys }
            .map { session ->
                ConversationListItem(
                    key = session.key,
                    title = session.displayTitle(sidebar),
                    preview = session.preview,
                    workspaceName = session.workspaceScope?.displayName(),
                    pinned = session.key in sidebar.sidebar.pinnedKeys,
                    archived = false,
                    pending = session.key in sidebar.pendingKeys,
                    running = session.chatId in sidebar.runningChatIds,
                    unread = session.chatId in sidebar.unreadChatIds,
                )
            }
    }
    val archivedConversationItems = remember(sortedSessions, sidebar) {
        sortedSessions
            .filter { it.key in sidebar.sidebar.archivedKeys }
            .map { session ->
                ConversationListItem(
                    key = session.key,
                    title = session.displayTitle(sidebar),
                    preview = session.preview,
                    workspaceName = session.workspaceScope?.displayName(),
                    pinned = session.key in sidebar.sidebar.pinnedKeys,
                    archived = true,
                    pending = session.key in sidebar.pendingKeys,
                    running = session.chatId in sidebar.runningChatIds,
                    unread = session.chatId in sidebar.unreadChatIds,
                )
            }
    }
    val voiceSummary = sortedSessions.firstOrNull { it.chatId == voiceChatId }
    // 账号切换后即使 Sidebar 选择复用了相同键，也要重新绑定草稿与队列。
    LaunchedEffect(
        authState.sessionEpoch,
        destination == AppDestination.STANDBY,
        voiceChatId,
        voiceSummary?.workspaceScope,
        voiceSummary?.modelPreset,
        selected?.key,
        selected?.modelPreset,
        selected?.workspaceScope,
        selectedKey,
        draftingNewTopic,
        sidebar.loaded,
    ) {
        if (destination == AppDestination.STANDBY) {
            // 绑定尚未就绪时禁止回退到普通聊天目标，录音界面也会做相同的身份校验。
            if (voiceChatId != null) chatViewModel.openVoiceConversation(
                voiceChatId,
                voiceSummary?.workspaceScope,
                voiceSummary?.modelPreset,
            )
            return@LaunchedEffect
        }
        when {
            selected != null -> chatViewModel.open(
                selected.key,
                selected.chatId,
                selected.workspaceScope,
                selected.modelPreset,
            )
            // 删除最后一个已加载会话后，必须把 ChatRepository 也切回新主题，
            // 否则 Root 虽然没有 selectedKey，聊天页仍会持有已删除的 chatId。该分支也会处理
            // 启动时的空选择恢复，因此只能恢复 new-topic 草稿，不能按“用户主动新建”清空输入。
            selectedKey == null && (sidebar.loaded && !draftingNewTopic || chatViewModel.hasStandbyConversation) ->
                chatViewModel.restoreNewTopic()
        }
    }

    // 两种容器共用查询、列表快照和回调；窗口变化不触碰当前会话、草稿或 Repository。
    // 侧栏与抽屉统一使用 `surfaceContainerLow` 作为导航底板，宽窗下聊天阅读区通过左缘 28dp 圆角
    // 的 `surface` 画布自然浮现，取代生硬的 1px 垂直分隔线。
    val conversationPaneColor = MaterialTheme.colorScheme.surfaceContainerLow
    val conversationPane: @Composable () -> Unit = {
        ConversationListDrawerContent(
            items = conversationItems,
            archivedItems = archivedConversationItems,
            paneVisible = wideChat || drawerState.isOpen,
            selectedKey = selectedKey,
            queryState = conversationQuery,
            containerColor = conversationPaneColor,
            onSelect = { item ->
                if (wideChat) dismissIme() else closeDrawer()
                appViewModel.selectSession(item.key)
            },
            onNewTopic = {
                if (wideChat) dismissIme() else closeDrawer()
                requestNewConversation()
            },
            onOpenSettings = {
                dismissIme()
                if (wideChat) {
                    appViewModel.openSettings()
                } else {
                    // 等抽屉合上再切页。切页会移除 Drawer 的布局锚点，提前切换会让返回时恢复打开状态。
                    drawerScope.launch {
                        drawerState.close()
                        appViewModel.openSettings()
                    }
                }
            },
            onTogglePinned = sidebarViewModel::togglePinned,
            onRename = { item, title -> sidebarViewModel.rename(item.key, title) },
            onArchive = sidebarViewModel::toggleArchived,
            onDelete = { item -> sidebarViewModel.delete(item.key) },
        )
    }
    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = canUseDrawer && drawerState.isOpen,
        scrimColor = if (canUseDrawer) MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f)
            else androidx.compose.ui.graphics.Color.Transparent,
        drawerContent = {
            if (canUseDrawer) {
                ModalDrawerSheet(
                    modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(0.9f),
                    drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    drawerContentColor = MaterialTheme.colorScheme.onSurface,
                    content = { conversationPane() },
                )
            }
        },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when (destination) {
                AppDestination.CHAT -> Row(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    if (wideChat) {
                        Surface(
                            modifier = Modifier.width(320.dp).fillMaxHeight(),
                            color = conversationPaneColor,
                        ) {
                            // 系统栏边距只约束可交互内容；外层背景覆盖系统栏，避免上下出现断色。
                            Box(
                                Modifier.fillMaxSize().windowInsetsPadding(
                                    WindowInsets.systemBars.only(
                                        WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.Start,
                                    ),
                                ),
                            ) {
                                conversationPane()
                            }
                        }
                    }
                    // 聊天内容保持在同一个组合位置，窗口宽度变化不会重建滚动和编辑状态；
                    // 宽窗下为聊天主画布赋予左侧 28dp 圆角，与导航栏形成 M3 Expressive 层次分离。
                    val chatPaneShape = if (wideChat) {
                        RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
                    } else {
                        RectangleShape
                    }
                    ChatScreen(
                        modifier = Modifier
                            .weight(1f)
                            .clip(chatPaneShape),
                        viewModel = chatViewModel,
                        title = selected?.displayTitle(sidebar) ?: stringResource(R.string.new_topic),
                        onOpenDrawer = openDrawer.takeIf { canUseDrawer },
                        topBarAppAction = {
                            IconButton(onClick = {
                                dismissIme()
                                // 聊天的录音动作随页面离开结束，同时把最后一段输入存回当前草稿。
                                chatViewModel.onAppBackgrounded()
                                appViewModel.openStandby()
                            }) {
                                Icon(
                                    Icons.Rounded.Pets,
                                    contentDescription = stringResource(R.string.standby_open),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        conversationItems = conversationItems,
                        archivedConversationItems = archivedConversationItems,
                        selectedConversationKey = selectedKey,
                        onRenameConversation = { item, title ->
                            sidebarViewModel.rename(item.key, title)
                        },
                        conversationMutationError = sidebar.error,
                        onClearConversationMutationError = sidebarViewModel::clearError,
                        onToggleTheme = appViewModel::toggleTheme,
                        onOpenModelSettings = {
                            // 模型快捷入口来源是 Chat，因此返回时不经过 Settings Home。
                            appViewModel.openSettings(SETTINGS_SECTION_MODELS)
                        },
                        // Chat feature 只接收 TransportStatus 这一最小只读边界，用于顶部状态展示；
                        // WebSocket 重连与生命周期仍由 AppViewModel/Transport 管理，避免 UI 产生第二状态源。
                        transportStatus = transport.status,
                        onSessionCreated = { key ->
                            if (selectedKey != key) {
                                // 新会话出现在 Sidebar 前继续保留 drafting guard，避免传播窗口内
                                // 被第一条旧会话抢占；只在刷新后由 reconcileSessionSelection 清除。
                                appViewModel.updateSessionSelection(
                                    SessionSelection(key, draftingNewTopic),
                                )
                                sidebarViewModel.refresh()
                            }
                        },
                    )
                }
                AppDestination.STANDBY -> StandbyScreen(
                    chatViewModel = chatViewModel,
                    gatewayVoice = gatewayVoice,
                    voiceChatId = voiceChatId,
                    pinned = standbyMode,
                    wakeEnabled = preferences.standbyWakeEnabled,
                    connectionReady = gatewayReady,
                    sessionFailed = voiceBinding?.failed == true && voiceChatId == null,
                    boundConversationMissing = boundConversationMissing,
                    voicePrompt = preferences.standbyPrompt.takeIf { preferences.standbyPromptEnabled }.orEmpty(),
                    onRetrySession = { appViewModel.prepareVoiceConversation(authState, create = true) },
                    onExit = {
                        if (standbyMode) appViewModel.disableStandbyMode()
                        else appViewModel.navigateBack(skipSettingsOverview = true)
                    },
                )
                AppDestination.SETTINGS -> SettingsScreen(
                    onBack = appViewModel::navigateBack,
                    onLogout = appViewModel::logout,
                    onReconnect = appViewModel::reconnect,
                    onReconfigureGateway = appViewModel::reconfigureGateway,
                    gatewayReconfigurationInProgress = gatewayReconfiguration.submitting,
                    gatewayReconfigurationError = gatewayReconfiguration.error?.let { error ->
                        gatewayConfigurationErrorMessage(error)
                    },
                    gatewayReconfigurationSuccessGeneration = gatewayReconfiguration.successGeneration,
                    connectionStatus = transport.status.displayName(),
                    // 展示认证与网络层实际使用的客户端入口，禁止误用服务端内部监听地址。
                    gatewayEndpoint = appViewModel.gatewayServerUrl,
                    standbyConversations = sortedSessions
                        .filter { it.key == "websocket:${it.chatId}" }
                        .map { StandbyConversationChoice(it.chatId, it.displayTitle(sidebar)) },
                    standbyConversationId = voiceBinding?.overrideChatId,
                    standbyConversationError = voiceBinding?.failed == true,
                    onSelectStandbyConversation = { id ->
                        appViewModel.selectStandbyConversation(authState, id)
                    },
                    initialSection = rootUiState.settingsSection,
                    onOpenSection = appViewModel::openSettingsSection,
                    onSectionChange = appViewModel::setSettingsSection,
                    viewModel = settingsViewModel,
                )
            }
            // 待机画面只显示角色和退出操作，连接和会话反馈放回原聊天或设置页处理。
            if (destination != AppDestination.STANDBY) {
                // 顶部和底部 Snackbar 需分别避开状态栏与导航栏/软键盘区域，避免边缘提示被遮挡。
                SnackbarHost(
                    hostState = gatewaySnackbar,
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(16.dp),
                )
                SnackbarHost(
                    hostState = sidebarSnackbar,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(16.dp),
                )
            }
        }
    }
}

/** 宽窗可容纳 320dp 会话栏与独立阅读区；低矮窗口留下输入与键盘空间。 */
internal fun showsConversationPane(width: Dp, height: Dp): Boolean = supportsNanobotPanes(width.value, height.value, minimumWidthDp = 840f)

internal data class SessionSelection(
    val selectedKey: String?,
    val draftingNewTopic: Boolean,
)

internal fun reconcileSessionSelection(
    visibleKeys: List<String>,
    selectedKey: String?,
    draftingNewTopic: Boolean,
    sidebarLoaded: Boolean = false,
): SessionSelection {
    if (draftingNewTopic) {
        val createdSessionVisible = selectedKey != null && selectedKey in visibleKeys
        return SessionSelection(
            selectedKey = selectedKey,
            draftingNewTopic = !createdSessionVisible,
        )
    }

    // A restored selection arrives before the first Sidebar refresh completes. Preserve it
    // while the list is empty so the subsequent loaded list can validate it instead of
    // prematurely falling back to the first topic.
    if (!sidebarLoaded && visibleKeys.isEmpty() && selectedKey != null) {
        return SessionSelection(selectedKey = selectedKey, draftingNewTopic = false)
    }

    val validSelection = selectedKey?.takeIf { it in visibleKeys }
    return SessionSelection(
        selectedKey = validSelection ?: visibleKeys.firstOrNull(),
        draftingNewTopic = false,
    )
}


/**
 * 按服务端 Sidebar view 的显式排序模式生成稳定顺序。
 *
 * 时间字段是 Gateway 返回的 ISO-8601 字符串，同一格式下可直接按字典序比较；缺失值统一排在末尾，
 * 再以标题和 key 作为稳定 tie-breaker，避免刷新时相同时间的行随机跳动。
 */
internal fun sortSidebarSessions(
    sessions: List<ChatSummary>,
    state: SidebarUiState,
): List<ChatSummary> {
    val titleOf: (ChatSummary) -> String = { session ->
        session.displayTitle(state).lowercase(Locale.ROOT)
    }
    val stableTitleComparator = compareBy<ChatSummary>(titleOf).thenBy(ChatSummary::key)
    val primary = when (state.sidebar.view.sort) {
        SidebarSortMode.UPDATED_DESC -> compareByDescending<ChatSummary> {
            it.updatedAt ?: it.createdAt ?: ""
        }
        SidebarSortMode.CREATED_DESC -> compareByDescending<ChatSummary> { it.createdAt ?: "" }
        SidebarSortMode.TITLE_ASC -> stableTitleComparator
    }
    return if (state.sidebar.view.sort == SidebarSortMode.TITLE_ASC) {
        sessions.sortedWith(primary)
    } else {
        sessions.sortedWith(primary.then(stableTitleComparator))
    }
}

private fun ChatSummary.displayTitle(state: SidebarUiState): String =
    state.sidebar.titleOverrides[key] ?: title?.takeIf(String::isNotBlank) ?: preview.takeIf(String::isNotBlank) ?: chatId

private fun TransportStatus.displayName(): String = when (this) {
    TransportStatus.OPEN -> "Connected"
    TransportStatus.CONNECTING -> "Connecting"
    TransportStatus.RECONNECTING -> "Reconnecting"
    TransportStatus.ERROR -> "Connection error"
    TransportStatus.CLOSED -> "Disconnected"
    TransportStatus.IDLE -> "Idle"
}
