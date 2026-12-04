package com.nanobotkt.feature.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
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
    browseWorkspace: (suspend (String) -> WorkspaceDirectories)? = null,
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
    browseWorkspace: (suspend (String) -> WorkspaceDirectories)?,
    resolveWorkspace: (suspend (String) -> WorkspaceDirectory)?,
    onSelect: (WorkspaceScope) -> Unit,
    onDismiss: () -> Unit,
) {
    val defaultScope = catalog.defaultScope
    val showingDefault = sameWorkspacePath(currentScope.projectPath, defaultScope.projectPath)
    // 输入只在本次弹窗内编辑；返回或取消不会改动会话草稿的工作区。
    var path by rememberSaveable(currentScope.projectPath) {
        mutableStateOf(if (showingDefault) "" else currentScope.projectPath)
    }
    val customScope = remember(path, currentScope, catalog) { newTopicWorkspaceScope(path, currentScope, catalog) }
    val coroutineScope = rememberCoroutineScope()
    var resolving by remember { mutableStateOf(false) }
    var resolveFailed by remember { mutableStateOf(false) }
    var browsePath by rememberSaveable { mutableStateOf<String?>(null) }
    var directories by remember { mutableStateOf<WorkspaceDirectories?>(null) }
    var browseFailed by remember { mutableStateOf(false) }
    val browsing = browsePath != null && catalog.controls.canBrowseDirectories && browseWorkspace != null
    LaunchedEffect(browsePath, browsing) {
        val target = browsePath ?: return@LaunchedEffect
        if (!browsing) return@LaunchedEffect
        // 换目录时取消上一页请求，防止慢响应把已经导航到的新目录覆盖回去。
        directories = null
        browseFailed = false
        try {
            directories = browseWorkspace(target)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            browseFailed = true
        }
    }

    fun apply(candidate: WorkspaceScope) {
        if (!enabled || resolving) return
        if (!catalog.controls.canResolveProject || resolveWorkspace == null ||
            sameWorkspacePath(candidate.projectPath, defaultScope.projectPath)
        ) {
            onSelect(candidate)
            return
        }
        // 服务端解析成功才替换草稿选择。失败时停在当前弹窗，保留路径供修改。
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

    val available = enabled && !resolving
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (browsing) R.string.workspace_browse else R.string.change_workspace)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (resolving) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (resolveFailed) {
                    Text(stringResource(R.string.workspace_resolve_failed), color = MaterialTheme.colorScheme.error)
                }
                if (browsing) {
                    val page = directories
                    when {
                        browseFailed -> Text(stringResource(R.string.workspace_browse_failed))
                        page == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        else -> {
                            Text(page.path, style = MaterialTheme.typography.bodySmall)
                            page.parent?.let { parent ->
                                TextButton(enabled = available, onClick = { browsePath = parent }) {
                                    Text(stringResource(R.string.workspace_parent_directory))
                                }
                            }
                            if (page.entries.isEmpty()) Text(stringResource(R.string.workspace_no_directories))
                            LazyColumn(Modifier.heightIn(max = 240.dp)) {
                                items(page.entries, key = WorkspaceDirectory::path) { directory ->
                                    ListItem(
                                        headlineContent = { Text(directory.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                        modifier = Modifier.clickable(enabled = available, role = Role.Button) {
                                            browsePath = directory.path
                                        },
                                    )
                                }
                            }
                            if (page.truncated) Text(stringResource(R.string.workspace_directories_truncated))
                        }
                    }
                } else {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 默认目录使用 Gateway 返回的完整范围，不改写全局设置。
                        ListItem(
                            modifier = Modifier.clickable(enabled = available, role = Role.Button) { onSelect(defaultScope) },
                            headlineContent = { Text(stringResource(R.string.workspace_use_default)) },
                            supportingContent = { Text(defaultScope.projectPath, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        )
                        if (catalog.controls.canBrowseDirectories && browseWorkspace != null) {
                            TextButton(enabled = available, onClick = { browsePath = currentScope.projectPath }) {
                                Text(stringResource(R.string.workspace_browse))
                            }
                        }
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
                            placeholder = { Text(stringResource(R.string.workspace_path_example)) },
                            isError = path.isNotBlank() && customScope == null,
                            supportingText = {
                                val hint = if (path.isNotBlank() && customScope == null) R.string.workspace_absolute_path_required
                                    else R.string.workspace_server_path_hint
                                Text(stringResource(hint))
                            },
                        )

                        val favorites = catalog.favoriteProjects.distinctBy(WorkspaceDirectory::path)
                        val recent = catalog.recentProjects.filter { directory -> favorites.none { it.path == directory.path } }
                            .distinctBy(WorkspaceDirectory::path)
                        // 收藏与最近目录均来自 Gateway；同一路径已经在收藏展示时不重复列出。
                        listOf(R.string.workspace_favorites to favorites, R.string.workspace_recent to recent)
                            .forEach { (heading, projects) ->
                                if (projects.isNotEmpty()) {
                                    Text(stringResource(heading), style = MaterialTheme.typography.titleSmall)
                                    projects.forEach { project ->
                                        ListItem(
                                            headlineContent = { Text(project.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            supportingContent = {
                                                Text(project.path, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            },
                                            modifier = Modifier.clickable(enabled = available, role = Role.Button) {
                                                path = project.path
                                                newTopicWorkspaceScope(project.path, currentScope, catalog)?.let(::apply)
                                            },
                                        )
                                    }
                                }
                            }
                    }
                }
            }
        },
        confirmButton = {
            val candidate = if (browsing) directories?.path?.let { newTopicWorkspaceScope(it, currentScope, catalog) }
                else customScope
            Button(enabled = available && candidate != null, onClick = { candidate?.let(::apply) }) {
                Text(stringResource(R.string.workspace_use_path))
            }
        },
        dismissButton = {
            TextButton(onClick = { if (browsing) browsePath = null else onDismiss() }) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

internal const val NEW_TOPIC_WORKSPACE_SELECTOR_TEST_TAG = "new_topic_workspace_selector"
