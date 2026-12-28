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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotNavigationRow
import com.nanobot.android.core.designsystem.NanobotSectionHeader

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
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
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
