package com.nanobotkt.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobotkt.core.designsystem.NanobotStatusLabel
import com.nanobotkt.core.designsystem.NanobotStatusTone

/**
 * 首页只接收手机端常用操作，避免把服务端管理页重新接入首页；
 * Gateway 诊断与版本检查仍由管理页负责，客户端更新仍走原有独立流程。
 */
@Composable
internal fun SettingsHomePage(
    connectionStatus: String,
    gatewayEndpoint: String,
    onReconnect: () -> Unit,
    onManageGateway: () -> Unit,
    onOpenAppearance: () -> Unit,
    appUpdateState: AppUpdateUiState,
    onOpenAppUpdate: () -> Unit,
    onLogout: () -> Unit,
    selectedSection: String? = null,
) {
    var confirmLogout by rememberSaveable { mutableStateOf(false) }
    // 宽窗右栏已经展示地址和恢复操作，左栏只保留可扫描的导航与连接状态。
    if (selectedSection != null) {
        SettingsRow(
            icon = Icons.Outlined.Dns,
            title = stringResource(R.string.settings_gateway),
            // 左栏保留健康状态，右栏继续展示当前地址和恢复操作。
            selected = selectedSection == SETTINGS_SECTION_SYSTEM,
            supportingStatus = gatewayConnectionPresentation(connectionStatus),
            showChevron = false,
            onClick = onManageGateway,
        )
    } else GatewaySummaryCard(
        connectionStatus = connectionStatus,
        gatewayEndpoint = gatewayEndpoint,
        onReconnect = onReconnect,
        onManage = onManageGateway,
    )

    GroupSpacer(16.dp)
    SettingsGroup(stringResource(R.string.settings_group_general)) {
        SettingsRow(
            icon = Icons.Outlined.Palette,
            title = stringResource(R.string.settings_appearance),
            subtitle = stringResource(R.string.settings_appearance_summary),
            selected = selectedSection == SETTINGS_SECTION_APPEARANCE,
            showChevron = selectedSection == null,
            onClick = onOpenAppearance,
        )
        if (selectedSection == null) CardDivider()
        // App 更新是客户端自身能力，必须与既有 Gateway 版本检查分开，避免新增入口时
        // 意外移除服务端版本信息和更新检查功能。
        SettingsRow(
            icon = Icons.Outlined.SystemUpdate,
            title = stringResource(R.string.settings_check_app_update),
            subtitle =
                appUpdateStatusLabel(appUpdateState.status) ?: stringResource(
                    R.string.settings_current_app_version,
                    appUpdateState.current.versionName,
                    appUpdateState.current.channel.displayName,
                ),
            showChevron = selectedSection == null,
            onClick = onOpenAppUpdate,
        )
    }

    GroupSpacer(16.dp)
    SettingsGroup(stringResource(R.string.settings_group_account)) {
        // 退出仍是账户操作，沿用普通行的点击语义，视觉层级与日常导航一致。
        SettingsRow(
            icon = Icons.AutoMirrored.Rounded.Logout,
            title = stringResource(R.string.settings_log_out),
            showChevron = false,
            onClick = { confirmLogout = true },
        )
    }
    // 退出会立即清理本地草稿和登录状态，取消或返回只关闭确认框。
    if (confirmLogout) AlertDialog(
        onDismissRequest = { confirmLogout = false },
        title = { Text(stringResource(R.string.settings_log_out)) },
        text = { Text(stringResource(R.string.settings_log_out_confirmation)) },
        confirmButton = {
            TextButton(onClick = {
                confirmLogout = false
                onLogout()
            }) {
                Text(stringResource(R.string.settings_log_out), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = { confirmLogout = false }) {
                Text(stringResource(R.string.settings_cancel))
            }
        },
    )
}

/**
 * Settings 首页只展示简短更新摘要，完整版本和日志统一放在更新对话框中。
 *
 * 更新状态对象属于稳定业务模型，不能把某一种语言写进模型；这里在 Compose 展示边界
 * 根据当前 Locale 解析文案，语言切换后首页状态会与其他设置项一起立即重组。
 */
@Composable
internal fun appUpdateStatusLabel(status: AppUpdateStatus): String? =
    when (status) {
        AppUpdateStatus.Idle -> null
        AppUpdateStatus.Checking -> stringResource(R.string.settings_update_checking)
        AppUpdateStatus.UpToDate -> stringResource(R.string.settings_update_up_to_date)
        is AppUpdateStatus.UpdateAvailable ->
            stringResource(R.string.settings_update_found, status.update.versionName)
        is AppUpdateStatus.Downloading ->
            status.progress.fraction?.let { fraction ->
                stringResource(
                    R.string.settings_update_downloading_percent,
                    (fraction * 100).toInt(),
                )
            } ?: stringResource(R.string.settings_update_downloading)
        is AppUpdateStatus.Downloaded -> stringResource(R.string.settings_update_waiting_install)
        is AppUpdateStatus.Installing -> stringResource(R.string.settings_update_installing)
        is AppUpdateStatus.Error -> stringResource(R.string.settings_update_retry_available)
    }

/**
 * 统一清理 Gateway 展示值，并强制调用方提供当前 Locale 对应的空值文案。
 *
 * 这里刻意不提供英文默认参数：所有 Compose 调用点都必须显式传入字符串资源，避免后续新增调用时
 * 在中文界面静默泄漏英文；同时不猜测或回退到服务端内部监听地址。
 */
internal fun gatewayEndpointLabel(
    gatewayEndpoint: String,
    emptyLabel: String,
): String = gatewayEndpoint.trim().trimEnd('/').ifBlank { emptyLabel }

/** Settings 首页顶部只展示用户做判断所需的连接摘要。 */
@Composable
private fun GatewaySummaryCard(
    connectionStatus: String,
    gatewayEndpoint: String,
    onReconnect: () -> Unit,
    onManage: () -> Unit,
) {
    val gateway = gatewayEndpointLabel(
        gatewayEndpoint = gatewayEndpoint,
        emptyLabel = stringResource(R.string.settings_gateway_endpoint_unavailable),
    )
    val statusPresentation = gatewayConnectionPresentation(connectionStatus)

    val canReconnect = statusPresentation.second == NanobotStatusTone.Error ||
        statusPresentation.second == NanobotStatusTone.Neutral
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        // 摘要整行进入管理页，地址和连接状态在同一阅读列。恢复操作另占独立触控区域，
        // 避免点重连时误进管理页；健康状态不预留一整行操作空白。
        ListItem(
            modifier = Modifier.clickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.settings_manage),
                onClick = onManage,
            ),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Dns, contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                }
            },
            headlineContent = {
                Text(
                    stringResource(R.string.settings_gateway_connection),
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            supportingContent = {
                Column(
                    Modifier.padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = gateway,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NanobotStatusLabel(label = statusPresentation.first, tone = statusPresentation.second)
                }
            },
            trailingContent = {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )
        if (canReconnect) {
            CardDivider()
            TextButton(
                onClick = onReconnect,
                modifier = Modifier.align(Alignment.End).padding(horizontal = 12.dp, vertical = 2.dp),
            ) {
                Text(stringResource(R.string.settings_reconnect))
            }
        }
    }
}

@Composable
internal fun gatewayConnectionPresentation(connectionStatus: String): Pair<String, NanobotStatusTone> {
    // connectionStatus 是 app 组合根传入的稳定英文状态值。这里一次完成显示文案与产品语义映射，
    // 避免状态点、文字和容器色分别判断后出现“显示连接中但使用错误色”的分叉。
    return when {
        connectionStatus.equals("Connected", ignoreCase = true) ->
            stringResource(R.string.settings_connection_connected) to NanobotStatusTone.Success
        connectionStatus.equals("Connecting", ignoreCase = true) ||
            connectionStatus.equals("Reconnecting", ignoreCase = true) ->
            stringResource(R.string.settings_connection_connecting) to NanobotStatusTone.Warning
        connectionStatus.equals("Disconnected", ignoreCase = true) ||
            connectionStatus.equals("Connection error", ignoreCase = true) ->
            stringResource(R.string.settings_connection_disconnected) to NanobotStatusTone.Error
        else ->
            stringResource(R.string.settings_connection_unknown) to NanobotStatusTone.Neutral
    }
}
