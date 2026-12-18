package com.nanobot.android.feature.settings

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.nanobot.android.core.designsystem.NanobotGroupedSurface
import com.nanobot.android.core.designsystem.NanobotStatusLabel
import com.nanobot.android.core.designsystem.NanobotStatusTone
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotNavigationRow
import com.nanobot.android.core.designsystem.NanobotSectionHeader

/** Settings 页面分组、行、说明块与基础表单布局。 */
/** Settings 页面共享表单组件，避免各能力页重复视觉和输入规则。 */
@Composable
internal fun OpenSectionPage(
    title: String,
    description: String,
    icon: ImageVector,
    onOpen: () -> Unit,
) {
    SettingsGroup(title) {
        EmptySettingsRow(
            icon = icon,
            title = stringResource(R.string.settings_open_item, title),
            subtitle = description,
            action = stringResource(R.string.settings_open),
            onClick = onOpen,
        )
    }
}

@Composable
internal fun SettingsGroup(
    title: String,
    grouped: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 页面主画布和分组只使用两级表面色。宽屏导航直接落在画布上，选中行复用分组的底色。
    NanobotSectionHeader(text = title)
    if (grouped) {
        NanobotGroupedSurface(color = MaterialTheme.colorScheme.surfaceContainerLow, content = content)
    } else {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
internal fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    value: String? = null,
    selected: Boolean = false,
    showChevron: Boolean = true,
    leadingProvider: String? = null,
    valueLogoProvider: String? = null,
    showBrandLogos: Boolean = false,
    onClick: (() -> Unit)? = null,
    /** 可选的尾部操作，避免为了增加编辑/排序按钮而改变整行点击语义。 */
    trailingContent: (@Composable () -> Unit)? = null,
    supportingStatus: Pair<String, NanobotStatusTone>? = null,
    // 首页可传入同一套 WebUI 导向图标，既有详情行沿用原默认图标。
    chevronIcon: ImageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
) {
    NanobotNavigationRow(
        headline = title,
        headlineMaxLines = 2,
        // 选中导航项与会话侧栏统一为 12dp 中性圆角，仍向读屏暴露 selected 语义。
        modifier = if (selected) {
            Modifier.clip(RoundedCornerShape(12.dp)).semantics { this.selected = true }
        } else Modifier,
        supportingText = subtitle,
        supportingContent = supportingStatus?.let { (label, tone) ->
            // 状态作为 Gateway 地址或分类的附属信息，避免健康状态的色块抢占选中态。
            { NanobotStatusLabel(label = label, tone = tone, showContainer = false) }
        },
        selected = selected,
        // 选中导航行与会话侧栏共用次级容器色，页面卡片继续使用低阶表面。
        selectedSurfaceColor = MaterialTheme.colorScheme.secondaryContainer,
        onClick = onClick,
        leadingContent = {
            if (!leadingProvider.isNullOrBlank()) {
                ProviderMark(
                    provider = leadingProvider,
                    showBrandLogos = showBrandLogos,
                    size = ProviderMarkSize.LIST,
                    fallbackIcon = icon,
                )
            } else {
                // 普通 Settings 图标保持裸图标，选中时切换为 onSecondaryContainer 以保持对比。
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (
                    !valueLogoProvider.isNullOrBlank() &&
                        showBrandLogos &&
                        providerBrand(valueLogoProvider) != null
                ) {
                    ProviderMark(
                        provider = valueLogoProvider,
                        showBrandLogos = true,
                        size = ProviderMarkSize.PICKER,
                        fallbackIcon = icon,
                        hideWhenUnavailable = true,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                if (!value.isNullOrBlank()) {
                    Text(
                        text = value,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                trailingContent?.let {
                    Spacer(Modifier.width(4.dp))
                    it()
                }
                if (showChevron) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = chevronIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

@Composable
internal fun EmptySettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    action: String? = null,
    onClick: (() -> Unit)? = null,
) {
    SettingsRow(
        icon = icon,
        title = title,
        subtitle = subtitle,
        value = action,
        showChevron = onClick != null,
        onClick = onClick,
    )
}

@Composable
internal fun PreferenceBlock(
    title: String,
    description: String?,
    content: (@Composable () -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        // 加载中的标题已说明状态，不再预留用于结果说明的空行。
        if (description != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                description,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (content != null) {
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

/**
 * 左右分栏自适应设置操作行。
 *
 * 在常规宽度与正常字阶下，将“标题/状态说明（左侧）”和“单行操作按钮/开关/分段控件（右侧）”
 * 水平排布在同一行，消除大块空白浪费；仅当容器过窄或用户开启超大字体时才自动折行为上下排布，
 * 避免长按钮文案被截断或挤压左侧阅读区。
 */
@Composable
internal fun SettingsActionRow(
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    minHorizontalWidth: Dp = 360.dp,
    infoContent: @Composable ColumnScope.() -> Unit,
    actionContent: (@Composable () -> Unit)? = null,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        val fontScale = LocalDensity.current.fontScale
        val inline = actionContent != null && maxWidth >= minHorizontalWidth && fontScale < 1.35f
        if (inline) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leadingIcon?.let { icon ->
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    content = infoContent,
                )
                actionContent()
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    leadingIcon?.let { icon ->
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        content = infoContent,
                    )
                }
                actionContent?.let { action ->
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        action()
                    }
                }
            }
        }
    }
}

@Composable
internal fun FormSettingRow(
    title: String,
    description: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
        )
        if (!description.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = description,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(11.dp))
        content()
    }
}

@Composable
internal fun ReadOnlyFormRow(title: String, value: String) {
    FormSettingRow(title) {
        Text(
            text = value,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PillPicker(
    value: String,
    options: List<Pair<String, String>>,
    showProviderLogos: Boolean = false,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentLabel =
        options.firstOrNull { it.first == value }?.second ?: value.ifBlank { stringResource(R.string.settings_select) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (options.isNotEmpty()) expanded = !expanded },
        modifier = Modifier.fillMaxWidth().widthIn(max = 360.dp),
    ) {
        OutlinedTextField(
            value = currentLabel,
            onValueChange = {},
            readOnly = true,
            enabled = options.isNotEmpty(),
            singleLine = true,
            modifier =
                Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth(),
            textStyle = MaterialTheme.typography.bodyMedium,
            leadingIcon =
                if (showProviderLogos && value.isNotBlank()) {
                    {
                        ProviderMark(
                            provider = value,
                            showBrandLogos = true,
                            size = ProviderMarkSize.PICKER,
                            fallbackIcon = Icons.Outlined.Dns,
                        )
                    }
                } else {
                    null
                },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 320.dp),
        ) {
            options.forEach { (optionValue, label) ->
                DropdownMenuItem(
                    leadingIcon =
                        if (showProviderLogos) {
                            {
                                ProviderMark(
                                    provider = optionValue,
                                    showBrandLogos = true,
                                    size = ProviderMarkSize.PICKER,
                                    fallbackIcon = Icons.Outlined.Dns,
                                )
                            }
                        } else {
                            null
                        },
                    text = { Text(label, style = MaterialTheme.typography.bodyMedium) },
                    trailingIcon = {
                        if (optionValue == value) {
                            Icon(
                                Icons.Rounded.Check,
                                null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelected(optionValue)
                    },
                )
            }
        }
    }
}
