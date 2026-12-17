package com.nanobot.android

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nanobot.android.feature.sidebar.ConversationListItem
import kotlinx.coroutines.delay
import com.nanobot.android.core.designsystem.NanobotThemeDefaults

/** Material 3 Emphasized 减速曲线：滑出到位干脆顺滑且零过冲，防止右侧平直边从屏幕边缘弹出缝隙。 */
private val EdgeEmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

/** Material 3 Emphasized 加速曲线：收起回右边缘时前稳后快、顺畅贴合。 */
private val EdgeEmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

/**
 * 右侧贴边未读/运行提醒（形态 A：逐条从右边缘滑出的中性卡片栈）。
 *
 * 动效与排版要点：
 * - 右边缘锚点容器固定使用 [Alignment.CenterEnd]：把手、预览卡与卡片栈尺寸切换时锚定在同一右缘，
 *   避免容器按默认 TopStart 扩张把正在退场的把手瞬移到屏幕左侧；
 * - 使用单一 `updateTransition(expanded)` 统一驱动遮罩与错峰卡片位移动画：收起时可丝滑打断、无首帧跳闪；
 * - 采用无过冲 Emphasized 曲线，并给滚动列左侧/上下留出 16dp 阴影缓冲区，确保卡片贴边且投影不被裁切。
 */
@Composable
internal fun ConversationEdgeReminder(
    conversations: List<ConversationListItem>,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    shortcuts: List<ConversationListItem> = emptyList(),
    selectedKey: String? = null,
    allowAutomaticPreview: Boolean = true,
) {
    val unread = conversations.filter { it.unread }
    val running = conversations.filter { it.running }
    // 未读优先展示；同一会话同时处于运行且未读时只渲染一张卡片，避免列表出现重复项。
    val runningOnly = conversations.filter { it.running && !it.unread }
    val available = (shortcuts + unread + runningOnly).distinctBy { it.key }

    val keys = unread.map { it.key }.toSet()
    // 创建时已有的未读只反映当前计数；必须在已经观察过的快照上出现新增才可以自动预览。
    var previousKeys by remember { mutableStateOf(keys) }
    var previewKey by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var expandedKeys by remember { mutableStateOf(emptyList<String>()) }
    // 展开时锁定顺序。运行和未读标记仍取最新快照，失效或已删除的会话立即从手动名单移除。
    val orderedItems = expandedKeys.mapNotNull(available.associateBy { it.key }::get)

    LaunchedEffect(keys, visible, allowAutomaticPreview) {
        // 隐藏期间仍消费这批未读变化，恢复时只显示计数，不补播历史预览或重新打开旧遮罩。
        val newKey = unread.firstOrNull { it.key !in previousKeys }?.key
        previousKeys = keys
        if (!visible) {
            previewKey = null
            expanded = false
        } else if (!allowAutomaticPreview) {
            previewKey = null
        } else if (newKey != null && !expanded) {
            previewKey = newKey
        }
        if (previewKey !in keys) {
            previewKey = null
        }
    }

    LaunchedEffect(previewKey) {
        if (previewKey != null) {
            delay(3_500L)
            previewKey = null
        }
    }

    if (!visible) return

    val previewItem = if (!expanded && allowAutomaticPreview) {
        unread.firstOrNull { it.key == previewKey }
    } else {
        null
    }

    // 展开态下系统返回键优先收起卡片栈，避免直接退出页面。
    BackHandler(enabled = expanded) {
        expanded = false
    }

    val unreadLabel = pluralStringResource(R.plurals.conversation_edge_unread, unread.size, unread.size)
    val runningLabel = pluralStringResource(R.plurals.conversation_edge_running, running.size, running.size)
    val previewLabel = previewItem?.let { stringResource(R.string.conversation_edge_preview, it.title) }
    val label = listOfNotNull(
        stringResource(R.string.conversation_shortcuts),
        previewLabel ?: unreadLabel.takeIf { unread.isNotEmpty() },
        runningLabel.takeIf { running.isNotEmpty() },
    ).joinToString(", ")

    val isLightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    // 容器大面积使用洁净中性底色，与左侧栏和输入框统一质感；品牌暖橙只留在状态点睛元素。
    val surfaceColor = if (isLightSurface) {
        MaterialTheme.colorScheme.surfaceContainerLowest
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    val shadowElevation = if (isLightSurface) 6.dp else 4.dp
    val scrimColor = Color.Black.copy(alpha = if (isLightSurface) 0.08f else 0.24f)

    // 用单一 Transition 同步管理遮罩透明度与每张卡片的错峰进退，支持中途打断且彻底消除首帧回弹。
    val expandTransition = updateTransition(targetState = expanded, label = "edge-reminder-expand")
    val showExpandedOverlay = expandTransition.currentState || expandTransition.targetState
    val scrimProgress by expandTransition.animateFloat(
        transitionSpec = {
            tween(durationMillis = if (targetState) 260 else 180)
        },
        label = "edge-scrim-alpha",
    ) { targetExpanded ->
        if (targetExpanded) 1f else 0f
    }

    Box(modifier = modifier) {
        // 仅在手动展开动画进行中或已展开时挂载全屏轻遮罩：
        // 使用 drawBehind 读取动画值避免每帧重组，点击空白区域即收起；完全收起后立即卸载，不阻挡底层交互。
        if (showExpandedOverlay) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(scrimColor.copy(alpha = scrimColor.alpha * scrimProgress))
                    }
                    .testTag("edge_reminder_scrim")
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = expanded,
                        onClick = { expanded = false },
                    ),
            )
        }

        // 必须显式指定 Alignment.CenterEnd，使不同宽度的把手与卡片栈始终贴紧右边缘同一基准。
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .windowInsetsPadding(
                    WindowInsets.systemBars.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End,
                    ),
                )
                // 系统栏已由上一层 inset 消费；只补齐软键盘剩余高度，让把手和名单都留在可视区域。
                .imePadding(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            // A) 收起态右侧贴边把手：退场快速利落，重新出现时错开卡片缩回峰值，避免彼此重叠撞车。
            AnimatedVisibility(
                visible = !expanded,
                enter = slideInHorizontally(
                    animationSpec = tween(
                        durationMillis = 240,
                        delayMillis = 80,
                        easing = EdgeEmphasizedDecelerate,
                    ),
                ) { it } + fadeIn(
                    animationSpec = tween(durationMillis = 180, delayMillis = 80),
                ),
                exit = slideOutHorizontally(
                    animationSpec = tween(durationMillis = 140, easing = EdgeEmphasizedAccelerate),
                ) { it } + fadeOut(
                    animationSpec = tween(durationMillis = 120),
                ),
            ) {
                Surface(
                    onClick = {
                        previewKey = null
                        expandedKeys = available.map { it.key }
                        expanded = true
                    },
                    modifier = Modifier
                        .testTag("edge_reminder_handle")
                        .semantics {
                            contentDescription = label
                            liveRegion = LiveRegionMode.Polite
                        },
                    shape = RoundedCornerShape(
                        topStart = 22.dp,
                        bottomStart = 22.dp,
                        topEnd = 0.dp,
                        bottomEnd = 0.dp,
                    ),
                    color = surfaceColor,
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = shadowElevation,
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(min = 48.dp)
                            .heightIn(min = 48.dp)
                            .padding(start = 13.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (unread.isEmpty() && running.isEmpty()) {
                            Icon(Icons.AutoMirrored.Rounded.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        if (unread.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .background(NanobotThemeDefaults.brandAccent, CircleShape),
                                )
                                Text(
                                    text = unread.size.toString(),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        if (running.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 1.75.dp,
                                    // 进度环用活动状态色，未读点独立保留品牌提示。
                                    color = NanobotThemeDefaults.statusColors.warning,
                                )
                                Text(
                                    text = running.size.toString(),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }

            // B) 自动预览放在胶囊左侧，保留点击预览直达的路径，也让手动切换始终有独立入口。
            AnimatedVisibility(
                visible = !expanded && previewItem != null,
                enter = slideInHorizontally(
                    animationSpec = tween(durationMillis = 280, easing = EdgeEmphasizedDecelerate),
                ) { it } + fadeIn(animationSpec = tween(durationMillis = 180)),
                exit = slideOutHorizontally(
                    animationSpec = tween(durationMillis = 200, easing = EdgeEmphasizedAccelerate),
                ) { it } + fadeOut(animationSpec = tween(durationMillis = 160)),
            ) {
                previewItem?.let { item ->
                    Box(
                        modifier = Modifier
                            .padding(end = 64.dp)
                            .width(268.dp)
                            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp),
                    ) {
                        EdgeReminderCard(
                            item = item,
                            surfaceColor = surfaceColor,
                            borderColor = borderColor,
                            shadowElevation = shadowElevation,
                            onClick = {
                                previewKey = null
                                onOpen(item.key)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("edge_reminder_preview_card"),
                        )
                    }
                }
            }

            // C) 手动展开后的逐条右边缘滑出卡片栈（无收起按钮，点击空白处即收起；左侧/上下留足阴影缓冲区）
            if (showExpandedOverlay) {
                Column(
                    modifier = Modifier
                        .width(268.dp)
                        .heightIn(max = 432.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, top = 12.dp, bottom = 12.dp)
                        .testTag("edge_reminder_stack"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    if (orderedItems.isEmpty()) {
                        // 空名单仅提供状态说明；固定项和时间窗口由独立设置页统一管理。
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
                            color = surfaceColor,
                            border = BorderStroke(1.dp, borderColor),
                        ) {
                            Text(
                                text = stringResource(R.string.conversation_shortcuts_empty),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    orderedItems.forEachIndexed { index, item ->
                        key(item.key) {
                            val reverseIndex = (orderedItems.lastIndex - index).coerceAtLeast(0).coerceAtMost(4)
                            // 展开时从上到下逐张滑入，收起时从下到上轻波浪顺滑退回屏幕右外侧。
                            val cardProgress by expandTransition.animateFloat(
                                transitionSpec = {
                                    if (targetState) {
                                        tween(
                                            durationMillis = 300,
                                            delayMillis = index.coerceAtMost(5) * 38,
                                            easing = EdgeEmphasizedDecelerate,
                                        )
                                    } else {
                                        tween(
                                            durationMillis = 200,
                                            delayMillis = reverseIndex * 22,
                                            easing = EdgeEmphasizedAccelerate,
                                        )
                                    }
                                },
                                label = "edge-card-progress-${item.key}",
                            ) { isExpanded ->
                                if (isExpanded) 0f else 1f
                            }

                            EdgeReminderCard(
                                item = item,
                                surfaceColor = if (item.key == selectedKey) MaterialTheme.colorScheme.secondaryContainer else surfaceColor,
                                borderColor = borderColor,
                                shadowElevation = shadowElevation,
                                onClick = {
                                    expanded = false
                                    previewKey = null
                                    if (item.key != selectedKey) onOpen(item.key)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics { selected = item.key == selectedKey }
                                    .graphicsLayer {
                                        translationX = cardProgress * (size.width + 24.dp.toPx())
                                        alpha = (1f - cardProgress * 0.65f).coerceIn(0f, 1f)
                                    }
                                    .testTag("edge_reminder_card_${item.key}"),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 右侧贴边单条会话摘要卡片（方案 2：小字标题 + 单行末条消息预览）：
 * 去掉工作区标签与开场 preview 噪音，以极轻小号标题标注来源会话、末条消息正文严格限制为单行省略，
 * 确保同时出现多条未读会话时每张卡片高度统一、干净克制，绝不强行折行堆满屏幕；
 * 若当前仅有运行中任务或末条消息尚在拉取，回退为单行状态标题。
 */
@Composable
private fun EdgeReminderCard(
    item: ConversationListItem,
    surfaceColor: Color,
    borderColor: Color,
    shadowElevation: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(
            topStart = 16.dp,
            bottomStart = 16.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
        ),
        color = surfaceColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = shadowElevation,
    ) {
        val latestReply = item.latestReply?.takeIf(String::isNotBlank)
        if (item.unread && latestReply != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(NanobotThemeDefaults.brandAccent, CircleShape),
                    )
                    Text(
                        text = item.title,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // 若未读会话同时还有新一轮回复正在运行，在标题右侧补充轻量状态进度环。
                    if (item.running) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.5.dp,
                            color = NanobotThemeDefaults.statusColors.warning,
                        )
                    }
                }
                Text(
                    text = latestReply,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (item.unread) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(NanobotThemeDefaults.brandAccent, CircleShape),
                    )
                }
                if (item.running) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.75.dp,
                        // 没有未读时，单独用状态进度环表示仍在运行。
                        color = NanobotThemeDefaults.statusColors.warning,
                    )
                }
                Text(
                    text = item.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
