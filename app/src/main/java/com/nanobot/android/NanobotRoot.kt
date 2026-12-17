package com.nanobot.android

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
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import com.nanobot.android.feature.chat.ChatViewModel
import com.nanobot.android.feature.sidebar.ConversationListDrawerContent
import com.nanobot.android.feature.sidebar.sidebarItems
import com.nanobot.android.feature.sidebar.sortSidebarSessions
import com.nanobot.android.feature.sidebar.displayTitle
import com.nanobot.android.feature.settings.SETTINGS_SECTION_MODELS
import com.nanobot.android.feature.settings.SETTINGS_SECTION_SYSTEM
import com.nanobot.android.feature.settings.AppUpdateStatus
import com.nanobot.android.feature.settings.ConversationShortcutOption
import com.nanobot.android.feature.settings.ConversationShortcutSettings
import com.nanobot.android.feature.settings.SettingsScreen
import com.nanobot.android.feature.settings.SettingsViewModel
import com.nanobot.android.widget.WidgetOpenResult
import com.nanobot.android.feature.sidebar.SidebarViewModel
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
    val activity = LocalActivity.current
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

    DisposableEffect(activity, authState.sessionEpoch, chatViewModel) {
        onDispose {
            // 折叠、展开或旋转会重建 Activity，但会复用 ChatViewModel。保留同一身份的草稿和
            // 队列绑定，避免新界面拿到已清空的会话；真正离开已认证界面时仍按原流程清理。
            if (activity?.isChangingConfigurations != true) chatViewModel.clearChatScope()
        }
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
    val sortedSessions = remember(sidebar.sessions, sidebar.sidebar) {
        sortSidebarSessions(sidebar.sessions, sidebar)
    }
    val context = LocalContext.current
    LaunchedEffect(appViewModel, chatViewModel) { appViewModel.coordinateChat(chatViewModel) }
    LaunchedEffect(appViewModel, canUseDrawer) {
        appViewModel.widgetEffects.collect { result ->
            when (result) {
                WidgetOpenResult.OPEN -> if (canUseDrawer) closeDrawer() else dismissIme()
                WidgetOpenResult.UNAVAILABLE ->
                    android.widget.Toast.makeText(context, R.string.widget_unavailable, android.widget.Toast.LENGTH_SHORT).show()
                WidgetOpenResult.WAIT -> Unit
            }
        }
    }
    val selected = sortedSessions.firstOrNull {
        it.key == selectedKey && (sidebar.sidebar.view.showArchived || !it.archived)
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
                if (wideChat) dismissIme() else closeDrawer()
                revealLatestSessionKey = null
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
                        revealLatestSessionKey = revealLatestSessionKey,
                        onLatestSessionRevealed = { revealLatestSessionKey = null },
                        title = selected?.displayTitle(sidebar) ?: stringResource(R.string.new_topic),
                        onOpenDrawer = openDrawer.takeIf { canUseDrawer },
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
                            dismissIme()
                            appViewModel.openSettings(SETTINGS_SECTION_SYSTEM)
                        },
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
                        conversations = conversationItems.map { ConversationShortcutOption(it.key, it.title) },
                        onWindowChange = { appViewModel.setShortcutWindow(authState.profileId, it) },
                        onPinnedChange = { key, pinned ->
                            appViewModel.setConversationShortcutPinned(authState.profileId, key, pinned)
                        },
                    ),
                    viewModel = settingsViewModel,
                )
            }
            // 侧栏快照先到时只建立未读基线。软键盘只暂停自动预览，手动切换入口继续可用。
            key(sidebar.loaded) {
                val reminderItems = conversationItems.filter { (it.unread || it.running) && it.key != selectedKey }
                ConversationEdgeReminder(
                    conversations = reminderItems,
                    shortcuts = shortcutItems,
                    selectedKey = selectedKey,
                    allowAutomaticPreview = !WindowInsets.isImeVisible,
                    visible = showsConversationReminder(
                        destination = destination,
                        drawerAvailable = canUseDrawer,
                        drawerCurrent = drawerState.currentValue,
                        drawerTarget = drawerState.targetValue,
                    ),
                    onOpen = { key ->
                        dismissIme()
                        // 普通快捷项按既有会话选择恢复阅读位置；原提醒项仍定位到对应的新活动。
                        revealLatestSessionKey = key.takeIf { target -> reminderItems.any { it.key == target } }
                        appViewModel.selectSession(key)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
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
