package com.nanobot.android.feature.sidebar

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nanobot.android.core.designsystem.dismissImeAfterTouch
import com.nanobot.android.core.designsystem.NanobotMotion
import com.nanobot.android.core.designsystem.NanobotRowDivider
import com.nanobot.android.core.designsystem.NanobotSearchBar
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import kotlinx.coroutines.delay

/**
 * 会话列表只依赖这个轻量 UI 模型，避免聊天 feature 反向依赖 app 的 Root 状态或 Sidebar UI。
 * 标题覆盖、置顶状态等组合逻辑由 app 组合根完成后再传入页面。
 */
data class ConversationListItem(
    val key: String,
    val title: String,
    val preview: String,
    val pinned: Boolean,
    /** 归档态由客户端已有 Sidebar 快照推导，不会改变服务端数据结构。 */
    val archived: Boolean = false,
    /** Sidebar mutation 未完成时禁用管理入口，避免同一行重复提交。 */
    val pending: Boolean = false,
    /** 当前会话有 agent turn 在运行。 */
    val running: Boolean = false,
    /** 非当前会话在上次查看后完成了新活动。 */
    val unread: Boolean = false,
    /** 只传入工作区短名称，不把服务端绝对路径泄漏到列表布局中。 */
    val workspaceName: String? = null,
    /** 真正最后一条可读消息摘要（按需从会话尾部拉取），专供右侧未读卡片展示，区别于开场 `preview`。 */
    val latestReply: String? = null,
    /** 左栏只使用明确标题。空值在 UI 本地化为未命名；右侧提醒仍可使用既有展示标题。 */
    val sidebarTitle: String? = title,
    /** 最近会话活动的 Unix 毫秒时间戳，缺失时侧栏不占用时间列。 */
    val activityTimeMs: Long? = null,
)

/**
 * 兼容旧导航 destination 的独立会话页。
 *
 * 主聊天流程使用会话抽屉或常驻栏，两者都复用这里的列表内容与操作回调。
 */
@Composable
fun ConversationListScreen(
    items: List<ConversationListItem>,
    selectedKey: String?,
    onBack: () -> Unit,
    onSelect: (ConversationListItem) -> Unit,
    onNewTopic: () -> Unit,
    onTogglePinned: (String) -> Unit,
    onRename: (ConversationListItem, String) -> Unit,
    onArchive: (String) -> Unit,
    onDelete: (ConversationListItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    ConversationListContent(
        items = items,
        selectedKey = selectedKey,
        onBack = onBack,
        onSelect = onSelect,
        onNewTopic = onNewTopic,
        onTogglePinned = onTogglePinned,
        onRename = onRename,
        onArchive = onArchive,
        onDelete = onDelete,
        modifier = modifier,
        showHeader = true,
    )
}

/**
 * 左侧 Drawer 的会话列表内容。
 *
 * 复用现有 ConversationListContent，只替换容器形态；不引入第二套会话状态。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationListDrawerContent(
    items: List<ConversationListItem>,
    selectedKey: String?,
    archivedItems: List<ConversationListItem> = emptyList(),
    paneVisible: Boolean = true,
    onSelect: (ConversationListItem) -> Unit,
    onNewTopic: () -> Unit,
    onOpenSettings: () -> Unit,
    onTogglePinned: (String) -> Unit,
    onRename: (ConversationListItem, String) -> Unit,
    onArchive: (String) -> Unit,
    onDelete: (ConversationListItem) -> Unit,
    queryState: TextFieldState = rememberTextFieldState(),
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
) {
    // 归档是会话导航的子页，搜索栏默认收起以腾出垂直空间。两种列表分别保存搜索词，
    // 当状态恢复后仍携带非空搜索词时保持展开，避免用户在不知情的情况下看到被隐藏筛选后的列表。
    var archivedMode by rememberSaveable { mutableStateOf(false) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    // 键盘请求只来自本次点击，不进入可恢复状态。旋转或重新打开抽屉时，保留筛选但不抢焦点。
    var searchFocusRequested by remember { mutableStateOf(false) }
    val archiveQuery = rememberTextFieldState()
    val activeQuery = if (archivedMode) archiveQuery else queryState
    val searchVisible = searchExpanded || activeQuery.text.isNotEmpty()
    fun closeSearch() {
        activeQuery.clearText()
        searchExpanded = false
        searchFocusRequested = false
    }
    fun closeArchive() {
        searchExpanded = false
        searchFocusRequested = false
        archivedMode = false
    }
    // 归档与搜索共用系统返回键：后注册的搜索处理优先拦截，先收起搜索并清空筛选，再退出归档视图。
    BackHandler(enabled = paneVisible && archivedMode, onBack = ::closeArchive)
    BackHandler(enabled = paneVisible && searchVisible, onBack = ::closeSearch)
    Column(modifier = Modifier.fillMaxSize()) {
        // 抽屉和常驻侧栏使用同一套操作。宽窗与相邻聊天顶栏共享高度，避免两栏标题错位。
        TopAppBar(
            expandedHeight = NanobotThemeDefaults.singleLineTopBarHeight,
            title = {
                Text(
                    text = stringResource(
                        if (archivedMode) R.string.conversation_archived_title else R.string.conversation_list_title,
                    ),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            navigationIcon = {
                if (archivedMode) IconButton(onClick = ::closeArchive) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.conversation_archive_back),
                    )
                }
            },
            actions = {
                // 搜索按钮固定使用 conversation_search_hint 作为无障碍标签，避免与展开后搜索框内部的 clear_search 语义冲突。
                IconButton(
                    onClick = {
                        if (searchVisible) {
                            closeSearch()
                        } else {
                            searchExpanded = true
                            searchFocusRequested = true
                        }
                    },
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_webui_search),
                        contentDescription = stringResource(R.string.conversation_search_hint),
                        modifier = Modifier.size(19.dp),
                        tint = if (searchVisible) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (archivedMode) return@TopAppBar
                // 归档入口在列表为空时也可打开，顶栏不使用数量提示强调归档状态。
                IconButton(
                    onClick = {
                        searchExpanded = false
                        searchFocusRequested = false
                        archivedMode = true
                    },
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_webui_archive),
                        contentDescription = stringResource(R.string.conversation_archived_title),
                        modifier = Modifier.size(19.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        painter = painterResource(R.drawable.ic_webui_settings),
                        contentDescription = stringResource(R.string.system_settings),
                        modifier = Modifier.size(19.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // 新建会话采用清透中性容器底的 WebUI Compose 细线图标并置于最右锚点，保持“大面积中性、小面积点睛”。
                FilledTonalIconButton(
                    onClick = onNewTopic,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_webui_compose),
                        contentDescription = stringResource(R.string.conversation_new_topic),
                        modifier = Modifier.size(19.dp),
                    )
                }
            },
            // 保持标题和列表同色，调用方按双栏或抽屉选择容器角色。
            colors = TopAppBarDefaults.topAppBarColors(containerColor = containerColor),
            // ModalDrawerSheet 已经负责系统栏 inset；清除 TopAppBar 的重复 inset，避免标题栏
            // 在不同设备上出现额外的顶部空白，同时保留 Material 3 的标准排版和触控目标。
            windowInsets = WindowInsets(0, 0, 0, 0),
        )

        ConversationListContent(
            items = if (archivedMode) archivedItems else items,
            selectedKey = selectedKey,
            onBack = {},
            onSelect = onSelect,
            onNewTopic = onNewTopic,
            onTogglePinned = onTogglePinned,
            onRename = onRename,
            onArchive = onArchive,
            onDelete = onDelete,
            showHeader = false,
            paneVisible = paneVisible,
            archivedMode = archivedMode,
            searchVisible = searchVisible,
            searchFocusRequested = searchFocusRequested,
            onSearchFocusHandled = { searchFocusRequested = false },
            queryState = activeQuery,
            // 导航容器从标题贯穿到列表底部，独立会话页仍沿用自己的页面背景。
            containerColor = containerColor,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConversationListContent(
    items: List<ConversationListItem>,
    selectedKey: String?,
    onBack: () -> Unit,
    onSelect: (ConversationListItem) -> Unit,
    onNewTopic: () -> Unit,
    onTogglePinned: (String) -> Unit,
    onRename: (ConversationListItem, String) -> Unit,
    onArchive: (String) -> Unit,
    onDelete: (ConversationListItem) -> Unit,
    modifier: Modifier = Modifier,
    showHeader: Boolean,
    paneVisible: Boolean = true,
    archivedMode: Boolean = false,
    searchVisible: Boolean = false,
    searchFocusRequested: Boolean = false,
    onSearchFocusHandled: () -> Unit = {},
    queryState: TextFieldState = rememberTextFieldState(),
    containerColor: Color = MaterialTheme.colorScheme.background,
) {
    val query = queryState.text.toString()
    // 独立会话页自带 TopAppBar，在本地维护搜索展开状态；抽屉/常驻栏则由外层顶栏状态控制。
    var standaloneSearchExpanded by rememberSaveable { mutableStateOf(false) }
    var standaloneSearchFocusRequested by remember { mutableStateOf(false) }
    val focusRequested = if (showHeader) standaloneSearchFocusRequested else searchFocusRequested
    val spacing = NanobotThemeDefaults.spacing
    val effectiveSearchVisible = if (showHeader) {
        standaloneSearchExpanded || query.isNotEmpty()
    } else {
        searchVisible
    }
    // 输入仅属于当前 UI 实例；关闭 Sheet 后不会写入业务状态，也不会改变会话选择。
    var renameTarget by remember { mutableStateOf<ConversationListItem?>(null) }
    var deleteTarget by remember { mutableStateOf<ConversationListItem?>(null) }

    // 搜索仍匹配原有摘要与工作区，结果行与普通行使用同一种标题与时间布局。
    val untitledTitle = stringResource(R.string.conversation_untitled)
    val normalizedQuery = query.trim()
    val filtered = items.filter { item ->
        normalizedQuery.isBlank() ||
            item.title.contains(normalizedQuery, ignoreCase = true) ||
            (item.sidebarTitle ?: untitledTitle).contains(normalizedQuery, ignoreCase = true) ||
            item.preview.contains(normalizedQuery, ignoreCase = true) ||
            item.workspaceName.orEmpty().contains(normalizedQuery, ignoreCase = true) ||
            item.key.contains(normalizedQuery, ignoreCase = true)
    }
    val searchHasNoResults = normalizedQuery.isNotBlank() && filtered.isEmpty()
    val pinned = filtered.filter(ConversationListItem::pinned)
    val recent = filtered.filterNot(ConversationListItem::pinned)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val hasTimestamps = items.any { it.activityTimeMs != null }
    // 全部行共享时钟。抽屉关闭、后台或没有时间数据时暂停，恢复可见就立即刷新。
    val now = produceState(System.currentTimeMillis(), lifecycle, paneVisible, hasTimestamps) {
        if (paneVisible && hasTimestamps) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    value = System.currentTimeMillis()
                    delay(30_000L)
                }
            }
        }
    }

    Column(
        modifier = modifier.background(containerColor),
    ) {
        if (showHeader) {
            // 独立页由标准顶栏消费系统栏 inset，标题高度仍跟随其他主要页面和系统字号。
            TopAppBar(
                expandedHeight = NanobotThemeDefaults.singleLineTopBarHeight,
                title = {
                    Text(
                        text = stringResource(R.string.conversation_list_title),
                        modifier = Modifier.semantics { heading() },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.conversation_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (effectiveSearchVisible) {
                                queryState.clearText()
                                standaloneSearchExpanded = false
                                standaloneSearchFocusRequested = false
                            } else {
                                standaloneSearchExpanded = true
                                standaloneSearchFocusRequested = true
                            }
                        },
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_webui_search),
                            contentDescription = stringResource(R.string.conversation_search_hint),
                            modifier = Modifier.size(19.dp),
                            tint = if (effectiveSearchVisible) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    IconButton(onClick = onNewTopic) {
                        Icon(
                            painter = painterResource(R.drawable.ic_webui_compose),
                            contentDescription = stringResource(R.string.conversation_new_topic),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                },
            )
        }

        // 搜索栏改为按需从顶栏下方展开/收起，默认不占用列表首屏空间。
        AnimatedVisibility(
            visible = effectiveSearchVisible,
            enter = expandVertically(animationSpec = NanobotMotion.spatialFast()) +
                fadeIn(animationSpec = NanobotMotion.effectsFast()),
            exit = shrinkVertically(animationSpec = NanobotMotion.spatialFast()) +
                fadeOut(animationSpec = NanobotMotion.effectsFast()),
        ) {
            val focusRequester = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(effectiveSearchVisible, paneVisible, focusRequested) {
                // 等输入框进入组合再请求焦点。收起动画仍会保留节点，不能让退场的搜索框打开键盘。
                if (effectiveSearchVisible && paneVisible && focusRequested) {
                    if (focusRequester.requestFocus()) keyboard?.show()
                    if (showHeader) standaloneSearchFocusRequested = false else onSearchFocusHandled()
                }
            }
            // 浅色下让搜索栏使用纯白 surfaceContainerLowest 浮在侧栏底色上；深色下使用高亮容器保持可见边界。
            val isLightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
            val searchContainerColor = if (isLightSurface) {
                MaterialTheme.colorScheme.surfaceContainerLowest
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            }
            NanobotSearchBar(
                state = queryState,
                placeholder = stringResource(R.string.conversation_search_hint),
                clearContentDescription = stringResource(R.string.clear_search),
                containerColor = searchContainerColor,
                inputModifier = Modifier.focusRequester(focusRequester),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.md, vertical = spacing.xxs),
            )
        }

        // 侧栏容器已经处理系统栏边距，此处仅避让 IME。搜索空态里的清除按钮属于编辑操作，
        // 不走浏览列表“松手时收键盘”的手势，否则清空后还要再点一次输入框才能继续。
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .imePadding()
                .then(if (searchHasNoResults) Modifier else Modifier.dismissImeAfterTouch()),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            if (filtered.isEmpty()) {
                item {
                    EmptyConversationResult(
                        onClearSearch = if (searchHasNoResults) queryState::clearText else null,
                        archivedMode = archivedMode,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.lg, vertical = spacing.xxl),
                    )
                }
            } else {
                if (pinned.isNotEmpty()) {
                    // 置顶通过排序和已有分隔线识别，行内保留标题空间。
                    items(pinned, key = ConversationListItem::key) { item ->
                        ConversationRow(
                            item = item,
                            title = item.sidebarTitle ?: untitledTitle,
                            activityLabel = item.activityTimeMs?.let { conversationTimeLabel(it, now.value) },
                            isSelected = item.key == selectedKey,
                            onClick = if (archivedMode) null else ({ onSelect(item) }),
                            onTogglePinned = { onTogglePinned(item.key) },
                            onRename = { renameTarget = item },
                            onArchive = { onArchive(item.key) },
                            onDelete = { deleteTarget = item },
                        )
                    }
                }
                if (recent.isNotEmpty()) {
                    // 顶栏已展示“会话”标题，不再重复渲染“最近会话”分组头；分隔线水平边距对齐 12dp 圆角列表行。
                    if (!archivedMode && pinned.isNotEmpty()) {
                        item(key = "pinned-recent-divider") {
                            NanobotRowDivider(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                        }
                    }
                    items(recent, key = ConversationListItem::key) { item ->
                        ConversationRow(
                            item = item,
                            title = item.sidebarTitle ?: untitledTitle,
                            activityLabel = item.activityTimeMs?.let { conversationTimeLabel(it, now.value) },
                            isSelected = item.key == selectedKey,
                            onClick = if (archivedMode) null else ({ onSelect(item) }),
                            onTogglePinned = { onTogglePinned(item.key) },
                            onRename = { renameTarget = item },
                            onArchive = { onArchive(item.key) },
                            onDelete = { deleteTarget = item },
                        )
                    }
                }
            }
        }
    }

    renameTarget?.let { item ->
        RenameConversationDialog(
            // 未命名会话打开改名时留空，避免误把占位文案或消息摘要提交为标题。
            initial = item.sidebarTitle.orEmpty(),
            onDismiss = { renameTarget = null },
            onConfirm = { title ->
                renameTarget = null
                onRename(item, title)
            },
        )
    }
    deleteTarget?.let { item ->
        DeleteConversationDialog(
            title = item.sidebarTitle ?: untitledTitle,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                onDelete(item)
            },
        )
    }
}

@Composable
private fun ConversationRow(
    item: ConversationListItem,
    title: String,
    activityLabel: String?,
    isSelected: Boolean,
    onClick: (() -> Unit)?,
    onTogglePinned: () -> Unit,
    onRename: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var deferredMenuAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    LaunchedEffect(menuOpen, deferredMenuAction) {
        val action = deferredMenuAction ?: return@LaunchedEffect
        if (menuOpen) return@LaunchedEffect
        // 该 Effect 只会在 menuOpen=false 已经完成重组后启动；此时 Popup 已从当前 composition
        // 退出，再移动 LazyColumn 中的 item 不会留下继续拦截触摸事件的旧窗口层。
        deferredMenuAction = null
        action()
    }

    val containerColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            Color.Transparent
        },
        animationSpec = NanobotMotion.effectsFast(),
        label = "conversation-row-container",
    )
    val headlineColor = if (isSelected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    // 置顶与未读同时存在时都由整行播报，图钉与圆点无需单独获取焦点。
    val rowStatus = listOfNotNull(
        if (item.pinned) stringResource(R.string.conversation_pinned) else null,
        if (item.unread) stringResource(R.string.conversation_unread) else null,
    ).joinToString()
    val actionsLabel = stringResource(R.string.topic_actions)
    val openMenu = { menuOpen = true }
    val spacing = NanobotThemeDefaults.spacing

    // 标题占满单行，最小触控高度保持 48dp。长按只打开菜单，与进入会话的短按分开。
    // 归档行的短按也打开管理菜单，只有明确执行恢复后才可打开会话。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.xs, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(containerColor)
            .semantics {
                if (onClick != null) selected = isSelected
                if (rowStatus.isNotEmpty()) stateDescription = rowStatus
            }
            .combinedClickable(
                enabled = onClick != null || !item.pending,
                onClickLabel = actionsLabel.takeIf { onClick == null },
                onLongClickLabel = actionsLabel.takeUnless { item.pending },
                onLongClick = openMenu.takeUnless { item.pending },
                onClick = onClick ?: openMenu,
            )
            .heightIn(min = 48.dp)
            .padding(end = spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 在行首原有留白里放未读点。同一会话标成已读后标题不横移，时间列也不受影响。
        Box(Modifier.width(spacing.sm), contentAlignment = Alignment.Center) {
            if (item.unread) {
                Box(Modifier.size(6.dp).background(NanobotThemeDefaults.brandAccent, CircleShape))
            }
        }
        Row(
            modifier = Modifier.weight(1f).padding(end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 标题只占自身所需宽度，图钉紧跟文字；空间不足时优先缩短标题，保留图钉和时间。
            Text(
                text = title,
                modifier = Modifier.weight(1f, fill = false).padding(vertical = 8.dp),
                color = headlineColor,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected || item.unread) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.pinned) {
                Icon(
                    painter = painterResource(R.drawable.ic_webui_pin),
                    contentDescription = null,
                    modifier = Modifier.padding(start = 6.dp).size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        activityLabel?.let { label ->
            // 时间统一贴右对齐，空间不足时由标题省略。管理操作由整行长按提供，不占用时间右侧宽度。
            Text(
                text = label,
                modifier = Modifier.padding(end = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false,
            )
        }
        ConversationActionsMenu(
            item = item,
            expanded = menuOpen,
            enabled = !item.pending,
            onDismiss = { menuOpen = false },
            onAction = { action ->
                // 先关闭 Popup，再执行可能把当前行移出列表或移入置顶区的动作。
                deferredMenuAction = action
                menuOpen = false
            },
            onTogglePinned = onTogglePinned,
            onRename = onRename,
            onArchive = onArchive,
            onDelete = onDelete,
        )
    }
}

@Composable
private fun ConversationActionsMenu(
    item: ConversationListItem,
    expanded: Boolean,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onAction: (() -> Unit) -> Unit,
    onTogglePinned: () -> Unit,
    onRename: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    val isLightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    // 零宽锚点只确定长按菜单的弹出位置，释放此前为更多按钮预留的宽度。
    Box {
        // 弹出菜单使用接近 WebUI 的 14dp 轻圆角与洁净浮层表面色，并与内置细线动作图标统一质感。
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(14.dp),
            containerColor = if (isLightSurface) {
                MaterialTheme.colorScheme.surfaceContainerLowest
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
        ) {
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (item.pinned) R.string.unpin else R.string.pin,
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(
                            if (item.pinned) R.drawable.ic_webui_pin_off else R.drawable.ic_webui_pin,
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                    )
                },
                enabled = enabled,
                onClick = { onAction(onTogglePinned) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.rename)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_webui_edit),
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                    )
                },
                enabled = enabled,
                onClick = { onAction(onRename) },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (item.archived) R.string.conversation_unarchive else R.string.archive,
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(
                            if (item.archived) R.drawable.ic_webui_archive_restore else R.drawable.ic_webui_archive,
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                    )
                },
                enabled = enabled,
                onClick = { onAction(onArchive) },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_webui_trash),
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                enabled = enabled,
                onClick = { onAction(onDelete) },
            )
        }
    }
}

@Composable
private fun RenameConversationDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename_topic)) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value.trim()) },
                enabled = value.isNotBlank(),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun DeleteConversationDialog(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_topic)) },
        text = {
            Text(stringResource(R.string.delete_topic_confirmation, title))
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun EmptyConversationResult(
    onClearSearch: (() -> Unit)?,
    archivedMode: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painter = painterResource(
                if (onClearSearch != null) R.drawable.ic_webui_search else R.drawable.ic_webui_conversation,
            ),
            contentDescription = null,
            modifier = Modifier.size(28.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
        )
        Text(
            text = stringResource(
                when {
                    onClearSearch != null -> R.string.conversation_no_results
                    archivedMode -> R.string.conversation_archive_empty
                    else -> R.string.conversation_empty
                },
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        // 结果为空时就地恢复当前列表，归档筛选不会顺带清除普通会话的搜索词。
        if (onClearSearch != null) {
            TextButton(onClick = onClearSearch) {
                Text(stringResource(R.string.clear_search))
            }
        }
    }
}
