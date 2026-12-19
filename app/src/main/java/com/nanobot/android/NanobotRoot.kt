package com.nanobot.android

import com.nanobot.android.navigation.AppDestination
import com.nanobot.android.core.designsystem.supportsNanobotPanes
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.designsystem.nanobotElevatedGroupColor
import com.nanobot.android.core.persistence.DensityPreference
import com.nanobot.android.core.persistence.ConversationShortcutPreferences
import com.nanobot.android.core.persistence.ThemePreference
import com.nanobot.android.core.transport.TransportStatus
import com.nanobot.android.feature.auth.AuthScreen
import com.nanobot.android.feature.auth.AuthState
import com.nanobot.android.feature.auth.GatewayConfigurationError
import com.nanobot.android.feature.auth.GatewayConnectionState
import com.nanobot.android.feature.auth.gatewayConfigurationErrorMessage
import com.nanobot.android.feature.chat.ui.ChatScreen
import com.nanobot.android.feature.chat.ui.ChatReadingPositions
import com.nanobot.android.feature.chat.ChatViewModel
import com.nanobot.android.feature.sidebar.ConversationListDrawerContent
import com.nanobot.android.feature.sidebar.sidebarItems
import com.nanobot.android.feature.sidebar.sortSidebarSessions
import com.nanobot.android.feature.sidebar.displayTitle
import com.nanobot.android.feature.sidebar.isSelectableSession
import com.nanobot.android.feature.settings.SETTINGS_SECTION_MODELS
import com.nanobot.android.feature.settings.SETTINGS_SECTION_SYSTEM
import com.nanobot.android.feature.settings.AppUpdateStatus
import com.nanobot.android.feature.settings.ConversationShortcutOption
import com.nanobot.android.feature.settings.ConversationShortcutSettings
import com.nanobot.android.feature.settings.SettingsScreen
import com.nanobot.android.feature.settings.SettingsViewModel
import com.nanobot.android.widget.WidgetOpenResult
import com.nanobot.android.feature.sidebar.SidebarViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import com.nanobot.android.core.designsystem.R as DesignR
import com.nanobot.android.feature.settings.R as SettingsR


@Composable
fun NanobotRoot(appViewModel: AppViewModel) {
    val authState by appViewModel.authState.collectAsStateWithLifecycle()
    val preferences by appViewModel.preferences.collectAsStateWithLifecycle()
    val darkTheme = when (preferences.theme) {
        ThemePreference.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
    }
    val view = LocalView.current
    // 保持系统状态栏和导航栏可见。应用已经启用了 edge-to-edge，真正需要做的是让
    // 内容避开系统栏，而不是把系统栏隐藏后再依赖固定 dp 偏移模拟安全区域。
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }
    NanobotTheme(
        darkTheme = darkTheme,
        // 明暗由独立主题偏好决定；在支持的系统上才把 Material 色板切换到系统动态色。
        dynamicColor = preferences.useDynamicColor,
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
                is AuthState.Ready -> ReadyRoot(state, appViewModel)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadyRoot(
    authState: AuthState.Ready,
    appViewModel: AppViewModel,
    sidebarViewModel: SidebarViewModel = hiltViewModel(),
    chatViewModel: ChatViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel = hiltViewModel(),
) {
    val sidebar by sidebarViewModel.state.collectAsStateWithLifecycle()
    val gatewayConnection by appViewModel.gatewayConnection.collectAsStateWithLifecycle()
    val rootUiState by appViewModel.rootUiState.collectAsStateWithLifecycle()
    val gatewayReconfiguration by appViewModel.gatewayReconfiguration.collectAsStateWithLifecycle()
    val selectedKey = rootUiState.selectedKey
    // 聊天被设置页替换时保留阅读进度；即使同一地址重新认证，也用新的实例隔离历史位置。
    val chatReadingPositions = remember(authState.profileId, authState.sessionEpoch) { ChatReadingPositions() }
    // 边缘活动与侧栏共用会话选择，只为明确的结果跳转额外请求定位最新消息。
    var revealLatestSessionKey by remember(authState.sessionEpoch) { mutableStateOf<String?>(null) }
    val destination = rootUiState.destination
    // 配置尺寸跟随窗口调整，但软键盘弹出不会让输入中的两栏突然切回抽屉。
    val configuration = LocalConfiguration.current
    val wideChat = destination == AppDestination.CHAT &&
        showsConversationPane(configuration.screenWidthDp.dp, configuration.screenHeightDp.dp)
    val conversationQuery = rememberTextFieldState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val sidebarSnackbar = remember { SnackbarHostState() }
    val conversationNotice: @Composable (Modifier) -> Unit = { placement ->
        SnackbarHost(hostState = sidebarSnackbar, modifier = placement) { data ->
            // 保留提示文字和原操作，状态条使用与输入区和会话浮层相近的中性表面。
            Snackbar(
                snackbarData = data,
                shape = MaterialTheme.shapes.large,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                actionColor = MaterialTheme.colorScheme.primary,
                dismissActionContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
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
    val conversationDrawer = rememberConversationDrawer(canUseDrawer)
    val drawerState = conversationDrawer.state
    val reminderVisible = showsConversationReminder(
        destination = destination,
        drawerAvailable = canUseDrawer,
        drawerCurrent = drawerState.currentValue,
        drawerTarget = drawerState.targetValue,
    )
    val canPreviewReplies = reminderVisible && !WindowInsets.isImeVisible && gatewayConnection.status == TransportStatus.OPEN
    var previewReplies by remember(lifecycleOwner) { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner, sidebarViewModel, authState.sessionEpoch, canPreviewReplies) {
        // 离开前台、断开连接或进入输入场景时立即取消候选，避免在途历史读取回来后补弹。
        fun syncReminderEligibility() {
            previewReplies = canPreviewReplies && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            sidebarViewModel.setReplyRemindersEnabled(previewReplies)
        }
        val observer = LifecycleEventObserver { _, _ -> syncReminderEligibility() }
        lifecycleOwner.lifecycle.addObserver(observer)
        syncReminderEligibility()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            sidebarViewModel.setReplyRemindersEnabled(false)
        }
    }
    ObserveChatLifecycle(chatViewModel, authState.sessionEpoch, isChatPage = destination == AppDestination.CHAT)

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
    val sortedSessions = remember(sidebar.sessions, sidebar.sidebar) {
        sortSidebarSessions(sidebar.sessions, sidebar)
    }
    val context = LocalContext.current
    LaunchedEffect(appViewModel, chatViewModel) { appViewModel.coordinateChat(chatViewModel) }
    LaunchedEffect(appViewModel, conversationDrawer) {
        appViewModel.widgetEffects.collect { result ->
            when (result) {
                WidgetOpenResult.OPEN -> conversationDrawer.close()
                WidgetOpenResult.UNAVAILABLE ->
                    android.widget.Toast.makeText(context, R.string.widget_unavailable, android.widget.Toast.LENGTH_SHORT).show()
                WidgetOpenResult.WAIT -> Unit
            }
        }
    }
    val selected = sortedSessions.firstOrNull {
        it.key == selectedKey && sidebar.isSelectableSession(it)
    }
    // 新会话的候选 Workspace 只来自用户已经拥有的会话元数据；同一路径在多个会话中出现时
    // 只保留一个选项，避免把会话数量误当成 Workspace 数量。
    val requestNewConversation: () -> Unit = {
        // 新建动作只负责进入空白主题，Workspace 选择延后到 Composer，避免默认 Workspace
        // 已经满足需求时还要先打断用户一次。Composer 会在首条消息发送前捕获最终选择。
        revealLatestSessionKey = null
        appViewModel.beginNewTopic()
        chatViewModel.startNewTopic()
    }
    // 侧栏是当前聊天上的临时覆盖层。打开它不会结束当前会话的阅读状态，
    // 避免同一轮迟到的结束广播在用户查看侧栏时把蓝点重新点亮。
    val visibleConversationChatId = selected?.chatId?.takeIf { destination == AppDestination.CHAT }
    DisposableEffect(lifecycleOwner, visibleConversationChatId, sidebarViewModel) {
        // 设置等独立页面与 App 后台不再读当前会话；其他会话的未读不受影响。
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
    val (conversationItems, archivedConversationItems) = remember(sortedSessions, sidebar) {
        sidebarItems(sortedSessions, sidebar).partition { !it.archived }
    }
    val shortcutPreferencesFlow = remember(authState.profileId, appViewModel) {
        appViewModel.conversationShortcutPreferences(authState.profileId)
    }
    val shortcutPreferences by shortcutPreferencesFlow.collectAsStateWithLifecycle(ConversationShortcutPreferences())
    // 只使用 Gateway 给出的消息活动时间。设置编辑、重命名和打开会话都不延长 5/10 分钟窗口。
    val messageActivityByKey = remember(sidebar.sessions) {
        sidebar.sessions.mapNotNull { session -> session.conversationActivityMs?.let { session.key to it } }.toMap()
    }
    val shortcutClock by rememberConversationShortcutClock(messageActivityByKey, shortcutPreferences.window.minutes)
    val shortcutItems = remember(conversationItems, messageActivityByKey, shortcutPreferences, selectedKey, shortcutClock) {
        conversationShortcuts(conversationItems, messageActivityByKey, shortcutPreferences, selectedKey, shortcutClock)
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
                conversationDrawer.close()
                revealLatestSessionKey = null
                appViewModel.selectSession(item.key)
            },
            onNewTopic = {
                conversationDrawer.close()
                requestNewConversation()
            },
            onOpenSettings = { conversationDrawer.close { appViewModel.openSettings() } },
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
                        // 较窄双栏把更多宽度留给正文。标题随字号增宽，仍为四个 48dp 操作留出热区。
                        val minimumWidth = with(LocalDensity.current) { (34.sp.toDp() + 224.dp).coerceIn(264.dp, 320.dp) }
                        val paneWidth = (configuration.screenWidthDp.dp * 0.29f).coerceIn(minimumWidth, 320.dp)
                        Surface(
                            modifier = Modifier.width(paneWidth).fillMaxHeight(),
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
                        readingPositions = chatReadingPositions,
                        revealLatestSessionKey = revealLatestSessionKey,
                        onLatestSessionRevealed = { revealLatestSessionKey = null },
                        title = selected?.displayTitle(sidebar) ?: stringResource(R.string.new_topic),
                        onOpenDrawer = if (canUseDrawer) conversationDrawer::open else null,
                        conversationRenamePending = selected?.key in sidebar.pendingKeys,
                        onRenameConversation = { key, title ->
                            if (sidebar.sessions.any { it.key == key }) sidebarViewModel.rename(key, title)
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
                        transportStatus = gatewayConnection.status,
                        networkAvailable = gatewayConnection.networkAvailable,
                        onOpenConnectionSettings = {
                            // 沿用从聊天直达设置详情的返回来源，排障返回后仍保留当前会话和草稿。
                            conversationDrawer.dismissKeyboard()
                            appViewModel.openSettings(SETTINGS_SECTION_SYSTEM)
                        },
                        bottomNotice = { conversationNotice(Modifier.fillMaxWidth()) },
                    )
                }
                AppDestination.SETTINGS -> SettingsScreen(
                    onBack = appViewModel::navigateBack,
                    onLogout = { appViewModel.logout(chatViewModel) },
                    onReconnect = appViewModel::reconnect,
                    onReconfigureGateway = appViewModel::reconfigureGateway,
                    gatewayReconfigurationInProgress = gatewayReconfiguration.submitting,
                    gatewayReconfigurationError = gatewayReconfiguration.error?.let { error ->
                        gatewayConfigurationErrorMessage(error)
                    },
                    gatewayReconfigurationSuccessGeneration = gatewayReconfiguration.successGeneration,
                    connectionStatus = gatewayConnection.status.displayName(),
                    networkAvailable = gatewayConnection.networkAvailable,
                    // 展示认证与网络层实际使用的客户端入口，禁止误用服务端内部监听地址。
                    gatewayEndpoint = appViewModel.gatewayServerUrl,
                    initialSection = rootUiState.settingsSection,
                    onOpenSection = appViewModel::openSettingsSection,
                    onSectionChange = appViewModel::setSettingsSection,
                    conversationShortcuts = ConversationShortcutSettings(
                        preferences = shortcutPreferences,
                        // 设置只接收辨认候选所需的只读信息，固定键仍来自当前 Gateway 身份。
                        conversations = conversationItems.map {
                            ConversationShortcutOption(it.key, it.title, it.workspaceName, it.preview)
                        },
                        onWindowChange = { appViewModel.setShortcutWindow(authState.profileId, it) },
                        onPinnedChange = { key, pinned ->
                            appViewModel.setConversationShortcutPinned(authState.profileId, key, pinned)
                        },
                    ),
                    viewModel = settingsViewModel,
                )
            }
            // 会话目录决定入口内容；只有未读回复信号能打开预览，并按认证代次丢掉上一身份的界面状态。
            key(authState.sessionEpoch) {
                val reminderItems = conversationItems.filter { (it.unread || it.running) && it.key != selectedKey }
                ConversationEdgeReminder(
                    conversations = reminderItems,
                    shortcuts = shortcutItems,
                    selectedKey = selectedKey,
                    allowAutomaticPreview = canPreviewReplies && previewReplies,
                    visible = reminderVisible,
                    replyReminders = sidebarViewModel.replyReminders,
                    onOpen = { key ->
                        conversationDrawer.dismissKeyboard()
                        // 普通快捷项按既有会话选择恢复阅读位置；原提醒项仍定位到对应的新活动。
                        revealLatestSessionKey = key.takeIf { target -> reminderItems.any { it.key == target } }
                        appViewModel.selectSession(key)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // 连接异常仍可在全局提示。聊天中的会话和更新通知由阅读列承载，切到设置时仍能看到业务反馈。
            SnackbarHost(
                hostState = gatewaySnackbar,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(16.dp),
            )
            if (destination != AppDestination.CHAT) {
                conversationNotice(
                    Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(16.dp),
                )
            }
        }
    }
}

/**
 * 抽屉的动画与焦点都属于当前窗口。根页面通过打开、关闭和关闭后跳转来调用它，
 * 宽屏常驻会话栏沿用同一套收键盘规则。
 */
private class ConversationDrawer(
    val state: DrawerState,
    private val available: Boolean,
    private val scope: CoroutineScope,
    val dismissKeyboard: () -> Unit,
) {
    fun open() {
        dismissKeyboard()
        scope.launch { state.open() }
    }

    fun close(onClosed: () -> Unit = {}) {
        dismissKeyboard()
        if (available) {
            // 抽屉合上后才切换设置页，避免切页先移除布局锚点导致返回时抽屉仍然打开。
            scope.launch {
                state.close()
                onClosed()
            }
        } else {
            onClosed()
        }
    }
}

@Composable
private fun rememberConversationDrawer(available: Boolean): ConversationDrawer {
    // 离开窄屏聊天布局时丢弃旧锚点与展开状态，回到该布局时从关闭开始。
    val state = key(available) { rememberDrawerState(DrawerValue.Closed) }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val view = LocalView.current
    val drawer = remember(state, available, scope, focusManager, keyboard, view) {
        ConversationDrawer(state, available, scope) {
            // 抽屉与聊天共用窗口，先释放输入连接。直接请求隐藏当前窗口的 IME，
            // 避免旧输入连接在动画过程中再次打开键盘；侧栏搜索仍可自行取得焦点。
            focusManager.clearFocus()
            val window = (view.context as? android.app.Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).hide(WindowInsetsCompat.Type.ime())
            } else {
                keyboard?.hide()
            }
        }
    }
    LaunchedEffect(drawer) {
        // 遮罩点击与滑动关闭由 Material 处理。跳过初始目标值，避免初次布局误清聊天输入焦点。
        snapshotFlow { state.targetValue }.drop(1).collect { target ->
            if (target == DrawerValue.Closed) drawer.dismissKeyboard()
        }
    }
    BackHandler(enabled = available && state.isOpen) { drawer.close() }
    return drawer
}

/** 同一处绑定聊天前后台、自动出队和录音，保留 Activity 配置变化时的会话草稿。 */
@Composable
private fun ObserveChatLifecycle(chat: ChatViewModel, sessionEpoch: Long, isChatPage: Boolean) {
    val activity = LocalActivity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(activity, sessionEpoch, chat) {
        onDispose {
            // 旋转会复用 ChatViewModel，只有真正离开当前认证界面时才清理草稿与队列绑定。
            if (activity?.isChangingConfigurations != true) chat.clearChatScope()
        }
    }
    DisposableEffect(lifecycle, chat, isChatPage) {
        fun updateVisibility() {
            // 设置页与后台暂停新的自动出队，在途发送仍由队列核对回执。
            chat.setChatVisible(isChatPage && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }
        val observer = LifecycleEventObserver { _, event ->
            updateVisibility()
            // 进入后台不会卸载聊天界面，显式释放录音资源以免继续持有麦克风。
            if (event == Lifecycle.Event.ON_STOP) chat.onAppBackgrounded()
        }
        lifecycle.addObserver(observer)
        updateVisibility()
        onDispose {
            lifecycle.removeObserver(observer)
            chat.setChatVisible(false)
        }
    }
}

/** 宽窗可容纳 320dp 会话栏与独立阅读区；低矮窗口留下输入与键盘空间。 */
internal fun showsConversationPane(width: Dp, height: Dp): Boolean = supportsNanobotPanes(width.value, height.value, minimumWidthDp = 840f)

/**
 * 只有窄窗中实际存在的抽屉才参与提醒避让。宽窗仍共用外层布局，但没有抽屉内容，
 * 空锚点可报告 Open 目标值；将它计入会永久隐藏提醒。窄窗同时检查起点与目标，
 * 防止打开和收起的动画尚未结束就让提醒抢占前景。
 */
internal fun showsConversationReminder(
    destination: AppDestination,
    drawerAvailable: Boolean,
    drawerCurrent: DrawerValue,
    drawerTarget: DrawerValue,
): Boolean = destination == AppDestination.CHAT &&
    (!drawerAvailable || (drawerCurrent == DrawerValue.Closed && drawerTarget == DrawerValue.Closed))

private fun TransportStatus.displayName(): String = when (this) {
    TransportStatus.OPEN -> "Connected"
    TransportStatus.CONNECTING -> "Connecting"
    TransportStatus.RECONNECTING -> "Reconnecting"
    TransportStatus.ERROR -> "Connection error"
    TransportStatus.CLOSED -> "Disconnected"
    TransportStatus.IDLE -> "Idle"
}
