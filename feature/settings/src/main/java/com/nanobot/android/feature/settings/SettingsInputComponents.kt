package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowCircleUp
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotThemeDefaults

/** Gateway 版本行同时展示当前版本、检查状态和服务端返回的更新结果。 */
@Composable
internal fun VersionCheckRow(
    version: String,
    updateText: String?,
    checked: Boolean,
    checking: Boolean,
    onCheckVersion: () -> Unit,
) {
    val status = updateText ?: if (checked) stringResource(R.string.settings_you_are_up_to_date) else null
    // 左侧展示版本号与检查结果，右侧紧跟“检查更新”操作按钮，避免在宽屏上上下堆叠浪费空间。
    SettingsActionRow(
        leadingIcon = Icons.Outlined.Info,
        minHorizontalWidth = 300.dp,
        infoContent = {
            Text(text = stringResource(R.string.settings_version), style = MaterialTheme.typography.titleMedium)
            Text(
                text = if (version == "nanobot") version else "v$version",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (status != null) {
                Text(
                    text = status,
                    color =
                        if (updateText != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            // “已是最新版本”是成功结果，使用统一 Success 状态色；有可用更新时
                            // 仍保留 primary，表示一个可继续执行的产品动作。
                            NanobotThemeDefaults.statusColors.success
                        },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        actionContent = {
            // Gateway 的版本检查沿用连接管理的中性描边，进度与文字使用同一前景色。
            OutlinedButton(
                onClick = onCheckVersion,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                enabled = !checking,
                shape = CircleShape,
            ) {
                if (checking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_checking_ellipsis))
                } else {
                    Icon(
                        imageVector = Icons.Outlined.ArrowCircleUp,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.settings_check_for_updates))
                }
            }
        },
    )
}
