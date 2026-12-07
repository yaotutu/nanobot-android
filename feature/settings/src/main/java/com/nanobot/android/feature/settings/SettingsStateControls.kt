package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotRowDivider

/** 保存状态、分段选择、开关与通用间距组件。 */
@Composable
internal fun SettingsSaveFooter(
    dirty: Boolean,
    saving: Boolean,
    pendingRestart: Boolean = false,
    disabledMessage: String? = null,
    error: String? = null,
    onSave: () -> Unit,
) {
    // 没有待保存内容时收起操作区，只保留需要用户关注的错误或重启提示。
    val message = error ?: disabledMessage ?: when {
        dirty -> stringResource(R.string.settings_save_restart_ready)
        pendingRestart -> stringResource(R.string.settings_saved_restart_ready)
        else -> null
    }
    if (!dirty && !saving && message == null) return

    CardDivider()
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp)) {
        if (message != null) {
            Text(
                text = message,
                color = if (error != null || disabledMessage != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (!dirty && !saving) return@Column
        if (message != null) Spacer(Modifier.height(12.dp))
        Button(
            onClick = onSave,
            enabled = dirty && !saving && disabledMessage == null,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
        ) {
            if (saving) {
                // 进度指示器继承 Button 的 contentColor，确保在主题、禁用和动态配色下
                // 均由 Material 3 状态层自动维持对比度。
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = androidx.compose.material3.LocalContentColor.current,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text =
                    if (saving) {
                        stringResource(R.string.settings_saving)
                    } else {
                        stringResource(R.string.settings_save)
                    }
            )
        }
    }
}

internal fun List<Pair<String, String>>.withCurrent(value: String): List<Pair<String, String>> =
    if (value.isBlank() || any { it.first == value }) this else listOf(value to value) + this

/**
 * Material 3 单选分段按钮。
 *
 * 这里保留索引式接口以避免配置页改动业务状态模型；视觉、选择指示和最小触控目标全部交由
 * SegmentedButton 处理，不再手工拼接 Surface、阴影和圆角。
 */
@Composable
internal fun SegmentedSetting(
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
) {
    SingleChoiceSegmentedButtonRow {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = index == selectedIndex,
                onClick = { onSelected(index) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                label = {
                    Text(
                        text = option,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
            )
        }
    }
}

/** 使用原生 Switch 统一轨道、拇指、状态层、动画和无障碍开关语义。 */
@Composable
internal fun ToggleSetting(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(checked = checked, onCheckedChange = onCheckedChange)
}

@Composable
internal fun CardDivider() {
    // 保留既有调用名以控制改动范围，实际分隔线统一使用设计系统的正文缩进规则。
    NanobotRowDivider()
}

@Composable
internal fun GroupSpacer(height: androidx.compose.ui.unit.Dp = 24.dp) {
    Spacer(Modifier.height(height))
}

/**
 * 缩短工作区路径时由调用方显式提供空值文案，避免纯格式化函数隐式回退到英文。
 *
 * 该函数不读取 Compose Locale，也不持有 Android Context；本地化边界由调用方负责，因而可以保持
 * 纯函数、便于单元测试，并避免非 Compose 调用在不同语言下得到不一致结果。
 */
internal fun shortPath(
    path: String?,
    emptyLabel: String,
): String {
    if (path.isNullOrBlank()) return emptyLabel
    if (path.length <= 30) return path
    return "…${path.takeLast(28)}"
}

@Composable
internal fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    // 透明容器色继承外层 NanobotGroupedSurface 的纯白/深阶分组底色，避免绘制出突兀矩形块。
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        leadingContent = {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    )
}
