package com.nanobot.android.feature.chat.model

import com.nanobot.android.feature.chat.R
import com.nanobot.android.core.designsystem.supportsNanobotPanes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.nanobot.android.core.model.WorkspaceAccessMode
import com.nanobot.android.core.model.WorkspaceDirectories
import com.nanobot.android.core.model.WorkspaceDirectory
import com.nanobot.android.core.model.WorkspaceScope
import com.nanobot.android.core.model.WorkspacesPayload
import com.nanobot.android.core.model.displayName
import com.nanobot.android.core.model.isAbsoluteWorkspacePath
import com.nanobot.android.core.model.projectNameFromPath
import com.nanobot.android.core.model.sameWorkspacePath
import com.nanobot.android.core.model.withAccessMode
import com.nanobot.android.core.designsystem.NanobotEmptyState
import com.nanobot.android.core.designsystem.NanobotErrorState

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/** 基于 Gateway 的能力组装新会话候选，目录是否存在以及最终授权由创建请求确认。 */
internal fun newTopicWorkspaceScope(
    path: String,
    current: WorkspaceScope,
    catalog: WorkspacesPayload,
): WorkspaceScope? {
    if (!catalog.controls.canChangeProject) return null
    val trimmed = path.trim()
    if (!isAbsoluteWorkspacePath(trimmed)) return null
    if (sameWorkspacePath(trimmed, catalog.defaultScope.projectPath)) return catalog.defaultScope

    // 更换目录时不能把旧目录的沙箱状态带过去；远端拒绝完全访问时，新目录从受限范围开始。
    val access = if (catalog.controls.canUseFullAccess) current.accessMode else WorkspaceAccessMode.RESTRICTED
    return current.copy(
        projectPath = trimmed,
        projectName = projectNameFromPath(trimmed),
        sandboxStatus = null,
    ).withAccessMode(access)
}

/** 仅在新会话发送前显示；历史会话的工作区与访问级别继续由原有控制入口处理。 */
@Composable
internal fun NewTopicWorkspaceSelector(
    currentScope: WorkspaceScope,
    catalog: WorkspacesPayload?,
    enabled: Boolean,
    onSelect: (WorkspaceScope) -> Unit,
    modifier: Modifier = Modifier,
    browseWorkspace: (suspend (String, String) -> WorkspaceDirectories)? = null,
    resolveWorkspace: (suspend (String) -> WorkspaceDirectory)? = null,
) {
    val selectable = enabled && catalog?.controls?.canChangeProject == true
    val name = currentScope.displayName() ?: currentScope.projectPath
    val label = stringResource(R.string.current_workspace, name)
    var open by rememberSaveable { mutableStateOf(false) }
    if (catalog?.controls?.canChangeProject == true) {
        TextButton(
            onClick = { open = true },
            enabled = selectable,
            modifier = modifier.testTag(NEW_TOPIC_WORKSPACE_SELECTOR_TEST_TAG),
        ) {
            Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            // 只有提供选择能力时才显示展开箭头。窄窗和大字体优先截断长路径，保持入口可辨识。
            Text(label, modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.size(4.dp))
            Icon(Icons.Rounded.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        if (open) {
            NewTopicWorkspaceDialog(
                currentScope = currentScope,
                catalog = catalog,
                enabled = selectable,
                browseWorkspace = browseWorkspace,
                resolveWorkspace = resolveWorkspace,
                onSelect = { scope ->
                    onSelect(scope)
                    open = false
                },
                onDismiss = { open = false },
            )
        }
    } else {
        // 未加载能力或权限关闭时仍显示当前范围，避免呈现可点但无效的选择入口。
        Text(
            label,
            modifier = modifier,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NewTopicWorkspaceDialog(
    currentScope: WorkspaceScope,
    catalog: WorkspacesPayload,
    enabled: Boolean,
    browseWorkspace: (suspend (String, String) -> WorkspaceDirectories)?,
    resolveWorkspace: (suspend (String) -> WorkspaceDirectory)?,
    onSelect: (WorkspaceScope) -> Unit,
    onDismiss: () -> Unit,
) {
    val defaultScope = catalog.defaultScope
    val canBrowse = catalog.controls.canBrowseDirectories && browseWorkspace != null
    val window = LocalConfiguration.current
    // 用窗口空间决定布局；手机分屏或低矮横屏保留单栏，不按设备型号判断。
    val expanded = canBrowse && usesExpandedWorkspacePicker(window.screenWidthDp, window.screenHeightDp)
    // 路径栏和目录列表在同一个选择器里。浏览和编辑只改弹窗状态，明确确认才更新草稿。
    var path by rememberSaveable(currentScope.projectPath) { mutableStateOf(currentScope.projectPath) }
    var browsePath by rememberSaveable(currentScope.projectPath) { mutableStateOf(currentScope.projectPath) }
    var query by rememberSaveable { mutableStateOf("") }
    var showLocations by rememberSaveable { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    val coroutineScope = rememberCoroutineScope()
    var resolving by remember { mutableStateOf(false) }
    var resolveFailed by remember { mutableStateOf(false) }
    var directories by remember(reload, browsePath, query) { mutableStateOf<WorkspaceDirectories?>(null) }
    var browseFailed by remember(reload, browsePath, query) { mutableStateOf(false) }
    val available = enabled && !resolving
    val validPath = isAbsoluteWorkspacePath(path)

    fun navigate(target: String) {
        path = target
        browsePath = target
        query = ""
        resolveFailed = false
        showLocations = false
        reload += 1
    }

    LaunchedEffect(browseWorkspace, canBrowse, browsePath, query, reload) {
        if (!canBrowse) return@LaunchedEffect
        // 路径切换和筛选会取消旧请求，由 Gateway 按查询返回匹配目录，包含截断列表之外的项目。
        try {
            if (query.isNotBlank()) delay(180)
            directories = browseWorkspace(browsePath, query.trim())
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            browseFailed = true
        }
    }

    fun apply(candidate: WorkspaceScope) {
        if (!available) return
        if (!catalog.controls.canResolveProject || resolveWorkspace == null ||
            sameWorkspacePath(candidate.projectPath, defaultScope.projectPath)
        ) {
            onSelect(candidate)
            return
        }
        // 解析可能更新服务端最近目录，只由明确的确认触发；关掉选择器后取消本地等待。
        resolving = true
        resolveFailed = false
        coroutineScope.launch {
            try {
                val resolved = resolveWorkspace(candidate.projectPath)
                onSelect(candidate.copy(projectPath = resolved.path, projectName = resolved.name))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                resolveFailed = true
            } finally {
                resolving = false
            }
        }
    }

    val page = directories
    val selectionPath = if (path == browsePath) page?.path ?: path else path
    val candidate = newTopicWorkspaceScope(selectionPath, currentScope, catalog)
    val favorites = catalog.favoriteProjects.distinctBy(WorkspaceDirectory::path)
    val recent = catalog.recentProjects.filter { directory -> favorites.none { it.path == directory.path } }
        .distinctBy(WorkspaceDirectory::path)

    fun LazyListScope.locationRows(showDefault: Boolean) {
        if (showDefault) item {
            // 平板快捷位置常驻；切换位置后右侧目录更新，当前项以选中底色表示。
            WorkspaceDirectoryRow(
                WorkspaceDirectory(defaultScope.projectPath, stringResource(R.string.workspace_default_project)),
                enabled = available,
                highlighted = sameWorkspacePath(defaultScope.projectPath, browsePath),
            ) { navigate(defaultScope.projectPath) }
        }
        listOf(R.string.workspace_favorites to favorites, R.string.workspace_recent to recent)
            .forEach { (heading, projects) ->
                if (projects.isNotEmpty()) {
                    item {
                        Text(
                            stringResource(heading),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    items(projects, key = WorkspaceDirectory::path) { project ->
                        WorkspaceDirectoryRow(
                            project,
                            enabled = available,
                            showPath = !expanded,
                            highlighted = expanded && sameWorkspacePath(project.path, browsePath),
                        ) { navigate(project.path) }
                    }
                }
            }
    }

    val directoryPane: @Composable (Modifier) -> Unit = { modifier ->
        // 界面回归测试按目录面板滚动，避免在双栏布局里误滚快捷位置列表。
        LazyColumn(
            modifier.heightIn(max = 440.dp).testTag(WORKSPACE_DIRECTORY_PANE_TEST_TAG),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                OutlinedTextField(
                    value = path,
                    onValueChange = {
                        path = it
                        resolveFailed = false
                    },
                    enabled = available,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.workspace_manual_path)) },
                    isError = path.isNotBlank() && !validPath,
                    supportingText = {
                        val hint = if (path.isNotBlank() && !validPath) R.string.workspace_absolute_path_required
                            else R.string.workspace_server_path_hint
                        Text(stringResource(hint))
                    },
                    keyboardOptions = KeyboardOptions(imeAction = if (canBrowse) ImeAction.Go else ImeAction.Done),
                    keyboardActions = KeyboardActions(onGo = {
                        if (canBrowse && available && validPath) navigate(path.trim())
                    }),
                )
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (canBrowse) {
                        TextButton(enabled = available && page?.parent != null, onClick = {
                            page?.parent?.let(::navigate)
                        }) { Text(stringResource(R.string.workspace_parent_directory)) }
                        TextButton(enabled = available && validPath, onClick = { navigate(path.trim()) }) {
                            Text(stringResource(R.string.workspace_open_directory))
                        }
                        if (!expanded && (favorites.isNotEmpty() || recent.isNotEmpty())) {
                            TextButton(enabled = available, onClick = { showLocations = !showLocations }) {
                                Text(stringResource(if (showLocations) R.string.workspace_browse else R.string.workspace_locations))
                            }
                        }
                        if (!expanded) {
                            TextButton(enabled = available, onClick = { navigate(defaultScope.projectPath) }) {
                                Text(stringResource(R.string.workspace_default_project))
                            }
                        }
                    } else {
                        TextButton(enabled = available, onClick = { onSelect(defaultScope) }) {
                            Text(stringResource(R.string.workspace_use_default))
                        }
                    }
                }
            }

            if (resolveFailed) item {
                Text(stringResource(R.string.workspace_resolve_failed), color = MaterialTheme.colorScheme.error)
            }
            if (resolving) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

            if (canBrowse && (expanded || !showLocations)) {
                item {
                    // 搜索无结果紧挨筛选框，停靠键盘压缩列表时也能与清除操作一起看到。
                    val noMatches = query.isNotBlank() && page?.entries?.isEmpty() == true
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        enabled = available,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.workspace_filter_directories)) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        supportingText = if (noMatches) {
                            {
                                Text(
                                    stringResource(R.string.workspace_no_matching_directories),
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                        } else null,
                        trailingIcon = if (query.isNotEmpty()) {
                            {
                                // 清除只重置筛选词，保留当前目录和待确认的路径。
                                IconButton(enabled = available, onClick = { query = "" }) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.workspace_clear_directory_filter),
                                    )
                                }
                            }
                        } else null,
                    )
                }
                when {
                    browseFailed -> item {
                        // 重试复用当前浏览路径和筛选条件，避免把尚未确认的手输路径当成已打开目录。
                        NanobotErrorState(
                            title = stringResource(R.string.workspace_directory_unavailable),
                            message = stringResource(R.string.workspace_browse_failed),
                            retryLabel = stringResource(R.string.retry_message),
                            onRetry = if (available) ({ reload += 1 }) else null,
                        )
                    }
                    page == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    else -> {
                        if (page.entries.isEmpty() && query.isBlank()) item {
                            // 未使用筛选的空结果描述目录本身；筛选状态已经在输入框下方说明。
                            NanobotEmptyState(title = stringResource(R.string.workspace_no_directories))
                        }
                        items(page.entries, key = WorkspaceDirectory::path) { directory ->
                            WorkspaceDirectoryRow(directory, available) { navigate(directory.path) }
                        }
                        if (page.truncated) item { Text(stringResource(R.string.workspace_directories_truncated)) }
                    }
                }
            } else {
                locationRows(showDefault = false)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        // 弹窗拥有独立窗口。由 Compose 消费系统栏和停靠键盘的边距，使目录列表缩短并可滚动，
        // 同时把取消和确认留在键盘上方，避免仅靠系统平移遮住底部操作。
        modifier = Modifier.safeDrawingPadding().then(
            if (expanded) Modifier.padding(horizontal = 24.dp).widthIn(max = 840.dp).fillMaxWidth()
            else Modifier,
        ),
        properties = DialogProperties(
            usePlatformDefaultWidth = !expanded,
            decorFitsSystemWindows = false,
        ),
        title = { Text(stringResource(R.string.change_workspace)) },
        text = {
            if (expanded) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Surface(
                        modifier = Modifier.width(176.dp).fillMaxHeight().testTag(WORKSPACE_LOCATIONS_PANE_TEST_TAG),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        LazyColumn { locationRows(showDefault = true) }
                    }
                    directoryPane(Modifier.weight(1f))
                }
            } else {
                directoryPane(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            val waitingForDirectory = canBrowse && path == browsePath && page == null && !browseFailed
            Button(enabled = available && candidate != null && !waitingForDirectory, onClick = {
                candidate?.let(::apply)
            }) {
                Text(stringResource(R.string.workspace_use_path))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** 目录行表示导航，图标提示还有下一级；确认动作始终在选择器底部。 */
@Composable
private fun WorkspaceDirectoryRow(
    directory: WorkspaceDirectory,
    enabled: Boolean,
    showPath: Boolean = false,
    highlighted: Boolean = false,
    onOpen: () -> Unit,
) {
    ListItem(
        modifier = if (highlighted) {
            Modifier.selectable(selected = true, enabled = enabled, onClick = onOpen)
        } else {
            Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onOpen)
        },
        colors = ListItemDefaults.colors(
            containerColor = if (highlighted) MaterialTheme.colorScheme.secondaryContainer
                else Color.Transparent,
        ),
        headlineContent = { Text(directory.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = if (showPath) {
            { Text(directory.path, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } else null,
        leadingContent = { Icon(Icons.Rounded.Folder, contentDescription = null) },
        trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null) },
    )
}

internal fun usesExpandedWorkspacePicker(widthDp: Int, heightDp: Int): Boolean =
    supportsNanobotPanes(widthDp.toFloat(), heightDp.toFloat(), minimumWidthDp = 600f)

internal const val WORKSPACE_LOCATIONS_PANE_TEST_TAG = "workspace_locations_pane"
internal const val WORKSPACE_DIRECTORY_PANE_TEST_TAG = "workspace_directory_pane"
internal const val NEW_TOPIC_WORKSPACE_SELECTOR_TEST_TAG = "new_topic_workspace_selector"
