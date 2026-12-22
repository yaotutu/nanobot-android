package com.nanobot.android.feature.chat.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import com.nanobot.android.core.transport.TransportStatus
import com.nanobot.android.feature.chat.R

/** 聊天顶栏保持单行。详情按钮统一承接完整连接状态与模型切换，给会话标题留足空间。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatTopStatusBar(
    title: String,
    transportStatus: TransportStatus,
    onOpenDrawer: (() -> Unit)?,
    onOpenSessionInfo: () -> Unit,
    modifier: Modifier = Modifier,
    networkAvailable: Boolean = true,
) {
    val connection = resolveConnectionStatus(transportStatus)
    val colors = MaterialTheme.colorScheme
    val warningColor = NanobotThemeDefaults.statusColors.warning
    // 设备离线优先于传输状态。用主题警告色区分仍在连接的状态，用错误色提示已失去连接。
    val connectionNotice = when {
        !networkAvailable -> R.string.chat_top_status_offline to colors.error
        transportStatus == TransportStatus.RECONNECTING -> R.string.chat_top_status_reconnecting to warningColor
        connection == ChatConnectionStatus.CONNECTING -> R.string.chat_top_status_connecting to warningColor
        connection == ChatConnectionStatus.DISCONNECTED -> R.string.chat_top_status_disconnected to colors.error
        else -> null
    }
    CenterAlignedTopAppBar(
        modifier = modifier,
        expandedHeight = NanobotThemeDefaults.singleLineTopBarHeight,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = colors.surface,
            scrolledContainerColor = colors.surface,
        ),
        title = {
            // 标题独立于状态，长标题截断时保留两侧操作的触控区域。
            Text(
                text = title.ifBlank { stringResource(R.string.conversation_list_title) },
                modifier = Modifier.padding(horizontal = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            // 手势入口不易被新用户发现，也缺少无障碍语义；保留左上角 Menu 作为稳定兜底。
            // navigationIcon 会由 TopAppBar 统一处理 inset 与触控目标，不额外手写宽度。
            // 常驻列表已可访问，避免宽窗提供一个没有动作的菜单按钮。
            if (onOpenDrawer != null) IconButton(onClick = onOpenDrawer) {
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = stringResource(R.string.open_navigation),
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        actions = {
            connectionNotice?.let { (labelRes, labelColor) ->
                // 提示占用操作区的横向空间。限制译文宽度和行数，长标题仍可截断，顶栏高度与详情热区不随状态改变。
                Text(
                    text = stringResource(labelRes),
                    modifier = Modifier.widthIn(max = 120.dp).semantics {
                        liveRegion = LiveRegionMode.Polite
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = labelColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onOpenSessionInfo) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = stringResource(R.string.session_info_title),
                    modifier = Modifier.size(22.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
        },
    )
}

/** 会话详情展示完整状态，并优先说明设备本身的网络情况。 */
@Composable
internal fun connectionStatusLabel(status: TransportStatus, networkAvailable: Boolean = true): String =
    when {
        !networkAvailable -> stringResource(R.string.connection_status_offline)
        status == TransportStatus.IDLE -> stringResource(R.string.connection_status_idle)
        status == TransportStatus.CONNECTING -> stringResource(R.string.connection_status_connecting)
        status == TransportStatus.RECONNECTING -> stringResource(R.string.chat_status_reconnecting)
        status == TransportStatus.OPEN -> stringResource(R.string.connection_status_connected)
        else -> stringResource(R.string.connection_status_disconnected)
    }

/** 保留给输入区等现有组件使用的通用轻量标签。 */
@Composable
internal fun StatusLabel(text: String, color: Color, containerColor: Color) {
    Surface(shape = MaterialTheme.shapes.small, color = containerColor, contentColor = color) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }
}
