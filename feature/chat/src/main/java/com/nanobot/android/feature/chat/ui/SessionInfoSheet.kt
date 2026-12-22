package com.nanobot.android.feature.chat.ui

import com.nanobot.android.feature.chat.R
import com.nanobot.android.core.designsystem.supportsNanobotPanes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import com.nanobot.android.core.model.SessionAutomationJob
import com.nanobot.android.core.transport.TransportStatus

/**
 * 当前会话的统一二级信息面板。
 *
 * 顶部栏不再常驻展示 Workspace，也不再提供三个点菜单；会话名称、Workspace、模型、连接状态及
 * 低频会话操作都集中在这里。面板只负责输入校验和入口编排，真正的重命名、模型切换与权限修改
 * 仍通过外层既有 ViewModel/Repository 链路执行，避免在 UI 中建立第二份业务状态。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionInfoSheet(
    title: String,
    sessionKey: String?,
    workspaceName: String?,
    modelName: String,
    transportStatus: TransportStatus,
    hasPromptNavigator: Boolean,
    hasWorkspaceAccess: Boolean,
    renamePending: Boolean,
    renameFailed: Boolean,
    loadJobs: suspend (String) -> List<SessionAutomationJob>,
    visible: Boolean,
    onRename: (String) -> Unit,
    onClearRenameError: () -> Unit,
    onOpenPromptNavigator: () -> Unit,
    onOpenModel: (() -> Unit)?,
    onOpenWorkspaceAccess: () -> Unit,
    onClose: () -> Unit,
    workspaceAccessLabel: String? = null,
    networkAvailable: Boolean = true,
    onOpenConnectionSettings: (() -> Unit)? = null,
) {
    if (!visible) return

    val window = LocalConfiguration.current
    val expanded = usesExpandedSessionInfo(window.screenWidthDp, window.screenHeightDp)
    val canRename = sessionKey != null
    var editingTitle by rememberSaveable(sessionKey) { mutableStateOf(false) }
    var titleDraft by remember(sessionKey) { mutableStateOf(title) }
    var submittedTitle by remember(sessionKey) { mutableStateOf<String?>(null) }
    var showRenameError by remember(sessionKey) { mutableStateOf(false) }

    LaunchedEffect(title, editingTitle, submittedTitle) {
        // 外层标题可能因 Sidebar 刷新或其他入口重命名而变化；仅在没有本地编辑/提交时同步，
        // 防止异步刷新覆盖用户尚未保存的输入。
        if (!editingTitle && submittedTitle == null) titleDraft = title
    }
    LaunchedEffect(title, renamePending, renameFailed, submittedTitle) {
        val submitted = submittedTitle ?: return@LaunchedEffect
        if (renamePending) return@LaunchedEffect
        when {
            title.trim() == submitted -> {
                // Sidebar 先乐观更新、再等待服务端确认；只有 pending 结束且标题仍为目标值时，
                // 才把本地编辑态视为成功，确保顶部标题和 Sidebar 使用同一份已确认状态。
                submittedTitle = null
                editingTitle = false
                titleDraft = title
                showRenameError = false
            }
            renameFailed -> {
                // Repository 失败后会回滚乐观标题。保留编辑框和用户输入，只解除提交锁并显示
                // 可理解的本地错误，用户无需重新输入即可再次保存。
                submittedTitle = null
                showRenameError = true
            }
        }
    }

    // 交互和重命名状态与容器分离，让窄窗与宽窗复用同一组会话操作。
    val titleEditor: @Composable () -> Unit = {
        SessionTitleEditor(
            title = title,
            value = titleDraft,
            editing = editingTitle,
            enabled = canRename && submittedTitle == null && !renamePending,
            submitting = submittedTitle != null || renamePending,
            showError = showRenameError,
            onValueChange = { value ->
                titleDraft = value
                showRenameError = false
                onClearRenameError()
            },
            onStartEditing = {
                titleDraft = title
                editingTitle = true
                showRenameError = false
                onClearRenameError()
            },
            onSave = {
                val normalized = titleDraft.trim()
                when {
                    normalized.isEmpty() || normalized == title.trim() -> editingTitle = false
                    else -> {
                        showRenameError = false
                        onClearRenameError()
                        submittedTitle = normalized
                        onRename(normalized)
                    }
                }
            },
        )

    }
    // 关闭属于整个详情面板，放在底部并使用文字，避免与标题输入框内的清空图标混淆。
    val closeAction: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
        }
    }
    // 沿用原来的排障条件：设备离线或 Gateway 已断开时提供入口，自动重连期间只显示进度。
    val connectionRecovery = onOpenConnectionSettings.takeIf {
        !networkAvailable || resolveConnectionStatus(transportStatus) == ChatConnectionStatus.DISCONNECTED
    }
    val detailRows: @Composable () -> Unit = {
        SessionDetailRow(
            icon = Icons.Rounded.Folder,
            label = stringResource(R.string.session_info_workspace),
            value = workspaceName ?: stringResource(R.string.session_info_not_available),
            // 权限放在单独一行，目录名过长时也不会被省略号挡住。
            valueDetail = workspaceAccessLabel,
            enabled = hasWorkspaceAccess,
            onClick = onOpenWorkspaceAccess,
        )
        SessionDetailRow(
            icon = Icons.Rounded.SmartToy,
            label = stringResource(R.string.session_info_model),
            value = modelName,
            // 渠道历史只展示 Gateway 实际使用的模型，选择器只属于可编辑的客户端会话。
            enabled = onOpenModel != null,
            onClick = { onOpenModel?.invoke() },
        )
        SessionDetailRow(
            icon = Icons.Rounded.Link,
            label = stringResource(R.string.session_info_connection),
            // 详情复用顶栏的离线优先级，避免同一时刻显示两种连接原因。
            value = connectionStatusLabel(transportStatus, networkAvailable),
            enabled = connectionRecovery != null,
            onClick = connectionRecovery ?: {},
            onClickLabel = if (connectionRecovery != null) stringResource(R.string.connection_open_settings) else null,
        )
        if (hasPromptNavigator) {
            SessionDetailRow(
                icon = Icons.Rounded.Checklist,
                label = stringResource(R.string.prompt_navigator_title),
                value = stringResource(R.string.prompt_navigator_open),
                enabled = true,
                onClick = onOpenPromptNavigator,
            )
        }

    }

    if (expanded) {
        BasicAlertDialog(
            onDismissRequest = onClose,
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .testTag(SESSION_INFO_TABLET_TAG),
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                // 横屏详情和窄屏底部面板使用同一层中性背景，与聊天白色阅读面区分。
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(
                    Modifier.heightIn(max = 560.dp).padding(NanobotThemeDefaults.spacing.md),
                ) {
                    titleEditor()
                    Spacer(Modifier.height(NanobotThemeDefaults.spacing.sm))
                    HorizontalDivider()
                    // 标题和关闭入口固定在滚动区外；键盘弹出或大字体下，两列分别保留滚动空间。
                    Row(
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                        horizontalArrangement = Arrangement.spacedBy(NanobotThemeDefaults.spacing.md),
                    ) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            detailRows()
                        }
                        if (sessionKey != null) {
                            SessionAutomationList(
                                sessionKey = sessionKey,
                                loadJobs = loadJobs,
                                visible = visible,
                                modifier = Modifier.weight(1f)
                                    .verticalScroll(rememberScrollState())
                                    .padding(top = NanobotThemeDefaults.spacing.md),
                            )
                        }
                    }
                    closeAction()
                }
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onClose,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 0.dp,
        ) {
            Column(
                // 窄窗内键盘和大字体都会缩小可见区，滚动容器保留保存按钮和下方详情的访问。
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = NanobotThemeDefaults.spacing.md),
            ) {
                titleEditor()
                Spacer(Modifier.height(NanobotThemeDefaults.spacing.sm))
                HorizontalDivider()
                detailRows()
                if (sessionKey != null) {
                    Spacer(Modifier.height(NanobotThemeDefaults.spacing.sm))
                    HorizontalDivider()
                    Spacer(Modifier.height(NanobotThemeDefaults.spacing.md))
                    SessionAutomationList(sessionKey = sessionKey, loadJobs = loadJobs, visible = visible)
                }
                closeAction()
                Spacer(Modifier.height(NanobotThemeDefaults.spacing.lg))
            }
        }
    }
}

internal fun usesExpandedSessionInfo(widthDp: Int, heightDp: Int): Boolean =
    supportsNanobotPanes(widthDp.toFloat(), heightDp.toFloat(), minimumWidthDp = 600f)

internal const val SESSION_INFO_TABLET_TAG = "session_info_tablet"

/** 标题编辑器在网络提交期间锁定输入，并用进度指示替代保存按钮，避免重复 mutation。 */
@Composable
private fun SessionTitleEditor(
    title: String,
    value: String,
    editing: Boolean,
    enabled: Boolean,
    submitting: Boolean,
    showError: Boolean,
    onValueChange: (String) -> Unit,
    onStartEditing: () -> Unit,
    onSave: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.session_info_label),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (editing) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = NanobotThemeDefaults.spacing.xs),
                    enabled = !submitting,
                    singleLine = true,
                    isError = showError,
                    supportingText =
                        if (showError) {
                            { Text(stringResource(R.string.session_info_rename_failed)) }
                        } else {
                            null
                        },
                    trailingIcon = {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (submitting) {
                                CircularProgressIndicator(
                                    modifier = Modifier
                                        .padding(12.dp)
                                        .size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                // 清空只更新本地草稿，继续保留编辑框；空标题仍不能提交到 Gateway。
                                IconButton(enabled = enabled && value.isNotEmpty(), onClick = { onValueChange("") }) {
                                    Icon(Icons.Rounded.Close, stringResource(R.string.session_info_clear_title))
                                }
                                IconButton(
                                    enabled = enabled && value.isNotBlank() && value.trim() != title.trim(),
                                    onClick = onSave,
                                ) {
                                    Icon(Icons.Rounded.Check, stringResource(R.string.save))
                                }
                            }
                        }
                    },
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title.ifBlank { stringResource(R.string.session_info_untitled) },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).padding(top = NanobotThemeDefaults.spacing.xxs),
                    )
                    if (enabled) {
                        IconButton(onClick = onStartEditing) {
                            Icon(Icons.Rounded.Edit, stringResource(R.string.rename_topic))
                        }
                    }
                }
            }
        }
    }
}

/**
 * 会话详情行复用标准 ListItem。可操作行显示箭头并消费点击；纯展示行没有伪按钮语义，
 * 让 TalkBack 用户能够区分“查看连接状态”和“进入模型/Workspace 配置”。
 */
@Composable
private fun SessionDetailRow(
    icon: ImageVector,
    label: String,
    value: String,
    enabled: Boolean = false,
    onClick: () -> Unit = {},
    valueDetail: String? = null,
    onClickLabel: String? = null,
) {
    ListItem(
        // 详情行继承弹层背景，避免默认的列表底色在横屏分栏和竖屏面板内形成白色块。
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick) else Modifier),
        headlineContent = { Text(label) },
        supportingContent = {
            Column {
                Text(
                    text = value,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                valueDetail?.let { Text(it) }
            }
        },
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent =
            if (enabled) {
                {
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                    )
                }
            } else {
                null
            },
    )
}
