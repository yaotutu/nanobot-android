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
import androidx.compose.material.icons.automirrored.rounded.Chat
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
import androidx.compose.ui.focus.focusProperties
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
import com.nanobot.android.core.persistence.MaxPinnedConversationShortcuts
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
 * 宽屏侧栏与窄屏抽屉共用的会话导航。
 *
 * 根界面持有普通会话的搜索词，容器切换时可继续使用。归档页的搜索和键盘焦点由当前会话导航管理。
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
    shortcutPinnedKeys: List<String> = emptyList(),
    onSetShortcutPinned: ((String, Boolean) -> Unit)? = null,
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
    // 清除关键词和恢复列表合并为一个动作；系统返回从当前搜索状态走同一条路径。
    fun clearSearch() {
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
    BackHandler(enabled = paneVisible && searchVisible, onBack = ::clearSearch)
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
                // 放大镜只负责打开搜索。展开后始终可以用输入框末尾的按钮退出并恢复完整列表。
                if (!searchVisible) {
                    IconButton(onClick = {
                        searchExpanded = true
                        searchFocusRequested = true
                    }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_webui_search),
                            contentDescription = stringResource(R.string.conversation_search_hint),
                            modifier = Modifier.size(19.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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
            onSelect = onSelect,
            onTogglePinned = onTogglePinned,
            shortcutPinnedKeys = shortcutPinnedKeys,
            onSetShortcutPinned = onSetShortcutPinned,
            onRename = onRename,
            onArchive = onArchive,
            onDelete = onDelete,
            paneVisible = paneVisible,
            archivedMode = archivedMode,
            searchVisible = searchVisible,
            searchFocusRequested = searchFocusRequested,
            onSearchFocusHandled = { searchFocusRequested = false },
            onClearSearch = ::clearSearch,
            queryState = activeQuery,
            // 标题与浏览区域共用容器颜色，抽屉和常驻侧栏的边缘连续。
            containerColor = containerColor,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
    }
}

@Composable
private fun ConversationListContent(
    items: List<ConversationListItem>,
    selectedKey: String?,
    onSelect: (ConversationListItem) -> Unit,
    onTogglePinned: (String) -> Unit,
    shortcutPinnedKeys: List<String>,
    onSetShortcutPinned: ((String, Boolean) -> Unit)?,
    onRename: (ConversationListItem, String) -> Unit,
    onArchive: (String) -> Unit,
    onDelete: (ConversationListItem) -> Unit,
    modifier: Modifier,
    paneVisible: Boolean,
    archivedMode: Boolean,
    searchVisible: Boolean,
    searchFocusRequested: Boolean,
    onSearchFocusHandled: () -> Unit,
    onClearSearch: () -> Unit,
    queryState: TextFieldState,
    containerColor: Color,
) {
    val spacing = NanobotThemeDefaults.spacing
    // 管理对话框持有当前选中的条目。只有用户确认后才提交回调，关闭列表不修改会话数据。
    var renameTarget by remember { mutableStateOf<ConversationListItem?>(null) }
    var deleteTarget by remember { mutableStateOf<ConversationListItem?>(null) }

    // 搜索保留原有匹配字段；只有输入有效关键词后，结果行才把横向空间优先分给标题。
    val untitledTitle = stringResource(R.string.conversation_untitled)
    val normalizedQuery = queryState.text.toString().trim()
    val searching = normalizedQuery.isNotEmpty()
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
        // 顶栏下方就是搜索框的锚点，进出都贴着上边缘，分给列表的高度随动画连续变化。
        AnimatedVisibility(
            visible = searchVisible,
            enter = expandVertically(animationSpec = NanobotMotion.spatialFast(), expandFrom = Alignment.Top) +
                fadeIn(animationSpec = NanobotMotion.effectsFast()),
            exit = shrinkVertically(animationSpec = NanobotMotion.spatialFast(), shrinkTowards = Alignment.Top) +
                fadeOut(animationSpec = NanobotMotion.effectsFast()),
        ) {
            val focusRequester = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(searchVisible, paneVisible, searchFocusRequested) {
                // 等输入框进入组合再请求焦点。收起动画仍会保留节点，不能让退场的搜索框打开键盘。
                if (searchVisible && paneVisible && searchFocusRequested) {
                    if (focusRequester.requestFocus()) keyboard?.show()
                    onSearchFocusHandled()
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
                closeContentDescriptionWhenEmpty = stringResource(R.string.close_conversation_search),
                onClear = {
                    // 点击尾部按钮时立即收起键盘，避免等待搜索栏退场动画才恢复列表高度。
                    keyboard?.hide()
                    onClearSearch()
                },
                containerColor = searchContainerColor,
                // 关闭时立即撤销输入资格，退场中的编辑框仅用于绘制，避免残留焦点拖住键盘。
                inputModifier = Modifier.focusRequester(focusRequester).focusProperties {
                    canFocus = searchVisible && paneVisible
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.md, vertical = spacing.xxs),
            )
        }

        // 侧栏容器已经处理系统栏边距，此处仅避让 IME。空结果时保留搜索焦点，方便继续修改关键词。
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
                        searchHasNoResults = searchHasNoResults,
                        archivedMode = archivedMode,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = spacing.lg, vertical = spacing.xxl),
                    )
                }
            } else {
                // 两组行共享同一菜单，服务器侧栏置顶和本机快捷固定分别从各自的状态读取。
                val row: @Composable (ConversationListItem) -> Unit = { item ->
                    val shortcutPinned = item.key in shortcutPinnedKeys
                    ConversationRow(
                        item = item,
                        title = item.sidebarTitle ?: untitledTitle,
                        searching = searching,
                        searchDetail = conversationSearchDetail(item, normalizedQuery, item.sidebarTitle ?: untitledTitle),
                        activityLabel = item.activityTimeMs?.let { conversationTimeLabel(it, now.value) },
                        isSelected = item.key == selectedKey,
                        onClick = if (archivedMode) null else ({ onSelect(item) }),
                        onTogglePinned = { onTogglePinned(item.key) },
                        shortcutPinned = shortcutPinned,
                        canPinShortcut = shortcutPinned || shortcutPinnedKeys.size < MaxPinnedConversationShortcuts,
                        onToggleShortcut = onSetShortcutPinned?.takeUnless { archivedMode }?.let { setPinned ->
                            { setPinned(item.key, !shortcutPinned) }
                        },
                        onRename = { renameTarget = item },
                        onArchive = { onArchive(item.key) },
                        onDelete = { deleteTarget = item },
                    )
                }
                items(pinned, key = ConversationListItem::key) { row(it) }
                if (!archivedMode && pinned.isNotEmpty() && recent.isNotEmpty()) {
                    item(key = "pinned-recent-divider") {
                        NanobotRowDivider(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
                items(recent, key = ConversationListItem::key) { row(it) }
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

/** 标题已解释命中原因时无需副文案，否则只显示实际命中的工作区或消息摘要。 */
private fun conversationSearchDetail(item: ConversationListItem, query: String, title: String): String? {
    if (query.isBlank() || title.contains(query, ignoreCase = true)) return null
    val workspace = item.workspaceName?.takeIf { it.isNotBlank() && it != title }
    if (workspace?.contains(query, ignoreCase = true) == true) return workspace
    val preview = item.preview.trim().takeIf { it.isNotEmpty() && it != title }
    val match = preview?.indexOf(query, ignoreCase = true) ?: -1
    if (match >= 0 && preview != null) {
        val start = (match - 12).coerceAtLeast(0)
        val end = (start + 88).coerceAtMost(preview.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < preview.length) "…" else ""
        return prefix + preview.substring(start, end).replace('\n', ' ').replace('\r', ' ') + suffix
    }
    return null
}

@Composable
private fun ConversationRow(
    item: ConversationListItem,
    title: String,
    searching: Boolean,
    searchDetail: String?,
    activityLabel: String?,
    isSelected: Boolean,
    onClick: (() -> Unit)?,
    onTogglePinned: () -> Unit,
    shortcutPinned: Boolean,
    canPinShortcut: Boolean,
    onToggleShortcut: (() -> Unit)?,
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

    // 最小触控高度保持 48dp。长按只打开菜单，与进入会话的短按分开。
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
        Column(
            modifier = Modifier.weight(1f).padding(end = 10.dp).padding(vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 搜索中允许标题换行，便于区分共用前缀的会话；普通浏览仍保持单行。
                Text(
                    text = title,
                    modifier = Modifier.weight(1f, fill = false),
                    color = headlineColor,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSelected || item.unread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = if (searching) 2 else 1,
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
            if (searching && (searchDetail != null || activityLabel != null)) {
                // 时间与命中摘要共用次行，避免长时间文案挤掉标题中的区分词。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (searchDetail != null) {
                        Text(
                            text = searchDetail,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) headlineColor else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    activityLabel?.let { label ->
                        Text(
                            text = label,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        activityLabel?.takeUnless { searching }?.let { label ->
            // 时间统一贴右对齐，空间不足时由标题省略，时间贴着更多操作前缘，避免同列时间随标题长短跳动。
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
            actionsLabel = actionsLabel,
            onShow = openMenu.takeIf { onToggleShortcut != null },
            onTogglePinned = onTogglePinned,
            shortcutPinned = shortcutPinned,
            canPinShortcut = canPinShortcut,
            onToggleShortcut = onToggleShortcut,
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
    actionsLabel: String,
    onShow: (() -> Unit)?,
    onTogglePinned: () -> Unit,
    shortcutPinned: Boolean,
    canPinShortcut: Boolean,
    onToggleShortcut: (() -> Unit)?,
    onRename: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    val isLightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    Box {
        // 更多与长按共用菜单和锚点。固定到本机快捷名单的入口可以直接发现，点行仍进入会话。
        if (onShow != null) {
            IconButton(onClick = onShow, enabled = enabled) {
                Icon(
                    painter = painterResource(R.drawable.ic_webui_more_horizontal),
                    contentDescription = actionsLabel,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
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
            if (onToggleShortcut != null) {
                DropdownMenuItem(
                    text = {
                        Text(stringResource(if (shortcutPinned) R.string.unpin_shortcut else R.string.pin_shortcut))
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Chat,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                        )
                    },
                    enabled = enabled && canPinShortcut,
                    onClick = { onAction(onToggleShortcut) },
                )
            }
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

// 空结果沿用搜索框的清除按钮，留在搜索态时可以直接改关键词。
@Composable
private fun EmptyConversationResult(
    searchHasNoResults: Boolean,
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
                if (searchHasNoResults) R.drawable.ic_webui_search else R.drawable.ic_webui_conversation,
            ),
            contentDescription = null,
            modifier = Modifier.size(28.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
        )
        Text(
            text = stringResource(
                when {
                    searchHasNoResults -> R.string.conversation_no_results
                    archivedMode -> R.string.conversation_archive_empty
                    else -> R.string.conversation_empty
                },
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
