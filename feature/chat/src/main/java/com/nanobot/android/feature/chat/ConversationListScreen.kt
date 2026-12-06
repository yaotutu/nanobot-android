package com.nanobot.android.feature.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotMotion
import com.nanobot.android.core.designsystem.NanobotRowDivider
import com.nanobot.android.core.designsystem.NanobotSectionHeader
import com.nanobot.android.core.designsystem.NanobotSearchBar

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
    /** Sidebar mutation 未完成时禁用管理入口并显示进度，避免同一行重复提交。 */
    val pending: Boolean = false,
    /** 当前会话有 agent turn 在运行。 */
    val running: Boolean = false,
    /** 非当前会话在上次查看后完成了新活动。 */
    val unread: Boolean = false,
    /** 只传入工作区短名称，不把服务端绝对路径泄漏到列表布局中。 */
    val workspaceName: String? = null,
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
    val archiveQuery = rememberTextFieldState()
    val activeQuery = if (archivedMode) archiveQuery else queryState
    val searchVisible = searchExpanded || activeQuery.text.isNotEmpty()
    fun closeSearch() {
        activeQuery.clearText()
        searchExpanded = false
    }
    fun closeArchive() {
        searchExpanded = false
        archivedMode = false
    }
    // 归档与搜索共用系统返回键：后注册的搜索处理优先拦截，先收起搜索并清空筛选，再退出归档视图。
    BackHandler(enabled = paneVisible && archivedMode, onBack = ::closeArchive)
    BackHandler(enabled = paneVisible && searchVisible, onBack = ::closeSearch)
    Column(modifier = Modifier.fillMaxSize()) {
        // Drawer 不是 BottomSheet，不能依赖聊天页底部已经移除的会话入口。
        // 会话抽屉和宽屏会话栏共用标题栏，将低频的搜索、归档与设置以及高优先级新建收敛到同一行。
        TopAppBar(
            title = {
                Text(
                    text = stringResource(
                        if (archivedMode) R.string.conversation_archived_title else R.string.conversation_list_title,
                    ),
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
                        if (searchVisible) closeSearch() else searchExpanded = true
                    },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = stringResource(R.string.conversation_search_hint),
                        tint = if (searchVisible) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (archivedMode) return@TopAppBar
                // 归档图标仅在存在已归档会话时显示数字徽标，零归档时保持顶栏清爽不抢视觉重心。
                IconButton(
                    onClick = {
                        searchExpanded = false
                        archivedMode = true
                    },
                ) {
                    BadgedBox(
                        badge = {
                            if (archivedItems.isNotEmpty()) {
                                Badge {
                                    Text(
                                        text = if (archivedItems.size > 99) "99+" else archivedItems.size.toString(),
                                    )
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Archive,
                            contentDescription = stringResource(R.string.conversation_archived_title),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = stringResource(R.string.system_settings),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // 新建会话收敛为带主色容器底的加号图标按钮并置于最右锚点，与左侧低频工具图标形成清晰主次区分。
                FilledTonalIconButton(
                    onClick = onNewTopic,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.conversation_new_topic),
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
            archivedMode = archivedMode,
            searchVisible = searchVisible,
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
    archivedMode: Boolean = false,
    searchVisible: Boolean = false,
    queryState: TextFieldState = rememberTextFieldState(),
    containerColor: Color = MaterialTheme.colorScheme.background,
) {
    val query = queryState.text.toString()
    // 独立会话页自带 TopAppBar，在本地维护搜索展开状态；抽屉/常驻栏则由外层顶栏状态控制。
    var standaloneSearchExpanded by rememberSaveable { mutableStateOf(false) }
    val effectiveSearchVisible = if (showHeader) {
        standaloneSearchExpanded || query.isNotEmpty()
    } else {
        searchVisible
    }
    // 输入仅属于当前 UI 实例；关闭 Sheet 后不会写入业务状态，也不会改变会话选择。
    var renameTarget by remember { mutableStateOf<ConversationListItem?>(null) }
    var deleteTarget by remember { mutableStateOf<ConversationListItem?>(null) }

    val normalizedQuery = query.trim()
    val filtered = items.filter { item ->
        normalizedQuery.isBlank() ||
            item.title.contains(normalizedQuery, ignoreCase = true) ||
            item.preview.contains(normalizedQuery, ignoreCase = true) ||
            item.workspaceName.orEmpty().contains(normalizedQuery, ignoreCase = true) ||
            item.key.contains(normalizedQuery, ignoreCase = true)
    }
    val pinned = filtered.filter(ConversationListItem::pinned)
    val recent = filtered.filterNot(ConversationListItem::pinned)

    Column(
        modifier = modifier.background(containerColor),
    ) {
        if (showHeader) {
            // 使用标准 TopAppBar 处理系统栏 inset、标题层级和操作按钮触控目标，避免手写
            // 固定 56dp Header 在大字体、横屏或不同窗口尺寸下产生布局偏差。
            TopAppBar(
                title = { Text(stringResource(R.string.conversation_list_title)) },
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
                            } else {
                                standaloneSearchExpanded = true
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.conversation_search_hint),
                            tint = if (effectiveSearchVisible) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    IconButton(onClick = onNewTopic) {
                        Icon(
                            Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.conversation_new_topic),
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
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }

        // ModalDrawerSheet 与宽屏常驻侧栏已经处理系统栏边距，这里仅补 imePadding 让搜索会话时可滚出全部结果。
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).imePadding(),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            if (filtered.isEmpty()) {
                item {
                    EmptyConversationResult(
                        hasQuery = normalizedQuery.isNotBlank(),
                        archivedMode = archivedMode,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 56.dp),
                    )
                }
            } else {
                if (pinned.isNotEmpty()) {
                    item { ConversationSectionHeader(stringResource(R.string.conversation_pinned_section)) }
                    items(pinned, key = ConversationListItem::key) { item ->
                        ConversationRow(
                            item = item,
                            selected = item.key == selectedKey,
                            onClick = if (archivedMode) null else ({ onSelect(item) }),
                            onTogglePinned = { onTogglePinned(item.key) },
                            onRename = { renameTarget = item },
                            onArchive = { onArchive(item.key) },
                            onDelete = { deleteTarget = item },
                        )
                    }
                }
                if (recent.isNotEmpty()) {
                    // 顶栏已展示“会话”标题，不再重复渲染“最近会话”分组头；仅在存在置顶分组时插入分隔线区分层级。
                    if (!archivedMode && pinned.isNotEmpty()) {
                        item(key = "pinned-recent-divider") {
                            NanobotRowDivider(modifier = Modifier.padding(vertical = 8.dp))
                        }
                    }
                    items(recent, key = ConversationListItem::key) { item ->
                        ConversationRow(
                            item = item,
                            selected = item.key == selectedKey,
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
            initial = item.title,
            onDismiss = { renameTarget = null },
            onConfirm = { title ->
                renameTarget = null
                onRename(item, title)
            },
        )
    }
    deleteTarget?.let { item ->
        DeleteConversationDialog(
            title = item.title,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                onDelete(item)
            },
        )
    }
}

@Composable
private fun ConversationSectionHeader(
    text: String,
    modifier: Modifier = Modifier,
) {
    NanobotSectionHeader(text = text, modifier = modifier)
}

@Composable
private fun ConversationRow(
    item: ConversationListItem,
    selected: Boolean,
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
        targetValue = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            Color.Transparent
        },
        animationSpec = NanobotMotion.effectsFast(),
        label = "conversation-row-container",
    )
    val headlineColor = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val secondaryTextColor = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    // 列表以标题为扫描起点；20dp 圆角胶囊选中态与工作区标签提供层次，同时严格保持固定行高。
    val unreadLabel = stringResource(R.string.conversation_unread)
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(20.dp))
            // 同一个列表项播报未读，装饰圆点不单独占用读屏焦点。
            .then(if (item.unread) Modifier.semantics { stateDescription = unreadLabel } else Modifier)
            // 已归档会话需要先明确恢复再打开，避免点击后被 Root 的选择校验切回其他会话。
            .then(if (onClick == null) Modifier else Modifier.selectable(selected = selected, onClick = onClick)),
        colors = ListItemDefaults.colors(
            containerColor = containerColor,
            headlineColor = headlineColor,
            supportingColor = secondaryTextColor,
        ),
        headlineContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 放在标题旁，状态随标题一起扫到，且运行提示和尾部菜单不会遮掉未读。
                if (item.unread) {
                    Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                }
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (selected || item.unread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        supportingContent = {
            // 始终保留一行摘要槽；工作区药丸使用 labelSmall（与 bodySmall 同为 16sp 行高）
            // 加上 0dp 纵向内边距，确保无论是否显示工作区标签，整行高度都完全一致。
            val workspaceName = item.workspaceName.orEmpty()
            val showWorkspaceBesidePreview = item.preview.isNotBlank() && workspaceName.isNotBlank()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val metadataStyle = MaterialTheme.typography.bodySmall
                Text(
                    text = item.preview.ifBlank { workspaceName },
                    modifier = Modifier.weight(1f),
                    style = metadataStyle,
                    color = secondaryTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showWorkspaceBesidePreview) {
                    Surface(
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                    ) {
                        Text(
                            text = workspaceName,
                            modifier = Modifier
                                .widthIn(max = 96.dp)
                                .padding(horizontal = 7.dp, vertical = 0.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = secondaryTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // 仅显示有信息量的置顶标记；普通会话不重复占用左侧标题空间。
                if (item.pinned) {
                    Icon(
                        Icons.Rounded.PushPin,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when {
                    item.pending || item.running -> CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                }
                ConversationActionsMenu(
                    item = item,
                    expanded = menuOpen,
                    enabled = !item.pending,
                    onExpand = { menuOpen = true },
                    onDismiss = { menuOpen = false },
                    onAction = { action ->
                        // 先记录动作并关闭 Popup；真正的 mutation 由上面的 LaunchedEffect 在关闭重组
                        // 提交后执行，避免置顶导致行跨分组移动时 Popup 与列表同时销毁/重建。
                        deferredMenuAction = action
                        menuOpen = false
                    },
                    onTogglePinned = onTogglePinned,
                    onRename = onRename,
                    onArchive = onArchive,
                    onDelete = onDelete,
                )
            }
        },
    )
}

@Composable
private fun ConversationActionsMenu(
    item: ConversationListItem,
    expanded: Boolean,
    enabled: Boolean,
    onExpand: () -> Unit,
    onDismiss: () -> Unit,
    onAction: (() -> Unit) -> Unit,
    onTogglePinned: () -> Unit,
    onRename: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    Box {
        IconButton(
            onClick = onExpand,
            // 使用 Material 标准触控目标，不按图标视觉大小限制更多操作。
            enabled = enabled,
        ) {
            Icon(
                Icons.Rounded.MoreHoriz,
                contentDescription = stringResource(R.string.topic_actions),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // 菜单使用 Material 3 默认形状、容器色与 elevation，和应用主题保持同步。
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismiss,
        ) {
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (item.pinned) R.string.unpin else R.string.pin,
                        ),
                    )
                },
                leadingIcon = { Icon(Icons.Rounded.PushPin, contentDescription = null) },
                enabled = enabled,
                onClick = { onAction(onTogglePinned) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.rename)) },
                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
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
                leadingIcon = { Icon(Icons.Rounded.Archive, contentDescription = null) },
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
                        Icons.Rounded.Delete,
                        contentDescription = null,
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
    hasQuery: Boolean,
    archivedMode: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            Icons.Rounded.ChatBubbleOutline,
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(
                when {
                    hasQuery -> R.string.conversation_no_results
                    archivedMode -> R.string.conversation_archive_empty
                    else -> R.string.conversation_empty
                },
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
