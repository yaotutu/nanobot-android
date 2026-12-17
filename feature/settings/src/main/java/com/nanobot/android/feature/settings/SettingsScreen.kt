package com.nanobot.android.feature.settings

import com.nanobot.android.core.designsystem.supportsNanobotPanes
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nanobot.android.core.designsystem.NanobotThemeDefaults

/** 保留旧 Overview wire value，确保已保存的 Root 状态升级后仍能恢复到新的 Settings Home。 */
const val SETTINGS_SECTION_OVERVIEW = "Overview"
const val SETTINGS_SECTION_MODELS = "Models"
internal const val SETTINGS_SECTION_APPEARANCE = "Appearance"
internal const val SETTINGS_SECTION_IMAGE = "Image"
internal const val SETTINGS_SECTION_VOICE = "Voice"
internal const val SETTINGS_SECTION_WEB = "Web"
const val SETTINGS_SECTION_SYSTEM = "System"
const val SETTINGS_SECTION_CONVERSATION_SHORTCUTS = "ConversationShortcuts"
internal const val SETTINGS_SECTION_SECURITY = "Security"

/** Settings 内部详情白名单；独立 Apps、Skills 等页面仍由 app 组合根负责。 */
internal val settingsSections =
    setOf(
        SETTINGS_SECTION_OVERVIEW,
        SETTINGS_SECTION_APPEARANCE,
        SETTINGS_SECTION_CONVERSATION_SHORTCUTS,
        SETTINGS_SECTION_MODELS,
        SETTINGS_SECTION_IMAGE,
        SETTINGS_SECTION_VOICE,
        SETTINGS_SECTION_WEB,
        SETTINGS_SECTION_SYSTEM,
        SETTINGS_SECTION_SECURITY,
    )

/**
 * Gateway 当前接受的图片宽高比和尺寸枚举。
 *
 * 这些值属于 ImageGenerationPage 的接口边界而不是首页导航状态；统一设置页重构只移动入口，
 * 不能删除原有表单依赖的合法值集合，否则已保存值将无法继续编辑。
 */
internal val IMAGE_ASPECT_RATIOS = listOf("1:1", "3:4", "9:16", "4:3", "16:9", "3:2", "2:3", "21:9")
internal val IMAGE_SIZES = listOf("1K", "2K", "4K", "1024x1024", "1536x1024", "1024x1536")

internal fun SettingsUiState.restartPendingFor(vararg sections: String): Boolean {
    val settings = payload ?: return false
    if (!settings.requiresRestart) return false
    val required = settings.restartRequiredSections.orEmpty().map(String::lowercase)
    return required.isEmpty() || sections.any { it.lowercase() in required }
}

/**
 * Settings 统一控制中心。
 *
 * Settings feature 只渲染首页和自身拥有的配置页面；Apps、Skills、Automations 等兄弟
 * feature 通过事件交给 app 组合根打开，避免形成 feature 之间的反向依赖。
 */
@Composable
fun SettingsScreen(
    onBack: (skipSettingsOverview: Boolean) -> Unit,
    onLogout: () -> Unit = {},
    onReconnect: () -> Unit = {},
    onReconfigureGateway: (serverUrl: String, bootstrapSecret: String) -> Unit = { _, _ -> },
    gatewayReconfigurationInProgress: Boolean = false,
    gatewayReconfigurationError: String? = null,
    gatewayReconfigurationSuccessGeneration: Long = 0L,
    connectionStatus: String = "Unknown",
    networkAvailable: Boolean = true,
    gatewayEndpoint: String = "",
    initialSection: String = SETTINGS_SECTION_OVERVIEW,
    onOpenSection: (String) -> Unit = {},
    onSectionChange: (String) -> Unit = {},
    conversationShortcuts: ConversationShortcutSettings? = null,
    refreshKey: Long = 0L,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    val appUpdateDialogVisible by viewModel.appUpdateDialogVisible.collectAsStateWithLifecycle()
    val section = initialSection.takeIf(settingsSections::contains) ?: SETTINGS_SECTION_OVERVIEW
    val listState = rememberLazyListState()
    val navigationState = rememberLazyListState()
    // 详情切换时重置会话筛选；旋转等窗口变化仍可继续当前编辑。
    var shortcutQuery by rememberSaveable(section) { mutableStateOf("") }
    // 分类与详情共用页面边距；切换显示密度时一起收缩，详情标题与分组边缘保持对齐。
    val spacing = NanobotThemeDefaults.spacing
    // 按可用宽度选择布局，保证左边能扫描入口，右边仍能排下完整表单。
    // 宽窗进入设置即展示连接详情，窄窗仍以原有首页为默认入口。
    val configuration = LocalConfiguration.current
    val width = configuration.screenWidthDp.dp
    val fontScale = LocalDensity.current.fontScale
    val twoPane = showsSettingsPanes(width.value, fontScale, configuration.screenHeightDp.toFloat())
    // 系统返回和标题栏遵循同一布局语义；窗口变窄时，仍可按原导航状态返回分类列表。
    val navigateBack = { onBack(twoPane) }
    BackHandler(onBack = navigateBack)
    val detailSection = if (twoPane && section == SETTINGS_SECTION_OVERVIEW) SETTINGS_SECTION_SYSTEM else section

    val installPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        // 系统设置页没有可靠的 resultCode；返回后必须重新查询 PackageManager 的真实授权状态。
        viewModel.onInstallPermissionReturned()
    }
    val packageInstallerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        // 安装器返回可能是完成、失败或用户取消，不能在客户端把 resultCode 当成安装成功凭据。
        viewModel.onPackageInstallerReturned()
    }

    LaunchedEffect(refreshKey) {
        viewModel.refresh()
        viewModel.autoCheckAppUpdate()
    }
    LaunchedEffect(detailSection) {
        // Settings 首页和详情页复用同一个 LazyColumn。若不在 section 切换时重置位置，
        // 从已滚动到底部的首页进入详情页会继承旧 offset，首个分组甚至会被 TopAppBar 遮住。
        // 使用列表原生状态回到顶部，避免为每个页面额外维护一套滚动容器或自定义导航壳。
        listState.scrollToItem(0)
    }
    LaunchedEffect(viewModel) {
        viewModel.appUpdateEffects.collect { effect ->
            when (effect) {
                is AppUpdateEffect.RequestInstallPermission -> installPermissionLauncher.launch(effect.intent)
                is AppUpdateEffect.LaunchPackageInstaller -> packageInstallerLauncher.launch(effect.intent)
            }
        }
    }

    val home: @Composable () -> Unit = {
        SettingsHomePage(
            connectionStatus = connectionStatus,
            networkAvailable = networkAvailable,
            gatewayEndpoint = gatewayEndpoint,
            onReconnect = onReconnect,
            onManageGateway = {
                if (detailSection != SETTINGS_SECTION_SYSTEM) onOpenSection(SETTINGS_SECTION_SYSTEM)
            },
            onOpenAppearance = {
                if (detailSection != SETTINGS_SECTION_APPEARANCE) onOpenSection(SETTINGS_SECTION_APPEARANCE)
            },
            onOpenConversationShortcuts = conversationShortcuts?.let {
                { onOpenSection(SETTINGS_SECTION_CONVERSATION_SHORTCUTS) }
            },
            appUpdateState = appUpdateState,
            onOpenAppUpdate = viewModel::openAppUpdate,
            onLogout = onLogout,
            selectedSection = detailSection.takeIf { twoPane },
        )
    }

    // 设置只使用主画布与分组两级中性表面，宽屏分类选中态复用分组底色。
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                SettingsHeader(
                    title = localizedSettingsSectionTitle(if (twoPane) SETTINGS_SECTION_OVERVIEW else section),
                    onBack = navigateBack,
                    modifier = Modifier.widthIn(max = if (twoPane) 1040.dp else SETTINGS_COLUMN_MAX_WIDTH),
                )
            }
        },
    ) { scaffoldPadding ->
        // 左栏与详情各自滚动。Scaffold 默认 contentWindowInsets 不含 IME，先消费系统栏间距再加 imePadding，
        // 避免底部导航栏与软键盘产生双倍留白，并让表单在弹键盘时收缩到键盘上方可完整滚动。
        Box(
            Modifier
                .fillMaxSize()
                .padding(scaffoldPadding)
                .consumeWindowInsets(scaffoldPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Row(
                modifier = Modifier.widthIn(max = 1040.dp).fillMaxSize(),
                horizontalArrangement = if (twoPane) Arrangement.spacedBy(spacing.md) else Arrangement.Start,
            ) {
                if (twoPane) {
                    // 左栏直接落在主画布上，以和会话侧栏一致的 12dp 圆角高亮当前页面；
                    // 右侧详情以大圆角分组卡片组织表单，移除生硬的垂直分隔线。
                    LazyColumn(
                        state = navigationState,
                        modifier = Modifier.width(
                            (width / 3).coerceAtMost(296.dp)
                                .coerceAtLeast(settingsNavigationMinWidth(fontScale).dp)
                                .coerceAtMost(width - SETTINGS_DETAIL_MIN_WIDTH.dp),
                        ).fillMaxHeight(),
                        contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.sm),
                    ) {
                        item { home() }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    // 模型页拥有可无限增长的 Provider 目录，复用当前详情列表的视口和滚动状态。
                    val modelItems = if (detailSection == SETTINGS_SECTION_MODELS) {
                        modelSettingsContent(state, viewModel, appearance.showBrandLogos)
                    } else {
                        null
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.widthIn(max = SETTINGS_COLUMN_MAX_WIDTH).fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = spacing.md,
                            end = spacing.md,
                            top = spacing.sm,
                            bottom = spacing.xl,
                        ),
                    ) {
                        if (twoPane) {
                            item {
                                Text(
                                    text = localizedSettingsSectionTitle(detailSection),
                                    style = MaterialTheme.typography.headlineMedium,
                                    modifier = Modifier.padding(bottom = spacing.md).semantics { heading() },
                                )
                            }
                        }
                        if (modelItems != null) {
                            modelItems()
                        } else if (detailSection == SETTINGS_SECTION_CONVERSATION_SHORTCUTS && conversationShortcuts != null) {
                            conversationShortcutSettings(conversationShortcuts, shortcutQuery) { shortcutQuery = it }
                        } else item(key = detailSection) {
                            when (detailSection) {
                                SETTINGS_SECTION_OVERVIEW -> home()
                                SETTINGS_SECTION_APPEARANCE -> AppearancePage(appearance, viewModel)
                                SETTINGS_SECTION_IMAGE ->
                                    ImageGenerationPage(
                                        state = state,
                                        showBrandLogos = appearance.showBrandLogos,
                                        onOpenProviders = { onSectionChange(SETTINGS_SECTION_MODELS) },
                                        onSave = viewModel::updateImage,
                                    )
                                SETTINGS_SECTION_VOICE ->
                                    TranscriptionPage(
                                        state = state,
                                        showBrandLogos = appearance.showBrandLogos,
                                        onOpenProviders = { onSectionChange(SETTINGS_SECTION_MODELS) },
                                        onSave = viewModel::updateTranscription,
                                    )
                                SETTINGS_SECTION_WEB ->
                                    WebSearchPage(
                                        state = state,
                                        showBrandLogos = appearance.showBrandLogos,
                                        onSave = viewModel::updateWebSearch,
                                    )
                                SETTINGS_SECTION_SYSTEM -> SystemPage(
                                    state = state,
                                    viewModel = viewModel,
                                    connectionStatus = connectionStatus,
                                    networkAvailable = networkAvailable,
                                    gatewayEndpoint = gatewayEndpoint,
                                    onReconnect = onReconnect,
                                    onReconfigureGateway = onReconfigureGateway,
                                    reconfigurationInProgress = gatewayReconfigurationInProgress,
                                    reconfigurationError = gatewayReconfigurationError,
                                    reconfigurationSuccessGeneration = gatewayReconfigurationSuccessGeneration,
                                )
                                SETTINGS_SECTION_SECURITY -> SecurityPage(state, viewModel)
                            }
                        }
                    }
                }
            }
        }
    }

    if (appUpdateDialogVisible) {
        AppUpdateDialog(
            state = appUpdateState,
            onDismiss = viewModel::dismissAppUpdateDialog,
            onCheck = viewModel::checkAppUpdate,
            onDownload = viewModel::downloadAppUpdate,
            onReceiveDevUpdatesChange = viewModel::setReceiveDevUpdates,
            onGitHubTokenChange = { viewModel.setGitHubUpdateToken(it) },
            onInstall = viewModel::installAppUpdate,
            onRetry = viewModel::retryAppUpdate,
        )
    }
}

/** 表单至少保留 440dp，放大字体时为分类标题额外留宽，再决定是否分栏。 */
internal fun showsSettingsPanes(widthDp: Float, fontScale: Float, heightDp: Float): Boolean =
    supportsNanobotPanes(widthDp, heightDp, SETTINGS_DETAIL_MIN_WIDTH + settingsNavigationMinWidth(fontScale))

private const val SETTINGS_DETAIL_MIN_WIDTH = 440f
private fun settingsNavigationMinWidth(fontScale: Float): Float = 200f * fontScale.coerceAtLeast(1f)

// 详情表单最大阅读宽度放宽到 640dp，为“左信息 + 右操作”单行布局留足横向空间。
private val SETTINGS_COLUMN_MAX_WIDTH = 640.dp

/** 使用 Material 3 TopAppBar 统一承载标题、返回语义和系统栏 inset。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsHeader(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    TopAppBar(
        modifier = modifier,
        // 同级页面沿用聊天和会话栏的顶栏高度。长译文只缩短可见标题，返回动作始终可达。
        expandedHeight = NanobotThemeDefaults.singleLineTopBarHeight,
        title = {
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        // 标题栏与设置主画布共用底色，滚动时只切换到分组使用的中性色。
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.settings_back),
                )
            }
        },
    )
}

/**
 * 将稳定的内部 section wire value 映射为字符串资源 ID。
 *
 * section 常量继续使用稳定英文值，避免破坏 SavedStateHandle 恢复和 app 组合根导航；映射函数只返回
 * 资源 ID，让 Compose 展示边界根据当前 Locale 读取文案。这样既保留纯函数可测试性，也避免同时维护
 * “英文标题表”和“资源标题表”两套容易漂移的实现。
 */
internal fun settingsSectionTitleResource(section: String): Int =
    when (section) {
        SETTINGS_SECTION_OVERVIEW -> R.string.settings_title
        SETTINGS_SECTION_APPEARANCE -> R.string.settings_appearance
        SETTINGS_SECTION_CONVERSATION_SHORTCUTS -> R.string.settings_conversation_shortcuts
        SETTINGS_SECTION_MODELS -> R.string.settings_models_providers
        SETTINGS_SECTION_IMAGE -> R.string.settings_image_generation
        SETTINGS_SECTION_VOICE -> R.string.settings_voice
        SETTINGS_SECTION_WEB -> R.string.settings_web_search
        SETTINGS_SECTION_SYSTEM -> R.string.settings_gateway_system
        SETTINGS_SECTION_SECURITY -> R.string.settings_app_safety
        else -> R.string.settings_title
    }

/** 在 Compose 边界读取当前 Locale 的标题；切换应用语言后会随重组立即刷新。 */
@Composable
private fun localizedSettingsSectionTitle(section: String): String =
    stringResource(settingsSectionTitleResource(section))
