package com.nanobotkt.feature.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.nanobotkt.core.model.WorkspaceAccessMode
import com.nanobotkt.core.model.WorkspaceDirectories
import com.nanobotkt.core.model.WorkspaceDirectory
import com.nanobotkt.core.model.WorkspaceScope
import com.nanobotkt.core.model.WorkspacesPayload
import com.nanobotkt.core.model.displayName
import com.nanobotkt.core.model.isAbsoluteWorkspacePath
import com.nanobotkt.core.model.projectNameFromPath
import com.nanobotkt.core.model.sameWorkspacePath
import com.nanobotkt.core.model.withAccessMode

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
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.change_workspace)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            if (favorites.isNotEmpty() || recent.isNotEmpty()) {
                                TextButton(enabled = available, onClick = { showLocations = !showLocations }) {
                                    Text(stringResource(if (showLocations) R.string.workspace_browse else R.string.workspace_locations))
                                }
                            }
                            TextButton(enabled = available, onClick = { navigate(defaultScope.projectPath) }) {
                                Text(stringResource(R.string.workspace_default_project))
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

                if (canBrowse && !showLocations) {
                    item {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            enabled = available,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(stringResource(R.string.workspace_filter_directories)) },
                        )
                    }
                    when {
                        browseFailed -> item {
                            Text(stringResource(R.string.workspace_browse_failed))
                            TextButton(enabled = available, onClick = { reload += 1 }) {
                                Text(stringResource(R.string.workspace_open_directory))
                            }
                        }
                        page == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        else -> {
                            if (page.entries.isEmpty()) item { Text(stringResource(R.string.workspace_no_directories)) }
                            items(page.entries, key = WorkspaceDirectory::path) { directory ->
                                WorkspaceDirectoryRow(directory, available) { navigate(directory.path) }
                            }
                            if (page.truncated) item { Text(stringResource(R.string.workspace_directories_truncated)) }
                        }
                    }
                } else {
                    // 快捷位置与子目录使用同一种导航规则。点击后只预览，不提前确认工作区。
                    listOf(R.string.workspace_favorites to favorites, R.string.workspace_recent to recent)
                        .forEach { (heading, projects) ->
                            if (projects.isNotEmpty()) {
                                item { Text(stringResource(heading), style = MaterialTheme.typography.titleSmall) }
                                items(projects, key = WorkspaceDirectory::path) { project ->
                                    WorkspaceDirectoryRow(project, available, showPath = true) { navigate(project.path) }
                                }
                            }
                        }
                }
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
    onOpen: () -> Unit,
) {
    ListItem(
        modifier = Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onOpen),
        headlineContent = { Text(directory.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = if (showPath) {
            { Text(directory.path, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } else null,
        leadingContent = { Icon(Icons.Rounded.Folder, contentDescription = null) },
        trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null) },
    )
}

internal const val NEW_TOPIC_WORKSPACE_SELECTOR_TEST_TAG = "new_topic_workspace_selector"
