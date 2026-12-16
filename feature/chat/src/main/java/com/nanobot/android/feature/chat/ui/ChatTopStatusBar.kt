package com.nanobot.android.feature.chat.ui

import com.nanobot.android.feature.chat.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import com.nanobot.android.core.transport.TransportStatus

/**
 * 聊天页顶部保留一个显式导航入口和当前会话信息。
 * Workspace、模型和自动化都属于低频会话信息，统一由右侧详情按钮打开，标题只展示名称。连接正常时顶部完全
 * 不渲染状态；只有连接中或断开时，才在标题下显示状态。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatTopStatusBar(
    title: String,
    transportStatus: TransportStatus,
    onOpenDrawer: (() -> Unit)?,
    onOpenSessionInfo: () -> Unit,
    modifier: Modifier = Modifier,
    networkAvailable: Boolean = true,
    onOpenConnectionSettings: (() -> Unit)? = null,
) {
    val connection = resolveConnectionStatus(transportStatus)
    // 系统网络不可用优先于瞬时的 WebSocket 状态，避免把设备离线归因于 Gateway。
    val deviceOffline = !networkAvailable
    val showConnectionStatus = deviceOffline || connection == ChatConnectionStatus.CONNECTING ||
        connection == ChatConnectionStatus.DISCONNECTED
    val recovery = onOpenConnectionSettings.takeIf { deviceOffline || connection == ChatConnectionStatus.DISCONNECTED }
    val touchTarget = NanobotThemeDefaults.spacing.touchTarget
    val typography = MaterialTheme.typography
    // 连接提示出现时才计算额外的第二行空间；正常会话与旁边的会话栏对齐。
    val titleBlockHeight = with(LocalDensity.current) {
        typography.titleMedium.lineHeight.toDp() + if (showConnectionStatus) {
            maxOf(typography.labelSmall.lineHeight.toDp() + 4.dp, if (recovery != null) touchTarget else 0.dp) + 2.dp
        } else {
            0.dp
        }
    }
    CenterAlignedTopAppBar(
        modifier = modifier,
        // 状态栏安全区仍由 TopAppBar 单独处理，下面只定义应用内容行高度。
        expandedHeight = maxOf(
            NanobotThemeDefaults.singleLineTopBarHeight,
            if (showConnectionStatus) maxOf(64.dp, titleBlockHeight + 8.dp) else 0.dp,
        ),
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surface,
        ),
        title = {
            // 居中对齐标题与连接异常状态药丸，修复旧版副标题相对主标题左偏的问题。
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // 标题只显示名称；长标题截断时，右侧详情按钮仍保持独立触控区域。
                Text(
                    text = title.ifBlank { stringResource(R.string.conversation_list_title) },
                    modifier = Modifier.padding(horizontal = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // 异常状态使用语义药丸标识并启用礼貌播报，同时避免常驻闪烁。
                if (showConnectionStatus) {
                    val statusColors = NanobotThemeDefaults.statusColors
                    val gatewayDisconnected = !deviceOffline && connection == ChatConnectionStatus.DISCONNECTED
                    val containerColor = if (gatewayDisconnected) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        statusColors.warningContainer
                    }
                    val contentColor = if (gatewayDisconnected) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        statusColors.onWarningContainer
                    }
                    val statusLabel = connectionStatusLabel(transportStatus, networkAvailable)
                    // 仅异常状态进入诊断页；设备离线时也说明原因，不提供一个必定无效的重连按钮。
                    Box(
                        modifier = if (recovery != null) {
                            Modifier
                                .heightIn(min = touchTarget)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = stringResource(R.string.connection_open_settings),
                                    onClick = recovery,
                                )
                        } else Modifier,
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(shape = CircleShape, color = containerColor, contentColor = contentColor) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = statusLabel,
                                    modifier = Modifier.weight(1f, fill = false).semantics {
                                        liveRegion = LiveRegionMode.Polite
                                    },
                                    style = typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (recovery != null) {
                                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }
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
            // 详情仍复用原来的会话面板，在宽窗和窄窗使用同一个入口。
            IconButton(onClick = onOpenSessionInfo) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = stringResource(R.string.session_info_title),
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

/** 详情和顶部异常提示共用本地化状态文案。 */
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
