package com.nanobot.android

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import com.nanobot.android.feature.sidebar.ConversationListItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Material 3 Emphasized 减速曲线：滑出到位干脆顺滑且零过冲，防止右侧平直边从屏幕边缘弹出缝隙。 */
private val EdgeEmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

/** Material 3 Emphasized 加速曲线：收起回右边缘时前稳后快、顺畅贴合。 */
private val EdgeEmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

private val EdgeCardShape = RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp)
private val EdgeCardWidth = 252.dp
private val EdgeStackMaxHeight = 432.dp
private val EdgeStackVerticalPadding = 12.dp
private val EdgeRowSpacing = 4.dp
private const val EdgeOpenMillis = 280
private const val EdgeCloseMillis = 220

private enum class EdgeReminderMode { Handle, Preview, Expanded }

/** 右侧入口、自动预览和名单首行共用一个贴边轮廓，其余会话从首行下方展开。 */
@Composable
internal fun ConversationEdgeReminder(
    conversations: List<ConversationListItem>,
    onOpen: (key: String, revealLatest: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    allowAutomaticPreview: Boolean = true,
    replyReminders: Flow<String> = emptyFlow(),
) {
    val unread = conversations.filter { it.unread }
    val running = conversations.filter { it.running }
    val availableByKey = conversations.associateBy { it.key }
    val showReminder = visible && conversations.isNotEmpty()

    var previewKey by remember { mutableStateOf<String?>(null) }
    var expansionRequested by remember { mutableStateOf(false) }
    var expandedKeys by remember { mutableStateOf(emptyList<String>()) }
    // 展开后逐次记下屏幕已经采用的顺序，避免后续未读改变目录顺序时移动正在点选的行。
    // 已被删除或已不再满足条件的行从名单移除，后来再次进入时追加到底部。
    val orderedKeys = if (expansionRequested) {
        val retained = expandedKeys.filter(availableByKey::containsKey)
        retained + (availableByKey.keys - retained.toSet())
    } else expandedKeys
    SideEffect {
        if (expansionRequested && expandedKeys != orderedKeys) expandedKeys = orderedKeys
    }
    val orderedItems = orderedKeys.mapNotNull(availableByKey::get)
    val firstItem = orderedItems.firstOrNull()
    val expanded = expansionRequested && firstItem != null

    LaunchedEffect(showReminder, firstItem != null) {
        // 名单耗尽时解除打开请求。后续新会话只恢复入口，不继承上一次的遮罩。
        if (!showReminder || firstItem == null) expansionRequested = false
    }

    val latestUnread by rememberUpdatedState(unread)
    LaunchedEffect(replyReminders, visible, allowAutomaticPreview, expanded) {
        previewKey = null
        if (!visible || !allowAutomaticPreview || expanded) return@LaunchedEffect
        // 状态快照只更新计数和名单；只有新的回复信号能开始预览。近邻信号取消上一次计时。
        replyReminders.collectLatest { sessionKey ->
            previewKey = sessionKey
            withTimeoutOrNull(3_500L) {
                // 目录的重组可能略晚于提醒信号；首次显示后，读过或移除会话就立即收回预览。
                val unreadForPreview = snapshotFlow { latestUnread.any { it.key == sessionKey } }
                unreadForPreview.first { it }
                unreadForPreview.first { !it }
            }
            previewKey = null
        }
    }

    // 空名单不占用聊天空间。仍订阅一次性信号，以便先后到达的活动和目录可以在同一帧汇合。
    if (!showReminder) return

    val previewItem = if (!expanded && allowAutomaticPreview) {
        unread.firstOrNull { it.key == previewKey }
    } else {
        null
    }
    // 离场时保留最后一份已绘制的摘要，让文字跟着胶囊收回。点击和无障碍语义仍只跟随当前预览。
    var lastPreviewItem by remember { mutableStateOf<ConversationListItem?>(null) }
    SideEffect {
        if (previewItem != null) lastPreviewItem = previewItem
    }
    val renderedPreviewItem = previewItem ?: lastPreviewItem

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
    // 预览与手动展开共用宽度，点击计数切换到名单时直接交接内容。
    val previewContentWidth = (EdgeCardWidth - handleWidth).coerceAtLeast(0.dp)

    val mode = when {
        expanded -> EdgeReminderMode.Expanded
        previewItem != null -> EdgeReminderMode.Preview
        else -> EdgeReminderMode.Handle
    }
    // 三种状态只改变同一个 Surface 的宽度。右边缘是固定基准，从预览点开名单时也从当前宽度续动。
    val transition = updateTransition(targetState = mode, label = "edge-reminder")
    val surfaceWidth by transition.animateDp(
        transitionSpec = {
            when {
                targetState == EdgeReminderMode.Preview -> tween(EdgeOpenMillis, easing = EdgeEmphasizedDecelerate)
                initialState == EdgeReminderMode.Preview && targetState == EdgeReminderMode.Handle ->
                    tween(EdgeCloseMillis, easing = EdgeEmphasizedAccelerate)
                else -> tween(
                    durationMillis = if (targetState == EdgeReminderMode.Expanded) EdgeOpenMillis else EdgeCloseMillis,
                    easing = FastOutSlowInEasing,
                )
            }
        },
        label = "edge-reminder-width",
    ) { target ->
        if (target == EdgeReminderMode.Handle) handleWidth else EdgeCardWidth
    }
    // 只有手动名单使用遮罩与首行的内容交接，自动预览期间计数保持在右端。
    val progress by transition.animateFloat(
        transitionSpec = {
            tween(
                durationMillis = if (targetState == EdgeReminderMode.Expanded) EdgeOpenMillis else EdgeCloseMillis,
                easing = FastOutSlowInEasing,
            )
        },
        label = "edge-reminder-list-progress",
    ) { target -> if (target == EdgeReminderMode.Expanded) 1f else 0f }
    val showExpandedOverlay = expanded || transition.currentState == EdgeReminderMode.Expanded || progress > 0f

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

        // 系统栏与键盘只限制入口和名单的布局，外层遮罩仍覆盖聊天区。
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.systemBars.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End,
                    ),
                )
                // 系统栏已由上一层 inset 消费；只补齐软键盘剩余高度，让把手和名单都留在可视区域。
                .imePadding(),
        ) {
            // 首行固定在胶囊原来的位置，后续会话向下展开。短窗口预留至少两行（若屏幕容得下），
            // 超出的条目就地滚动，键盘打开或新未读追加时也不会把列表移到另一处。
            val collapsedHeight = rowHeight + EdgeStackVerticalPadding * 2
            val centeredTop = ((maxHeight - collapsedHeight) / 2).coerceAtLeast(0.dp)
            val twoRowsTop = (maxHeight - collapsedHeight - rowHeight - EdgeRowSpacing).coerceAtLeast(0.dp)
            val stackTop = minOf(centeredTop, twoRowsTop)
            val stackHeight = minOf(EdgeStackMaxHeight, maxHeight - stackTop)
            // 列表用于切回原阅读位置，自动预览明确指向新回复，两种点击共享同一收起动作。
            val openAction: (ConversationListItem, Boolean) -> Unit = { item, revealLatest ->
                expansionRequested = false
                previewKey = null
                onOpen(item.key, revealLatest)
            }
            val firstAction = if (expanded) {
                Modifier
                    .testTag("edge_reminder_card_${firstItem.key}")
                    .clickable(role = Role.Button) { openAction(firstItem, false) }
            } else {
                Modifier
                    .testTag("edge_reminder_handle")
                    .semantics {
                        contentDescription = label
                        liveRegion = LiveRegionMode.Polite
                    }
                    .clickable(role = Role.Button) {
                        previewKey = null
                        expandedKeys = conversations.map { it.key }
                        expansionRequested = true
                    }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = stackTop)
                    .heightIn(max = stackHeight)
                    .padding(start = 16.dp, top = EdgeStackVerticalPadding, bottom = EdgeStackVerticalPadding)
                    .width(surfaceWidth)
                    .then(if (expanded) Modifier.testTag("edge_reminder_stack") else Modifier),
                horizontalAlignment = Alignment.End,
            ) {
                // 第一行的描边和投影始终连成一体，预览内容只在当前胶囊轮廓内显露。
                Surface(
                    modifier = Modifier.fillMaxWidth().height(rowHeight).testTag("edge_reminder_surface"),
                    shape = EdgeCardShape,
                    color = surfaceColor,
                    border = BorderStroke(1.dp, borderColor),
                    shadowElevation = shadowElevation,
                ) {
                    Box(modifier = Modifier.fillMaxSize().then(if (expanded) firstAction else Modifier)) {
                        transition.AnimatedVisibility(
                            visible = { it == EdgeReminderMode.Preview },
                            enter = fadeIn(tween(192, delayMillis = 48)),
                            exit = fadeOut(tween(140)),
                            modifier = Modifier.fillMaxSize().padding(end = handleWidth).clipToBounds(),
                        ) {
                            if (renderedPreviewItem != null) {
                                // 摘要以固定列宽测量并从计数旁裁切显露，逐帧变宽时不会反复截断标题和正文。
                                Box(
                                    modifier = if (previewItem != null && !showExpandedOverlay) {
                                        Modifier.fillMaxSize().testTag("edge_reminder_preview_card")
                                            .clickable(role = Role.Button) { openAction(previewItem, true) }
                                    } else {
                                        Modifier.fillMaxSize().clearAndSetSemantics {}
                                    },
                                    contentAlignment = Alignment.CenterEnd,
                                ) {
                                    Box(
                                        Modifier.wrapContentWidth(Alignment.End, unbounded = true)
                                            .width(previewContentWidth),
                                    ) {
                                        EdgeReminderCardContent(renderedPreviewItem)
                                    }
                                }
                            }
                        }
                        if (!expanded || transition.isRunning) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .then(if (showExpandedOverlay) Modifier.fillMaxWidth() else Modifier.width(handleWidth))
                                    .fillMaxHeight()
                                    .then(if (expanded) Modifier.clearAndSetSemantics {} else firstAction),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                // 计数的可见位置与自动预览的宽度解耦，触控范围仍保留手动收起时的整行行为。
                                Column(
                                    modifier = Modifier.width(handleWidth).padding(horizontal = 9.dp)
                                        .graphicsLayer { alpha = (1f - progress * 2f).coerceIn(0f, 1f) },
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
                        }
                        if (showExpandedOverlay && firstItem != null) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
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
                    transition.AnimatedVisibility(
                        visible = { it == EdgeReminderMode.Expanded },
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
                        // 所有可用条目均在这一个滚动区直接点选；未读较多时仅合成可见行。
                        LazyColumn(
                            modifier = Modifier.testTag("edge_reminder_list").padding(top = EdgeRowSpacing),
                            userScrollEnabled = expanded,
                            verticalArrangement = Arrangement.spacedBy(EdgeRowSpacing),
                        ) {
                            items(orderedItems.drop(1), key = ConversationListItem::key) { item ->
                                EdgeReminderCard(
                                    item = item,
                                    rowHeight = rowHeight,
                                    surfaceColor = surfaceColor,
                                    borderColor = borderColor,
                                    shadowElevation = shadowElevation,
                                    onClick = { if (expanded) openAction(item, false) },
                                    modifier = Modifier.fillMaxWidth().testTag("edge_reminder_card_${item.key}"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 名单后续卡片沿用首行的轮廓与行高，点击打开对应会话。 */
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
    // 未读点和运行环同时出现时仍只播报一行，读屏可感知两个独立状态。
    val status = listOfNotNull(
        if (item.unread) pluralStringResource(R.plurals.conversation_edge_unread, 1, 1) else null,
        if (item.running) pluralStringResource(R.plurals.conversation_edge_running, 1, 1) else null,
    ).joinToString(", ")
    val rowSemantics = Modifier.semantics { if (status.isNotEmpty()) stateDescription = status }
    if (item.unread && latestReply != null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(rowSemantics)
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
                .then(rowSemantics)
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
