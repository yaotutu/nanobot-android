package com.nanobot.android

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import com.nanobot.android.feature.sidebar.ConversationListItem
import kotlinx.coroutines.delay

/** Material 3 Emphasized 减速曲线：滑出到位干脆顺滑且零过冲，防止右侧平直边从屏幕边缘弹出缝隙。 */
private val EdgeEmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

/** Material 3 Emphasized 加速曲线：收起回右边缘时前稳后快、顺畅贴合。 */
private val EdgeEmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

private val EdgeCardShape = RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp)
private val EdgeCardWidth = 252.dp
private const val EdgeOpenMillis = 280
private const val EdgeCloseMillis = 220

/** 右侧会话入口与首张卡片共用贴边轮廓，其余会话从同一过渡中展开。 */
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
    val showReminder = visible && available.isNotEmpty()

    val keys = unread.map { it.key }.toSet()
    // 创建时已有的未读只反映当前计数；必须在已经观察过的快照上出现新增才可以自动预览。
    var previousKeys by remember { mutableStateOf(keys) }
    var previewKey by remember { mutableStateOf<String?>(null) }
    var expansionRequested by remember { mutableStateOf(false) }
    var expandedKeys by remember { mutableStateOf(emptyList<String>()) }
    // 展开期间保持已有项的顺序，新到的未读会话直接追加，已读或移除的项目仍随快照更新。
    val availableByKey = available.associateBy { it.key }
    val orderedKeys = if (expansionRequested) (expandedKeys + availableByKey.keys).distinct() else expandedKeys
    val orderedItems = orderedKeys.mapNotNull(availableByKey::get)
    val firstItem = orderedItems.firstOrNull()
    val expanded = expansionRequested && firstItem != null

    LaunchedEffect(keys, showReminder, allowAutomaticPreview, firstItem != null) {
        // 隐藏期间仍消费这批未读变化，恢复时只显示计数，不补播历史预览或重新打开旧遮罩。
        val newKey = unread.firstOrNull { it.key !in previousKeys }?.key
        previousKeys = keys
        // 名单耗尽时解除打开请求。后续新会话只恢复入口，不继承上一次的遮罩。
        if (!showReminder || firstItem == null) expansionRequested = false
        if (!showReminder || !allowAutomaticPreview) {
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

    // 空名单不占用聊天空间。保留上面的未读观察，第一条可展示会话到达后可以立即恢复入口。
    if (!showReminder) return

    val previewItem = if (!expanded && allowAutomaticPreview) {
        unread.firstOrNull { it.key == previewKey }
    } else {
        null
    }

    // 展开态下系统返回键优先收起卡片栈，避免直接退出页面。
    BackHandler(enabled = expanded) {
        expansionRequested = false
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
    // 胶囊和展开名单共用较轻的投影，贴边时保留轮廓，阅读区不出现浓重阴影。
    val shadowElevation = if (isLightSurface) 4.dp else 3.dp
    val scrimColor = Color.Black.copy(alpha = if (isLightSurface) 0.08f else 0.24f)

    val typography = MaterialTheme.typography
    val countStyle = typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val handleWidth = with(density) {
        // 计数用实际字宽，较大系统字号和多位数都能在窄胶囊内完整显示。
        val count = maxOf(unread.size, running.size).toString()
        val countWidth = textMeasurer.measure(count, style = countStyle, maxLines = 1).size.width.toDp()
        maxOf(48.dp, countWidth + 37.dp)
    }
    val rowHeight = with(density) {
        // 共享行高留出两行文字的空间，覆盖双状态计数和未读摘要，大字体下同步增高。
        val lineHeight = maxOf(typography.bodyMedium.lineHeight.toDp(), countStyle.lineHeight.toDp())
        maxOf(52.dp, lineHeight * 2 + 10.dp)
    }

    // 遮罩、胶囊宽度和内容淡入淡出跟随同一个进度。中途反向时从当前形状继续。
    val expandTransition = updateTransition(targetState = expanded, label = "edge-reminder-expand")
    val progress by expandTransition.animateFloat(
        transitionSpec = {
            tween(durationMillis = if (targetState) EdgeOpenMillis else EdgeCloseMillis, easing = FastOutSlowInEasing)
        },
        label = "edge-reminder-progress",
    ) { targetExpanded -> if (targetExpanded) 1f else 0f }
    val showExpandedOverlay = expanded || expandTransition.currentState || expandTransition.isRunning

    Box(modifier = modifier) {
        // 仅在手动展开动画进行中或已展开时挂载全屏轻遮罩：
        // 使用 drawBehind 读取动画值避免每帧重组，点击空白区域即收起；完全收起后立即卸载，不阻挡底层交互。
        if (showExpandedOverlay) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(scrimColor.copy(alpha = scrimColor.alpha * progress))
                    }
                    .testTag("edge_reminder_scrim")
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = expanded,
                        onClick = { expansionRequested = false },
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
            // 自动预览仍提供直达入口，随计数字宽避开常驻胶囊。
            AnimatedVisibility(
                visible = !showExpandedOverlay && previewItem != null,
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
                            .padding(end = handleWidth + 16.dp)
                            .width(EdgeCardWidth + 16.dp)
                            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp),
                    ) {
                        EdgeReminderCard(
                            item = item,
                            rowHeight = rowHeight,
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

            val openAction: (ConversationListItem) -> Unit = { item ->
                expansionRequested = false
                previewKey = null
                if (item.key != selectedKey) onOpen(item.key)
            }
            val firstAction = if (expanded && firstItem != null) {
                Modifier
                    .testTag("edge_reminder_card_${firstItem.key}")
                    .semantics { selected = firstItem.key == selectedKey }
                    .clickable(role = Role.Button) { openAction(firstItem) }
            } else {
                Modifier
                    .testTag("edge_reminder_handle")
                    .semantics {
                        contentDescription = label
                        liveRegion = LiveRegionMode.Polite
                    }
                    .clickable(role = Role.Button) {
                        previewKey = null
                        expandedKeys = available.map { it.key }
                        expansionRequested = true
                    }
            }

            Column(
                modifier = Modifier
                    .heightIn(max = 432.dp)
                    .padding(start = 16.dp, top = 12.dp, bottom = 12.dp)
                    .width(lerp(handleWidth, EdgeCardWidth, progress))
                    .then(if (expanded) Modifier.testTag("edge_reminder_stack") else Modifier),
                horizontalAlignment = Alignment.End,
            ) {
                // 第一行一直由同一个 Surface 绘制。两种内容只交接显示和语义，右边缘、描边和高度连续。
                Surface(
                    modifier = Modifier.fillMaxWidth().height(rowHeight),
                    shape = EdgeCardShape,
                    color = if (firstItem != null && firstItem.key == selectedKey) {
                        lerp(surfaceColor, MaterialTheme.colorScheme.secondaryContainer, progress)
                    } else {
                        surfaceColor
                    },
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = shadowElevation,
                ) {
                    Box(modifier = firstAction.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (!expanded || !expandTransition.currentState || expandTransition.isRunning) {
                            Column(
                                modifier = Modifier
                                    .padding(horizontal = 9.dp)
                                    .graphicsLayer { alpha = (1f - progress * 2f).coerceIn(0f, 1f) }
                                    .then(if (expanded) Modifier.clearAndSetSemantics {} else Modifier),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                if (unread.isEmpty() && running.isEmpty()) {
                                    Icon(Icons.AutoMirrored.Rounded.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                if (unread.isNotEmpty()) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Box(Modifier.size(7.dp).background(NanobotThemeDefaults.brandAccent, CircleShape))
                                        Text(unread.size.toString(), style = countStyle, maxLines = 1, softWrap = false)
                                    }
                                }
                                if (running.isNotEmpty()) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 1.75.dp,
                                            color = NanobotThemeDefaults.statusColors.warning,
                                        )
                                        Text(running.size.toString(), style = countStyle, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                        if (showExpandedOverlay && firstItem != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer { alpha = (progress * 2f - 1f).coerceIn(0f, 1f) }
                                    .then(if (!expanded) Modifier.clearAndSetSemantics {} else Modifier),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                EdgeReminderCardContent(firstItem)
                            }
                        }
                    }
                }

                if (orderedItems.size > 1) {
                    // 其余卡片作为一个区域展开，列表滚动限制在首行以下。关闭时首行仍可连续收回。
                    expandTransition.AnimatedVisibility(
                        visible = { it },
                        enter = expandVertically(
                            animationSpec = tween(EdgeOpenMillis, easing = FastOutSlowInEasing),
                            expandFrom = Alignment.Top,
                        ) + fadeIn(tween(EdgeOpenMillis)),
                        exit = shrinkVertically(
                            animationSpec = tween(EdgeCloseMillis, easing = FastOutSlowInEasing),
                            shrinkTowards = Alignment.Top,
                        ) + fadeOut(tween(EdgeCloseMillis)),
                        modifier = if (expanded) Modifier else Modifier.clearAndSetSemantics {},
                    ) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState(), enabled = expanded)
                                .padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            orderedItems.drop(1).forEach { item ->
                                key(item.key) {
                                    EdgeReminderCard(
                                        item = item,
                                        rowHeight = rowHeight,
                                        surfaceColor = if (item.key == selectedKey) MaterialTheme.colorScheme.secondaryContainer else surfaceColor,
                                        borderColor = borderColor,
                                        shadowElevation = shadowElevation,
                                        onClick = { if (expanded) openAction(item) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .semantics { selected = item.key == selectedKey }
                                            .testTag("edge_reminder_card_${item.key}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 普通卡片和自动预览沿用入口的轮廓与行高，点击沿用对应会话的打开行为。 */
@Composable
private fun EdgeReminderCard(
    item: ConversationListItem,
    rowHeight: Dp,
    surfaceColor: Color,
    borderColor: Color,
    shadowElevation: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(rowHeight),
        shape = EdgeCardShape,
        color = surfaceColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = shadowElevation,
    ) {
        Box(contentAlignment = Alignment.CenterStart) {
            EdgeReminderCardContent(item)
        }
    }
}

/** 未读摘要保留标题与最新回复各一行；单行标题和两行摘要都在外层固定行高中居中。 */
@Composable
private fun EdgeReminderCardContent(item: ConversationListItem) {
    val latestReply = item.latestReply?.takeIf(String::isNotBlank)
    if (item.unread && latestReply != null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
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
                .padding(horizontal = 14.dp),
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
