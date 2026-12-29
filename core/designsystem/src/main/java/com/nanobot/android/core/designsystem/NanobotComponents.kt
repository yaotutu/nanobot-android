package com.nanobot.android.core.designsystem

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DockedSearchBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Nanobot 跨 Feature 的业务状态语义。
 *
 * 该枚举描述产品状态而不是组件外观：Active/Error 复用 Material 角色，Success/Warning 使用主题扩展，
 * Neutral 只表达普通元数据。Feature 应先判断业务语义，再选择 tone，禁止按“哪个颜色好看”传值。
 */
enum class NanobotStatusTone {
    Neutral,
    Active,
    Success,
    Warning,
    Error,
}

@Immutable
private data class ResolvedStatusColors(
    val foreground: Color,
    val container: Color,
)

/** 统一产品 Section 标题；采用克制的次级中性色，对齐 WebUI 分组小标题，避免深黑色标题抢夺正文视觉重心。 */
@Composable
fun NanobotSectionHeader(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        // 分组不仅用于视觉分层，读屏用户也能用标题导航跳到目标分组。
        modifier = modifier
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)
            .semantics { heading() },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * 返回卡片/分组容器在 `surfaceContainerLow` 画布上的自适应背景色。
 *
 * 浅色下采用纯白 `surfaceContainerLowest`，深色下采用抬升一阶的 `surfaceContainerHigh`，
 * 确保深色模式的设置分组、登录卡片与摘要面板保持“向上浮起”而不是凹陷成纯黑块。
 */
@Composable
fun nanobotElevatedGroupColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) {
        MaterialTheme.colorScheme.surfaceContainerLowest
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }

/**
 * Android 16 Material 3 Expressive 分组容器。
 *
 * 在 `surfaceContainerLow` 页面底色上使用自适应抬升的圆角表面承载同组设置项，
 * 既能清晰收束同组条目，又避免每行套独立 Card 或多层阴影嵌套。
 */
@Composable
fun NanobotGroupedSurface(
    modifier: Modifier = Modifier,
    // 设置页使用同一中性底色承载分组和导航选中态；其他页面可沿用原有抬升表面。
    color: Color = nanobotElevatedGroupColor(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = color,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content,
        )
    }
}

/**
 * 统一的 Material 3 列表搜索入口。
 *
 * 组件直接组合标准 DockedSearchBar 和 SearchBarDefaults.InputField，仅固定 Nanobot 列表页共用的
 * 搜索图标、清除动作与折叠态。调用方可传入 `containerColor`，使搜索框在侧栏低底色上保持清晰明暗对比；
 * 同时继续持有 TextFieldState，从 state.text 派生过滤结果。焦点修饰符放在输入控件上，
 * 由调用页决定何时请求焦点。清除默认只更新文本。可收起的搜索传入空白时的关闭标签，
 * 让同一个尾部按钮在有无关键词时都可用，关闭与清除共用调用页提供的动作。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NanobotSearchBar(
    state: TextFieldState,
    placeholder: String,
    clearContentDescription: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    onSearch: (String) -> Unit = {},
    inputModifier: Modifier = Modifier,
    onClear: () -> Unit = state::clearText,
    closeContentDescriptionWhenEmpty: String? = null,
) {
    // 固定的筛选框只在有内容时显示清除按钮；可收起的搜索始终保留退出入口及对应语义。
    val trailingDescription = if (state.text.isNotEmpty()) {
        clearContentDescription
    } else {
        closeContentDescriptionWhenEmpty
    }
    DockedSearchBar(
        inputField = {
            SearchBarDefaults.InputField(
                state = state,
                modifier = inputModifier,
                onSearch = onSearch,
                expanded = false,
                // 本地列表过滤不渲染建议面板，焦点变化不能把空的结果浮层展开。
                onExpandedChange = {},
                placeholder = { Text(placeholder) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                    )
                },
                trailingIcon =
                    if (trailingDescription != null) {
                        {
                            IconButton(onClick = onClear) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = trailingDescription,
                                )
                            }
                        }
                    } else {
                        null
                    },
            )
        },
        expanded = false,
        onExpandedChange = {},
        modifier = modifier,
        shape = CircleShape,
        tonalElevation = 0.dp,
        colors = SearchBarDefaults.colors(containerColor = containerColor),
        content = {},
    )
}

/**
 * Nanobot 的平面导航行组合。
 *
 * ListItem 的排版、状态层和触控语义仍由 Material 3 提供；本组合仅统一普通行透明、选中行 tonal、
 * 单行标题和最多两行摘要的产品规则。选中态同步切换主标题字重与前景色，确保与 `secondaryContainer`
 * 保持足够对比度并建立清晰的导航焦点。
 */

@Composable
fun NanobotNavigationRow(
    headline: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    // 设置导航容许多行标题，其他使用者可保持原有的一行密度。
    headlineMaxLines: Int = 1,
    // 允许状态明确使用语义颜色，普通导航仍用默认支持文字排版。
    supportingContent: (@Composable () -> Unit)? = null,
    // 默认继续使用次要容器。Settings 与分组共用表面色时，也使用对应的表面前景色。
    selectedSurfaceColor: Color? = null,
) {
    val interactiveModifier = modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 56.dp)
        .then(
            if (onClick != null) {
                Modifier.clickable(enabled = enabled, onClick = onClick)
            } else {
                Modifier
            },
        )

    val selectedForeground = if (selectedSurfaceColor == null) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val resolvedHeadlineColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        selected -> selectedForeground
        else -> MaterialTheme.colorScheme.onSurface
    }
    val resolvedSupportingColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
        selected -> selectedForeground.copy(alpha = 0.78f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    ListItem(
        // 宽窗设置的选中项同时交给读屏播报；普通跳转行不产生无意义的“未选中”状态。
        modifier = if (selected) interactiveModifier.semantics { this.selected = true } else interactiveModifier,
        colors = ListItemDefaults.colors(
            containerColor = if (selected) {
                selectedSurfaceColor ?: MaterialTheme.colorScheme.secondaryContainer
            } else {
                Color.Transparent
            },
            headlineColor = resolvedHeadlineColor,
            supportingColor = resolvedSupportingColor,
            leadingIconColor = if (selected) {
                selectedForeground
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        ),
        headlineContent = {
            Text(
                text = headline,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = headlineMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = supportingContent ?: supportingText?.takeIf(String::isNotBlank)?.let { text ->
            {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        leadingContent = leadingContent,
        trailingContent = trailingContent,
    )
}

/**
 * 小型只读状态标签。它不是 FilterChip：没有点击和筛选语义，只用“状态点 + 文字”表达当前事实，
 * 因而不会让能力列表充满可交互但实际不可点击的 Chip。
 */
@Composable
fun NanobotStatusLabel(
    label: String,
    tone: NanobotStatusTone,
    modifier: Modifier = Modifier,
    showContainer: Boolean = true,
) {
    // 紧凑连接摘要直接落在页面表面上，因此无底色模式使用面向普通表面的语义色。
    // 保留圆点和状态文字，让主题切换或色觉差异都不会影响状态判读。
    val colors = if (showContainer) resolveStatusColors(tone) else {
        val scheme = MaterialTheme.colorScheme
        val status = NanobotThemeDefaults.statusColors
        ResolvedStatusColors(
            foreground = when (tone) {
                NanobotStatusTone.Neutral -> scheme.onSurfaceVariant
                NanobotStatusTone.Active, NanobotStatusTone.Warning -> status.warning
                NanobotStatusTone.Success -> status.success
                NanobotStatusTone.Error -> scheme.error
            },
            container = Color.Transparent,
        )
    }
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = colors.container,
        contentColor = colors.foreground,
    ) {
        Row(
            modifier = if (showContainer) Modifier.padding(horizontal = 10.dp, vertical = 5.dp) else Modifier,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(7.dp)) {
                Surface(
                    modifier = Modifier.matchParentSize(),
                    shape = CircleShape,
                    color = colors.foreground,
                ) {}
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                // 健康连接只用绿色圆点提示；文字沿用普通说明色，异常状态仍有着色文字。
                color = if (!showContainer && tone == NanobotStatusTone.Success) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    colors.foreground
                },
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * 首页或详情页顶部的紧凑摘要容器。使用 M3E 24dp 圆角与 `surfaceContainerLowest` 形成层次，
 * 不承担业务结构，从而避免 Feature 再出现“高亮卡片中嵌套卡片”的层级竞争。
 */
@Composable
fun NanobotSummarySurface(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = nanobotElevatedGroupColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/**
 * 统一空状态的内容层级；支持可选 icon 插槽以承载品牌标记或功能图标，
 * 插图和业务操作仍由具体 Feature 决定，避免形成万能空页面。
 */
@Composable
fun NanobotEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    icon: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        icon?.let { badgeIcon ->
            Surface(
                modifier = Modifier.size(60.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    badgeIcon()
                }
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        description?.takeIf(String::isNotBlank)?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * 统一可恢复错误状态。错误信息与恢复动作被放在同一区域，但不伪造错误原因；Feature 仍需传入
 * 后端或本地状态层提供的真实信息。没有恢复能力时省略 onRetry，而不是显示无效按钮。
 */
@Composable
fun NanobotErrorState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    retryLabel: String = "重试",
    onRetry: (() -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        icon?.let { badgeIcon ->
            Surface(
                modifier = Modifier.size(56.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    badgeIcon()
                }
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
        message?.takeIf(String::isNotBlank)?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        onRetry?.let { retry ->
            FilledTonalButton(onClick = retry, shape = CircleShape) {
                Text(retryLabel)
            }
        }
    }
}

/** 分组列表的统一内缩分隔线，保持轻量边界同时避免视觉噪点。 */
@Composable
fun NanobotRowDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
    )
}

@Composable
private fun resolveStatusColors(tone: NanobotStatusTone): ResolvedStatusColors {
    val scheme = MaterialTheme.colorScheme
    val status = NanobotThemeDefaults.statusColors
    return when (tone) {
        NanobotStatusTone.Neutral -> ResolvedStatusColors(
            foreground = scheme.onSurfaceVariant,
            container = scheme.surfaceContainerHigh,
        )
        // Active 运行/活跃状态保持 Nanobot 暖琥珀橙容器语义，与青绿链接及正常中性界面明确区分。
        NanobotStatusTone.Active -> ResolvedStatusColors(
            foreground = status.onWarningContainer,
            container = status.warningContainer,
        )
        NanobotStatusTone.Success -> ResolvedStatusColors(
            foreground = status.onSuccessContainer,
            container = status.successContainer,
        )
        NanobotStatusTone.Warning -> ResolvedStatusColors(
            foreground = status.onWarningContainer,
            container = status.warningContainer,
        )
        NanobotStatusTone.Error -> ResolvedStatusColors(
            foreground = scheme.onErrorContainer,
            container = scheme.errorContainer,
        )
    }
}
