package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotStatusLabel
import com.nanobot.android.core.designsystem.NanobotStatusTone
import java.util.Locale

/**
 * App 更新对话框只渲染不可变状态并转发用户事件。
 *
 * Release body 作为普通文本展示，不解析 HTML，也不执行远端内容；这样即使更新日志包含
 * Markdown 或 HTML 标签，也只会按文本呈现，不会扩大远端 Release 对客户端的执行能力。
 */
@Composable
internal fun AppUpdateDialog(
    state: AppUpdateUiState,
    onDismiss: () -> Unit,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onReceiveDevUpdatesChange: (Boolean) -> Unit,
    onGitHubTokenChange: (String?) -> Unit,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
) {
    var editingToken by remember { mutableStateOf(false) }
    // 输入只保留在当前组合中，旋转、取消和保存时都不会把明文写入保存状态。
    var token by remember { mutableStateOf("") }
    val status = state.status
    val busy = status == AppUpdateStatus.Checking ||
        status is AppUpdateStatus.Downloading ||
        status is AppUpdateStatus.Installing

    AlertDialog(
        onDismissRequest = {
            // 关闭检查或下载界面不会取消仓库任务；设置首页继续显示当前进度。
            if (status !is AppUpdateStatus.Installing) onDismiss()
        },
        title = {
            Text(
                text = appUpdateDialogTitle(status),
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text(
                        text = stringResource(
                            R.string.settings_current_version_detail,
                            state.current.versionName,
                            stringResource(state.current.channel.labelResource()),
                            state.current.versionCode,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // 先展示当前版本和真实更新结果，让小屏打开时就能看见下一步，不必越过低频配置。
                updateStatusItems(status)
                item { HorizontalDivider() }
                item {
                    // 开关修改的是设备更新策略，不是当前安装包的构建类型。
                    ListItem(
                        // 开关行与版本信息共用弹窗底色，避免 ListItem 默认底色插入独立色块。
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.toggleable(
                            value = state.receiveDevUpdates,
                            enabled = !busy,
                            role = Role.Switch,
                            onValueChange = onReceiveDevUpdatesChange,
                        ),
                        headlineContent = { Text(stringResource(R.string.settings_receive_dev_updates)) },
                        supportingContent = { Text(stringResource(R.string.settings_receive_dev_updates_summary)) },
                        trailingContent = {
                            Switch(
                                checked = state.receiveDevUpdates,
                                onCheckedChange = null,
                                enabled = !busy,
                            )
                        },
                    )
                }
                item {
                    Column {
                        Text(stringResource(R.string.settings_update_github_token), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(
                            if (state.gitHubTokenConfigured) R.string.settings_update_token_configured
                            else R.string.settings_update_token_optional,
                        ))
                        if (state.gitHubTokenSaveFailed) Text(
                            stringResource(R.string.settings_update_token_save_failed),
                            color = MaterialTheme.colorScheme.error,
                        )
                        if (editingToken) {
                            OutlinedTextField(
                                value = token,
                                onValueChange = { token = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.settings_update_github_token)) },
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                                ),
                                singleLine = true,
                            )
                            TextButton(
                                enabled = !busy && token.isNotBlank(),
                                onClick = {
                                    onGitHubTokenChange(token)
                                    token = ""
                                    editingToken = false
                                },
                            ) { Text(stringResource(R.string.settings_save)) }
                            TextButton(onClick = {
                                token = ""
                                editingToken = false
                            }) { Text(stringResource(R.string.settings_cancel)) }
                        } else {
                            TextButton(enabled = !busy, onClick = { editingToken = true }) {
                                Text(stringResource(R.string.settings_update_token_edit))
                            }
                            if (state.gitHubTokenConfigured) TextButton(
                                enabled = !busy,
                                onClick = { onGitHubTokenChange(null) },
                            ) { Text(stringResource(R.string.settings_update_token_clear)) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (status) {
                AppUpdateStatus.Idle -> TextButton(onClick = onCheck) { Text(stringResource(R.string.settings_check)) }
                is AppUpdateStatus.UpdateAvailable -> TextButton(onClick = onDownload) { Text(stringResource(R.string.settings_download)) }
                is AppUpdateStatus.Downloaded -> TextButton(onClick = onInstall) { Text(stringResource(R.string.settings_install)) }
                is AppUpdateStatus.Error -> TextButton(onClick = onRetry) {
                    // 文案与仓库的重试阶段一致，让用户知道接下来是查询、下载还是打开系统安装器。
                    Text(stringResource(when (status.retryAction) {
                        AppUpdateRetryAction.CHECK -> R.string.settings_check_for_updates
                        AppUpdateRetryAction.DOWNLOAD -> R.string.settings_download
                        AppUpdateRetryAction.INSTALL -> R.string.settings_install
                    }))
                }
                AppUpdateStatus.UpToDate -> TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_done)) }
                AppUpdateStatus.Checking,
                is AppUpdateStatus.Downloading,
                is AppUpdateStatus.Installing,
                -> Unit
            }
        },
        dismissButton = {
            when (status) {
                AppUpdateStatus.Idle,
                is AppUpdateStatus.UpdateAvailable,
                is AppUpdateStatus.Downloaded,
                is AppUpdateStatus.Error,
                AppUpdateStatus.Checking,
                is AppUpdateStatus.Downloading,
                -> TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_close)) }
                // “已是最新”已经提供“完成”按钮，不再重复渲染语义相同的关闭操作。
                AppUpdateStatus.UpToDate,
                is AppUpdateStatus.Installing,
                -> Unit
            }
        },
    )
}

/** 更新反馈按任务阶段组织，关闭提示与进行中的任务同屏，版本日志仍按原数据呈现。 */
private fun LazyListScope.updateStatusItems(status: AppUpdateStatus) {
    when (status) {
        AppUpdateStatus.Idle -> item {
            Text(stringResource(R.string.settings_update_check_instruction))
        }
        AppUpdateStatus.Checking -> item {
            BusyStatus(text = stringResource(R.string.settings_checking_update_ellipsis))
            UpdateContinuesHint()
        }
        AppUpdateStatus.UpToDate -> item {
            NanobotStatusLabel(
                label = stringResource(R.string.settings_currently_up_to_date),
                tone = NanobotStatusTone.Success,
                showContainer = false,
            )
        }
        is AppUpdateStatus.UpdateAvailable -> updateSummaryItems(status.update)
        is AppUpdateStatus.Downloading -> item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(
                        R.string.settings_downloading_version,
                        status.update.versionName,
                        stringResource(status.update.channel.labelResource()),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                DownloadProgress(status.progress)
                UpdateContinuesHint()
            }
        }
        is AppUpdateStatus.Downloaded -> {
            item { Text(stringResource(R.string.settings_download_complete_message)) }
            updateSummaryItems(status.update)
        }
        is AppUpdateStatus.Installing -> item {
            BusyStatus(text = stringResource(R.string.settings_opening_installer_ellipsis))
        }
        is AppUpdateStatus.Error -> {
            item {
                Text(
                    text = status.message,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error,
                )
            }
            status.update?.let { updateSummaryItems(it) }
        }
    }
}

@Composable
private fun UpdateContinuesHint() {
    Text(
        text = stringResource(R.string.settings_update_continues_after_close),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 在 LazyColumn 作用域内复用版本摘要与纯文本更新日志，避免各终态展示规则漂移。 */
private fun androidx.compose.foundation.lazy.LazyListScope.updateSummaryItems(update: AppUpdateInfo) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.settings_new_version, update.versionName),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.settings_version_channel, stringResource(update.channel.labelResource())),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    item { HorizontalDivider() }
    item {
        Text(
            text = stringResource(R.string.settings_release_notes),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
    item {
        Text(
            text = update.changelog.trim().ifBlank { stringResource(R.string.settings_no_release_notes) },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** 渠道枚举只保存发布语义，界面在当前语言下解析相同的名称。 */
internal fun AppReleaseChannel.labelResource(): Int = when (this) {
    AppReleaseChannel.DEV -> R.string.settings_update_channel_dev
    AppReleaseChannel.RELEASE -> R.string.settings_update_channel_release
}

@Composable
private fun BusyStatus(text: String) {
    // 轻量状态行给正文留出空间；只播报阶段变化，下载字节数变化交给进度组件语义。
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        Text(text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun DownloadProgress(progress: AppUpdateProgress) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val fraction = progress.fraction
        if (fraction == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(
            text = if (progress.totalBytes == null) {
                stringResource(R.string.settings_downloaded_bytes, formatBytes(progress.downloadedBytes))
            } else {
                stringResource(
                R.string.settings_downloaded_bytes_total,
                formatBytes(progress.downloadedBytes),
                formatBytes(progress.totalBytes),
            )
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun appUpdateDialogTitle(status: AppUpdateStatus): String = when (status) {
    AppUpdateStatus.Idle,
    AppUpdateStatus.Checking,
    -> stringResource(R.string.settings_check_updates)
    AppUpdateStatus.UpToDate -> stringResource(R.string.settings_up_to_date_title)
    is AppUpdateStatus.UpdateAvailable,
    is AppUpdateStatus.Downloading,
    is AppUpdateStatus.Downloaded,
    is AppUpdateStatus.Installing,
    -> stringResource(R.string.settings_new_version_title)
    is AppUpdateStatus.Error -> stringResource(R.string.settings_update_failed_title)
}

/** 仅用于人类可读的下载进度；版本和完整性判断仍使用原始字节数。 */
internal fun formatBytes(value: Long): String {
    val safeValue = value.coerceAtLeast(0L)
    if (safeValue < 1_024L) return "$safeValue B"
    val units = listOf("KB", "MB", "GB")
    var amount = safeValue.toDouble()
    var unitIndex = -1
    while (amount >= 1_024.0 && unitIndex < units.lastIndex) {
        amount /= 1_024.0
        unitIndex += 1
    }
    return String.format(Locale.US, "%.1f %s", amount, units[unitIndex])
}
