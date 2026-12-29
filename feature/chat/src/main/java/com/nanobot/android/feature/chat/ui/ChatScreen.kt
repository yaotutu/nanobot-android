package com.nanobot.android.feature.chat.ui

import com.nanobot.android.feature.chat.ChatViewModel
import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.composer.ChatQueueControls
import com.nanobot.android.feature.chat.composer.Composer
import com.nanobot.android.feature.chat.composer.ComposerUiState
import com.nanobot.android.feature.chat.composer.MAX_QUOTED_CONTEXT_CHARS
import com.nanobot.android.feature.chat.composer.SlashCommandPickerHost
import com.nanobot.android.feature.chat.composer.SlashCommandPickerState
import com.nanobot.android.feature.chat.composer.canChooseSlashCommand
import com.nanobot.android.feature.chat.composer.slashCommandChoices
import com.nanobot.android.feature.chat.composer.normalizeQuotedContext
import com.nanobot.android.feature.chat.timeline.extractPromptAnchors
import com.nanobot.android.feature.chat.timeline.ChatTimelineItem
import com.nanobot.android.feature.chat.timeline.buildChatTimelineItems
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nanobot.android.core.designsystem.dismissImeAfterTouch
import com.nanobot.android.core.designsystem.NanobotErrorState
import com.nanobot.android.core.designsystem.NanobotMotion
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import com.nanobot.android.core.designsystem.R as DesignR
import com.nanobot.android.core.model.UiMessage
import com.nanobot.android.core.model.WorkspaceAccessMode
import com.nanobot.android.core.model.displayName
import com.nanobot.android.core.transport.TransportStatus
import com.nanobot.android.feature.chat.isChannelHistory
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 从聊天消息区中部右滑打开左侧 Drawer 的触发阈值。
 * 选用 48dp：高于系统 touch slop，降低误触；同时低于半屏，不需要大幅移动就能打开。
 */
private val DRAWER_OPEN_DRAG_THRESHOLD = 48.dp

// 宽屏阅读列宽上限设为 720dp，在平板双栏下既避免文字无界拉长，也为代码与表格保留充足视宽；
// 窄屏仍使用全部可用宽度，避免压缩长文本和附件。
private val CHAT_COLUMN_MAX_WIDTH = 720.dp

// 新对话没有长正文和代码块，宽窗上将输入区收在更容易扫视的范围内；历史会话沿用阅读列宽。
private val NEW_TOPIC_COMPOSER_MAX_WIDTH = 560.dp

// 加载占位只渲染输入栏的共用布局，不读取上一会话的输入内容。
private val LoadingComposerState = ComposerUiState()

/** Chat 页面组合入口与顶部状态区域。复杂消息和输入组件按职责放在同包文件中。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    title: String,
    readingPositions: ChatReadingPositions,
    onOpenDrawer: (() -> Unit)? = null,
    onToggleTheme: () -> Unit = {},
    transportStatus: TransportStatus,
    conversationRenamePending: Boolean = false,
    onRenameConversation: (String, String) -> Unit = { _, _ -> },
    conversationMutationError: String? = null,
    onClearConversationMutationError: () -> Unit = {},
    modifier: Modifier = Modifier,
    revealLatestSessionKey: String? = null,
    onLatestSessionRevealed: () -> Unit = {},
    networkAvailable: Boolean = true,
    onOpenConnectionSettings: (() -> Unit)? = null,
    selectedConversationKey: String? = null,
    onCommandPickerVisibilityChange: (Boolean) -> Unit = {},
    bottomNotice: @Composable () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val composer by viewModel.composer.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    val spacing = NanobotThemeDefaults.spacing
    val context = LocalContext.current
    val forkTitle = stringResource(R.string.fork_title, title)
    var quoteDraft by remember { mutableStateOf<String?>(null) }
    var promptNavigatorOpen by remember { mutableStateOf(false) }
    var sessionInfoOpen by remember { mutableStateOf(false) }
    var modelDialogOpen by remember(state.sessionKey) { mutableStateOf(false) }
    // 会话详情和模型失败后的恢复提示共用选择器，打开前读取当前 Gateway 的预设。
    val openModelPicker = {
        viewModel.refreshModelCatalog()
        modelDialogOpen = true
    }
    var accessDialogOpen by remember { mutableStateOf(false) }
    // 关闭错误条只影响当前页面的视觉反馈，不清理 ViewModel 或 Repository 中的业务错误。
    // key 绑定会话，避免用户切换会话后旧页面的关闭选择错误地隐藏新会话反馈。
    var dismissedInlineErrorKey by remember(state.sessionKey) { mutableStateOf<String?>(null) }
    // 这是纯 UI 临时状态，不进入 AppViewModel/SavedStateHandle；会话业务选择仍由 Root
    // 的 SessionSelection 负责，避免把 Bottom Sheet 的动画生命周期混入会话竞态保护。
    val imagePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(8)) {
            viewModel.addAttachments(it)
        }
    val filePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
            viewModel.addAttachments(it)
        }


    LaunchedEffect(state.sessionKey) {
        // 会话配置弹层绑定当前会话；切换时统一关闭，避免用户误把旧配置操作应用到新会话。
        promptNavigatorOpen = false
        sessionInfoOpen = false
        accessDialogOpen = false
    }

    val hasUserPrompts =
        remember(state.messages) {
            // 顶部菜单只在 Prompt 导航实际存在可定位条目时启用；失败消息不属于
            // 已执行 Prompt，不能仅凭 role=user 就错误显示入口。
            extractPromptAnchors(state.messages).isNotEmpty()
        }
    val sessionKey = state.sessionKey
    // 独立的 LazyListState 可避免切换时 B 的布局覆盖 A 的滚动位置。
    val listState = key(sessionKey) { rememberLazyListState() }
    var pendingReadingAnchor by remember(readingPositions, sessionKey) {
        mutableStateOf(readingPositions.anchorFor(sessionKey))
    }
    val coroutineScope = rememberCoroutineScope()
    val timelineItems =
        remember(state.messages, state.activeTurnId, state.stoppingTurnId, state.failedMessageIds) {
            buildChatTimelineItems(
                messages = state.messages,
                activeTurnId = state.activeTurnId,
                stoppingTurnId = state.stoppingTurnId,
                failedMessageIds = state.failedMessageIds,
            )
        }
    val visibleTimelineItems =
        remember(timelineItems) {
            // Active turn 期间不再接受排队发送，因此时间轴只展示 Repository 的服务端事实。
            visibleChatTimelineItems(timelineItems)
        }
    val isUserDraggingState = listState.interactionSource.collectIsDraggedAsState()
    val isUserDragging by isUserDraggingState
    var jumpTargetKey by remember(sessionKey) { mutableStateOf<String?>(null) }
    var highlightedMessageId by remember(sessionKey) { mutableStateOf<String?>(null) }
    var autoFollow by remember(readingPositions, sessionKey) { mutableStateOf(pendingReadingAnchor == null) }
    val incomingTurnKeys =
        remember(state.messages) {
            incomingAssistantTurnKeys(state.messages)
        }
    // 已确认的 key 只用于当前会话内的视觉提示，不属于业务未读状态。用户位于底部或开启
    // auto-follow 时，当前所有 assistant turn 都视为已看到；用户向上浏览后才开始累计尾部新增 turn。
    var acknowledgedIncomingTurnKeys by
        remember(readingPositions, sessionKey) {
            mutableStateOf(pendingReadingAnchor?.seenTurnKeys ?: incomingTurnKeys.toSet())
        }
    val unreadTurnCount =
        remember(incomingTurnKeys, acknowledgedIncomingTurnKeys, autoFollow) {
            if (autoFollow) {
                0
            } else {
                unreadIncomingTurnCount(
                    currentKeys = incomingTurnKeys,
                    acknowledgedKeys = acknowledgedIncomingTurnKeys,
                )
            }
        }

    LaunchedEffect(listState, sessionKey, readingPositions) {
        if (sessionKey == null) return@LaunchedEffect
        snapshotFlow {
            // 在列表仍属于当前会话时记录，而不是在组合销毁时读取可能已被重置的布局。
            if (pendingReadingAnchor != null || listState.layoutInfo.totalItemsCount == 0) null
            else if (autoFollow) true to null
            else {
                val first = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                    it.index == listState.firstVisibleItemIndex
                }
                val itemKey = first?.key as? String
                if (itemKey == null || itemKey == "load-older") null
                else false to ChatReadingAnchor(
                    itemKey, listState.firstVisibleItemScrollOffset, acknowledgedIncomingTurnKeys,
                )
            }
        }.collect { position ->
            if (position == null) return@collect
            readingPositions.update(sessionKey, position.second)
        }
    }
    val revealLatest = sessionKey != null && sessionKey == revealLatestSessionKey
    val restoreItems = visibleTimelineItems.takeIf { pendingReadingAnchor != null }
    LaunchedEffect(listState, state.loading, restoreItems, state.hasMoreBefore, revealLatest, readingPositions) {
        if (state.loading) return@LaunchedEffect
        if (revealLatest) {
            // 点击右侧活动明确想看结果，优先于目标会话之前保存的阅读位置。
            readingPositions.update(sessionKey, anchor = null)
            pendingReadingAnchor = null
            autoFollow = true
            onLatestSessionRevealed()
        } else {
            val anchor = pendingReadingAnchor ?: return@LaunchedEffect
            // 切回会话时加载态可能先结束，时间轴随后才发布内容。空列表不能证明旧消息已移除；
            // 保留锚点，等到首批时间轴单元出现再按稳定键定位。
            if (visibleTimelineItems.isEmpty()) return@LaunchedEffect
            val index = visibleTimelineItems.indexOfFirst { it.key == anchor.itemKey }
            if (index >= 0) {
                val historyHeader = if (state.hasMoreBefore) 1 else 0
                listState.scrollToItem(index + historyHeader, anchor.scrollOffset)
            } else {
                // 历史已移除或离开最近加载窗口时，回到最新消息，避免跳到另一条相同索引的记录。
                autoFollow = true
            }
            pendingReadingAnchor = null
        }
    }
    LaunchedEffect(incomingTurnKeys, autoFollow) {
        if (autoFollow) {
            // 流式 delta 会不断修改同一条消息，但 turn key 不变，因此这里不会把每个 token
            // 当成一条新消息；同时在底部自动跟随时立即确认，避免按钮短暂闪出错误 Badge。
            acknowledgedIncomingTurnKeys = incomingTurnKeys.toSet()
        }
    }
    LaunchedEffect(listState, state.sessionKey) {
        snapshotFlow {
            // 布局尚未测量或正在恢复时，canScrollForward=false 不能解释成已经到了底部。
            if (pendingReadingAnchor != null || listState.layoutInfo.totalItemsCount == 0) null
            else Triple(
                isUserDraggingState.value,
                listState.isScrollInProgress,
                listState.canScrollForward,
            )
        }.collect { scroll ->
            val (dragging, scrolling, canScrollForward) = scroll ?: return@collect
            if (dragging) {
                // isScrollInProgress 同时包含程序化滚动；若只看它，首次自动定位和点击“新消息”
                // 也会错误关闭 auto-follow。interactionSource 只表示用户手指拖动，因此只有用户
                // 真正离开尾部时才暂停跟随；用户在底部轻微拖动但没有离开时仍保持跟随。
                autoFollow = !canScrollForward
            } else if (!scrolling && !canScrollForward) {
                // 惯性甩动到底部或屏幕旋转使尾部完全可见后，滚动静止且到达底部时自动恢复跟随。
                autoFollow = true
            }
        }
    }

    LaunchedEffect(jumpTargetKey, visibleTimelineItems, state.hasMoreBefore) {
        jumpTargetKey?.let { targetKey ->
            autoFollow = false
            val timelineIndex = visibleTimelineItems.indexOfFirst { item -> item.key == targetKey }
            if (timelineIndex >= 0) {
                val headerOffset = if (state.hasMoreBefore) 1 else 0
                listState.animateScrollToItem(headerOffset + timelineIndex)
                // Prompt 定位完成后仅短暂强调目标用户消息，帮助用户建立导航反馈；
                // Agent Activity 定位没有消息气泡，因此不设置高亮。
                val targetMessageId =
                    (visibleTimelineItems[timelineIndex] as? ChatTimelineItem.UserMessage)
                        ?.message
                        ?.id
                highlightedMessageId = targetMessageId
                if (targetMessageId != null) {
                    delay(1_800L)
                    if (highlightedMessageId == targetMessageId) highlightedMessageId = null
                }
            }
            jumpTargetKey = null
        }
    }

    if (state.filePreviewLoading || state.filePreview != null || state.filePreviewError != null) {
        FilePreviewDialog(
            preview = state.filePreview,
            loading = state.filePreviewLoading,
            failed = state.filePreviewError != null,
            onDismiss = viewModel::closeFilePreview,
        )
    }

    quoteDraft?.let { draft ->
        AlertDialog(
            onDismissRequest = { quoteDraft = null },
            title = { Text(stringResource(R.string.quote_selection_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.quote_selection_hint, MAX_QUOTED_CONTEXT_CHARS),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { quoteDraft = it.take(MAX_QUOTED_CONTEXT_CHARS) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                        minLines = 5,
                        maxLines = 10,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = draft.isNotBlank(),
                    onClick = {
                        viewModel.setQuotedContext(draft)
                        quoteDraft = null
                    },
                ) {
                    Text(stringResource(R.string.add_context))
                }
            },
            dismissButton = {
                TextButton(onClick = { quoteDraft = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    val hero = state.chatId == null
    val fullLoadFailed =
        !state.loading && state.chatId != null && state.messages.isEmpty() && state.error != null
    val connectionIssueShown = !networkAvailable || when (resolveConnectionStatus(transportStatus)) {
        ChatConnectionStatus.CONNECTING, ChatConnectionStatus.DISCONNECTED -> true
        else -> false
    }
    val inlineError =
        remember(composer.error, state.model.error, state.error, fullLoadFailed, connectionIssueShown) {
            selectChatInlineError(
                composerError = composer.error,
                modelError = state.model.error,
                timelineError = state.error,
                fullLoadFailed = fullLoadFailed,
                connectionIssueShown = connectionIssueShown,
            )
        }
    val visibleInlineError =
        inlineError?.takeUnless { error -> error.key == dismissedInlineErrorKey }
    val inlineErrorPresentation =
        remember(visibleInlineError) { visibleInlineError?.let(::resolveChatErrorPresentation) }

    LaunchedEffect(inlineError?.key) {
        // 错误清除或切换为另一条错误后，允许未来再次展示同一类别。这里不能直接清理
        // ViewModel error，否则可能改变发送失败后的草稿恢复与模型回滚状态。
        if (inlineError?.key != dismissedInlineErrorKey) dismissedInlineErrorKey = null
    }

    val activeWorkspaceScope = state.workspaceScope ?: state.workspaces?.defaultScope
    val workspaceEditable =
        // 选择器只属于尚未创建 chatId 的新主题，并额外读取 Gateway 的项目切换能力。
        // 首发期间锁住选择，避免可见工作区与已经提交的请求快照指向不同目录。
        state.chatId == null &&
            state.activeTurnId == null &&
            !composer.sending

    // 根导航的选择先于 Repository 的加载结果。任意一个会话标识或加载阶段变化都丢弃旧面板和焦点请求。
    val commandPicker = remember(selectedConversationKey, state.sessionKey, state.loading) { SlashCommandPickerState() }
    val commandChoices = remember(state.slashCommands, composer.recentCommands) {
        slashCommandChoices(state.slashCommands, composer.recentCommands)
    }
    val commandPickerVisible = commandPicker.isOpen && commandChoices.isNotEmpty() &&
        composer.canChooseSlashCommand(!state.loading && !composer.sending)
    DisposableEffect(commandPickerVisible) {
        // 根界面的快捷切换胶囊悬在聊天上方，面板可见时暂时收起；左侧列表仍保有自己的点击与滚动。
        onCommandPickerVisibilityChange(commandPickerVisible)
        onDispose { if (commandPickerVisible) onCommandPickerVisibilityChange(false) }
    }

    val composerContent: @Composable () -> Unit = {
        // 只在会话身份一致时展示持久化队列，避免切换后的首帧出现上一会话的操作。
        if (!state.loading && state.sessionKey != null && queue.sessionKey == state.sessionKey) {
            ChatQueueControls(
                state = queue,
                // 已建立会话即使空闲也允许显式存入队列，不将入队与流式回复时长绑定。
                canEnqueue = !composer.sending && !composer.deliveryUnconfirmed && !composer.hydrating &&
                    composer.encodingCount == 0 && (composer.text.isNotBlank() || composer.attachments.isNotEmpty() ||
                        !composer.quotedContext.isNullOrBlank()),
                canSend = state.activeTurnId == null && !state.loading && state.error == null && !state.blocksQueuedSend &&
                    state.sendingTurnIds.isEmpty() && !composer.sending,
                canGuide = state.activeTurnId != null && state.stoppingTurnId == null && !composer.sending,
                viewModel = viewModel,
            )
        }
        // 会话切换时重建输入法的编辑缓冲和附件浮层。加载中只显示同尺寸的空输入栏，
        // 草稿、附件和主操作在目标会话就绪后才呈现，底部位置由同一套 inset 保持。
        key(state.sessionKey, state.loading) {
            Composer(
                state = if (state.loading) LoadingComposerState else composer,
                active = !state.loading && state.activeTurnId != null,
                stopping = state.stoppingTurnId != null,
                enabled = !state.loading,
                commandChoices = commandChoices,
                commandPicker = commandPicker,
                skills = state.skills,
                cliApps = state.cliApps,
                mcpPresets = state.mcpPresets,
                isHero = hero,
                onTextChange = viewModel::updateText,
                onSelectSkillMention = viewModel::selectSkillMention,
                onSelectCapabilityMention = viewModel::selectCapabilityMention,
                onSend = viewModel::send,
                onStop = viewModel::stop,
                onRemoveAttachment = viewModel::removeAttachment,
                onClearQuote = viewModel::clearQuotedContext,
                onPickImages = {
                    imagePicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onPickFiles = { filePicker.launch(arrayOf("*/*")) },
                workspaceScope = activeWorkspaceScope.takeIf { hero },
                workspaceCatalog = state.workspaces.takeIf { hero },
                workspaceEditable = workspaceEditable && hero,
                browseWorkspace = viewModel::browseWorkspaceDirectories,
                resolveWorkspace = viewModel::resolveWorkspaceDirectory,
                onWorkspaceSelected = viewModel::setDraftWorkspaceScope,
            )
        }
    }

    // 页面骨架固定为“顶部状态栏 + 中间消息区 + 底部 Composer”。
    // Composer 不再覆盖消息列表，因此消息区只需要负责自己的滚动和跳转。
    // 与双栏会话区和标准顶部栏共用 surface，动态色下也保持整页底色连续。
    SlashCommandPickerHost(
        state = commandPicker,
        commands = commandChoices,
        visible = commandPickerVisible,
        onSelect = viewModel::selectSlashCommand,
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
    ) {
        ChatTopStatusBar(
            title = title,
            transportStatus = transportStatus,
            networkAvailable = networkAvailable,
            onOpenDrawer = onOpenDrawer,
            onOpenSessionInfo = { sessionInfoOpen = true },
            modifier = Modifier.dismissImeAfterTouch(),
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .align(Alignment.CenterHorizontally)
                .widthIn(max = CHAT_COLUMN_MAX_WIDTH)
                .fillMaxWidth()
                .dismissImeAfterTouch()
                .then(if (onOpenDrawer != null) Modifier.pointerInput(onOpenDrawer) {
                    // 只监听消息区中部 50% 的右滑，避免抢占系统返回手势边缘；
                    // 阈值略高于 touch slop，防止滚动或点击时误触发 Drawer。
                    var active = false
                    var accumulatedDrag = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { start ->
                            active = start.x in (size.width * 0.25f)..(size.width * 0.75f)
                            accumulatedDrag = 0f
                        },
                        onDragEnd = {
                            active = false
                            accumulatedDrag = 0f
                        },
                        onDragCancel = {
                            active = false
                            accumulatedDrag = 0f
                        },
                    ) { _, dragAmount ->
                        if (active && dragAmount > 0f) {
                            accumulatedDrag += dragAmount
                            if (accumulatedDrag >= DRAWER_OPEN_DRAG_THRESHOLD.toPx()) {
                                onOpenDrawer()
                                active = false
                                accumulatedDrag = 0f
                            }
                        }
                    }
                } else Modifier),
        ) {
            if (state.loading) {
                ChatTimelineLoadingSkeleton(Modifier.fillMaxSize())
            } else if (fullLoadFailed) {
                ChatLoadFailure(
                    onRetry = viewModel::refresh,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (hero) {
                EmptyChat(Modifier.fillMaxSize())
            } else {
                // 只淡入当前会话的消息。切到另一个会话时立即卸载旧列表，避免旧内容下的操作
                // 或滚动位置回写到新会话。流式更新不改变这个动画的身份。
                key(sessionKey) {
                    val timelineAlpha = remember { Animatable(0.5f) }
                    LaunchedEffect(timelineAlpha) {
                        timelineAlpha.animateTo(1f, NanobotMotion.effectsFast())
                    }
                    MessageList(
                        listState = listState,
                        state = state,
                        timelineItems = visibleTimelineItems,
                        loadOlder = viewModel::loadOlder,
                        onQuote = { quoteDraft = normalizeQuotedContext(it) },
                        onPreview = viewModel::previewFile,
                        onLoadSubagentActivity = viewModel::loadSubagentActivity,
                        onFork = { messageId, beforeUserIndex ->
                            viewModel.fork(messageId, beforeUserIndex, forkTitle)
                        },
                        onRetry = viewModel::retry,
                        resolveMediaUrl = viewModel::resolveMediaUrl,
                        highlightedMessageId = highlightedMessageId,
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = timelineAlpha.value },
                        autoFollow = autoFollow,
                    )
                }
            }

            JumpToLatestMessagesVisibility(
                visible = !state.loading && !hero && listState.canScrollForward,
                unreadCount = unreadTurnCount,
                modifier =
                    Modifier.align(Alignment.BottomEnd)
                        // 该入口必须覆盖在时间轴之上，不能重新占据一整行布局高度。靠右放置既避开
                        // 正文阅读主轴，也和输入框的发送动作形成稳定的右侧辅助操作区。
                        .padding(end = spacing.md, bottom = spacing.sm),
                onClick = {
                    // 从 Prompt Navigator 跳转历史消息时会暂停自动跟随；用户主动回到最新消息
                    // 后必须恢复该状态，后续新增或流式消息才能继续自然跟随列表尾部。
                    val headerOffset = if (state.hasMoreBefore) 1 else 0
                    val lastIndex = headerOffset + visibleTimelineItems.lastIndex
                    if (lastIndex >= 0) {
                        autoFollow = true
                        coroutineScope.launch {
                            // 主工作区已将原始消息映射为时间轴单元；这里必须使用相同索引体系，
                            // 并复用可处理超长正文的底部定位函数，避免跳到错误消息或只到单元顶部。
                            listState.scrollToTimelineBottom(lastIndex)
                        }
                    }
                },
            )
        }

        // 提示与输入区各自占位；系统栏和键盘边距统一由始终存在的输入区处理。
        Box(
            Modifier.align(Alignment.CenterHorizontally)
                .widthIn(max = if (hero) NEW_TOPIC_COMPOSER_MAX_WIDTH else CHAT_COLUMN_MAX_WIDTH)
                .fillMaxWidth()
                .padding(horizontal = spacing.md),
        ) {
            bottomNotice()
        }

        // 历史会话的输入区与正文同宽；新对话的输入区和工作区选择器一起收窄并居中。
        // IME inset 仍由 Composer 独立处理，不在外层重复计算键盘高度。
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = if (hero) NEW_TOPIC_COMPOSER_MAX_WIDTH else CHAT_COLUMN_MAX_WIDTH)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.End,
        ) {
            if (!state.loading) {
                // 选择文件遇到的问题和发送错误各自保留，优先展示直接输入产生的错误。
                val feedbackModifier = Modifier.padding(horizontal = spacing.md).padding(top = spacing.sm)
                val recovery = state.recovery?.takeIf { it.needsDecision }
                val failure = state.turnFailure
                val retry = state.modelRetry
                if (recovery != null || failure != null) {
                    val canSwitch = state.model.enabled && state.model.pendingPreset == null &&
                        !state.isChannelHistory && state.activeTurnId == null && !composer.sending
                    ChatTurnFailureNotice(
                        state = state,
                        actionsEnabled = canSwitch && !state.recoveryActionPending,
                        recoveryReady = canSwitch && !state.recoveryActionPending &&
                            state.recoveryConnectionGeneration != null && state.sendingTurnIds.isEmpty(),
                        onDismiss = {
                            if (recovery != null) viewModel.resolveRecovery(recovery.id, resume = false)
                            else if (failure != null) viewModel.dismissTurnFailure(failure)
                        },
                        onContinue = { recovery?.let { viewModel.resolveRecovery(it.id, resume = true) } },
                        onSwitchModel = openModelPicker,
                        modifier = feedbackModifier,
                    )
                } else if (retry != null) {
                    ChatModelRetryStatus(retry, modifier = feedbackModifier)
                } else if (state.recovery?.status == "resuming" && state.activeTurnId == null) {
                    ChatRecoveryProgress(modifier = feedbackModifier)
                } else if (composer.attachmentRejections.isNotEmpty() && visibleInlineError?.source != ChatErrorSource.COMPOSER) {
                    ChatInlineErrorNotice(
                        presentation = ChatErrorPresentation(
                            titleRes = R.string.chat_attachment_rejections_title,
                            bodyRes = R.string.chat_error_generic_body,
                            isWarning = true,
                        ),
                        onDismiss = viewModel::dismissAttachmentRejections,
                        modifier = Modifier.padding(horizontal = spacing.md).padding(top = spacing.sm),
                        attachmentRejections = composer.attachmentRejections,
                    )
                } else inlineErrorPresentation?.let { presentation ->
                    ChatInlineErrorNotice(
                        presentation = presentation,
                        onDismiss = {
                            // 只记录当前信号的 key；底层状态保留到原有用户操作或状态转换自然清理。
                            dismissedInlineErrorKey = visibleInlineError?.key
                        },
                        modifier = Modifier.padding(horizontal = spacing.md).padding(top = spacing.sm),
                    )
                }
            }
            composerContent()
        }
    }

    // 与当前会话绑定的二级弹层。
    PromptNavigatorSheet(
        messages = state.messages,
        visible = promptNavigatorOpen,
        onClose = { promptNavigatorOpen = false },
        onJumpToPrompt = { messageId -> jumpTargetKey = "user:$messageId" },
    )

    SessionInfoSheet(
        title = title,
        networkAvailable = networkAvailable,
        sessionKey = state.sessionKey,
        workspaceName = activeWorkspaceScope?.displayName(),
        workspaceAccessLabel = activeWorkspaceScope?.let { scope ->
            // 详情只展示当前作用域中的访问模式，选择后由 Gateway 回传新作用域再更新。
            stringResource(
                if (scope.accessMode == WorkspaceAccessMode.FULL) R.string.workspace_access_full
                else R.string.workspace_access_default,
            )
        },
        modelName = state.model.displayLabel,
        transportStatus = transportStatus,
        hasPromptNavigator = state.sessionKey != null && hasUserPrompts,
        hasWorkspaceAccess = activeWorkspaceScope != null && !state.isChannelHistory,
        renamePending = conversationRenamePending,
        renameFailed = conversationMutationError != null,
        loadJobs = viewModel.loadSessionAutomations,
        visible = sessionInfoOpen,
        onRename = { updatedTitle ->
            // 标题写入交给会话列表，并携带时间线当前身份，避免切换期间改到另一条会话。
            state.sessionKey?.let { onRenameConversation(it, updatedTitle) }
        },
        onClearRenameError = onClearConversationMutationError,
        onOpenPromptNavigator = {
            sessionInfoOpen = false
            promptNavigatorOpen = true
        },
        onOpenModel = if (state.isChannelHistory) null else ({
            sessionInfoOpen = false
            openModelPicker()
        }),
        onOpenWorkspaceAccess = {
            sessionInfoOpen = false
            accessDialogOpen = true
        },
        onOpenConnectionSettings = onOpenConnectionSettings?.let { openSettings ->
            {
                // 先关闭详情，排障返回后直接回到原会话，并沿用根导航的草稿和阅读位置恢复。
                sessionInfoOpen = false
                openSettings()
            }
        },
        onClose = { sessionInfoOpen = false },
    )

    if (modelDialogOpen) {
        ModelPresetDialog(
            model = state.model,
            disabled = state.loading || state.activeTurnId != null || state.isChannelHistory || composer.sending,
            onChange = viewModel::changeModelPreset,
            onRefresh = viewModel::refreshModelCatalog,
            onDismiss = { modelDialogOpen = false },
        )
    }

    // 渠道历史继承 Gateway 权限；普通会话断线时保留查看能力，避免点击后排队写入。
    if (accessDialogOpen && activeWorkspaceScope != null && !state.isChannelHistory) {
        WorkspaceAccessDialog(
            scope = activeWorkspaceScope,
            controls = state.workspaces?.controls,
            disabled = state.activeTurnId != null || composer.sending ||
                (state.chatId != null && transportStatus != TransportStatus.OPEN),
            onChange = viewModel::setWorkspaceScope,
            onDismiss = { accessDialogOpen = false },
        )
    }
}

/**
 * 隔离 AnimatedVisibility 的作用域解析。
 *
 * Chat 主体同时嵌套 ColumnScope 与 BoxScope，直接在内部调用 AnimatedVisibility 会让 Compose 的
 * ColumnScope 扩展重载产生隐式接收者冲突。把动画包在普通 Composable 中，既保留淡入淡出，也让
 * 外层 Box 只负责右下角定位，不引入额外布局高度。
 */
@Composable
private fun JumpToLatestMessagesVisibility(
    visible: Boolean,
    unreadCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 组合 M3E 淡入缩放与快速弹簧，使悬浮“回到底部”入口出现和退场更自然轻盈。
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(NanobotMotion.effectsFast()) + scaleIn(
            animationSpec = NanobotMotion.spatialFast(),
            initialScale = 0.82f,
        ),
        exit = fadeOut(NanobotMotion.effectsFast()) + scaleOut(
            animationSpec = NanobotMotion.spatialFast(),
            targetScale = 0.82f,
        ),
        modifier = modifier,
    ) {
        JumpToLatestMessagesButton(unreadCount = unreadCount, onClick = onClick)
    }
}

/**
 * 显示紧凑的“回到最新消息”悬浮入口。
 *
 * 使用高对比 tonal 圆形表面与轻描边、轻阴影浮在时间轴之上；确实有新 assistant turn 时
 * 才叠加数字 Badge。保留 48dp 标准触控面积与完整读屏语义。
 */
@Composable
private fun JumpToLatestMessagesButton(
    unreadCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description =
        if (unreadCount > 0) {
            stringResource(R.string.jump_to_latest_messages_with_count, unreadCount)
        } else {
            stringResource(R.string.jump_to_latest_messages)
        }
    Box(modifier = modifier.size(52.dp)) {
        Surface(
            onClick = onClick,
            modifier =
                Modifier.align(Alignment.BottomStart)
                    .size(48.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = description
                    },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 3.dp,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            ),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        if (unreadCount > 0) {
            Badge(
                modifier = Modifier.align(Alignment.TopEnd),
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ) {
                // Badge 最多显示 9+，避免两位以上数字撑大悬浮入口；TalkBack 仍通过按钮语义
                // 朗读真实数量，因此视觉压缩不会损失可访问性信息。
                Text(text = unreadBadgeLabel(unreadCount))
            }
        }
    }
}

/**
 * 将可见的 assistant/tool 记录折叠为“回复轮次”key。
 *
 * 同一 turn 中的 reasoning、工具进度和最终正文可能对应多条 UiMessage，但对用户只算一条新回复；
 * 旧历史缺少 turnId 时才回退 message id，确保不会因为流式内容变化重复增加 Badge。
 */
internal fun incomingAssistantTurnKeys(messages: List<UiMessage>): List<String> =
    messages.asSequence()
        .filter { message -> message.role == "assistant" || message.role == "tool" }
        .map { message ->
            message.turnId?.let { turnId -> "turn:$turnId" } ?: "message:${message.id}"
        }
        .distinct()
        .toList()

/**
 * 只统计已确认边界之后新增的回复轮次。
 *
 * 加载更早历史会把消息插到列表头部；若简单做集合差集，旧历史会被误判为新消息。这里以最后一个
 * 已确认 key 作为边界，只检查其后的尾部增量，从而同时兼容历史分页和正常的新回复追加。
 */
internal fun unreadIncomingTurnCount(
    currentKeys: List<String>,
    acknowledgedKeys: Set<String>,
): Int {
    val lastAcknowledgedIndex = currentKeys.indexOfLast(acknowledgedKeys::contains)
    return currentKeys
        .drop(lastAcknowledgedIndex + 1)
        .count { key -> key !in acknowledgedKeys }
}

/** Badge 视觉最多展示 9+；真实数量由按钮的 contentDescription 完整提供。 */
internal fun unreadBadgeLabel(unreadCount: Int): String =
    if (unreadCount > 9) "9+" else unreadCount.coerceAtLeast(0).toString()

/**
 * 首次加载使用时间轴骨架而不是孤立转圈，保持页面三段式结构稳定，也让用户明确知道正在加载
 * “消息内容”而不是整个应用。骨架不使用无限动画，避免低端设备和测试环境产生额外重组负担。
 */
@Composable
private fun ChatTimelineLoadingSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Surface(
            modifier = Modifier.align(Alignment.End).fillMaxWidth(0.62f).height(70.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(18.dp),
        ) {}
        Surface(
            modifier = Modifier.fillMaxWidth(0.42f).height(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.small,
        ) {}
        Surface(
            modifier = Modifier.fillMaxWidth().height(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.small,
        ) {}
        Surface(
            modifier = Modifier.fillMaxWidth(0.88f).height(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.small,
        ) {}
        Surface(
            modifier = Modifier.fillMaxWidth(0.72f).height(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.small,
        ) {}
    }
}

/** 只有“会话主体完全加载失败且没有任何可展示消息”时才占用时间轴中心。 */
@Composable
private fun ChatLoadFailure(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // NanobotErrorState 本身既可用于页面也可用于局部区域；外层 Box 只负责把完整加载失败
    // 放回时间轴中心，不改变共享组件的默认布局语义。
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        NanobotErrorState(
            title = stringResource(R.string.chat_load_failed_title),
            message = stringResource(R.string.chat_load_failed_body),
            retryLabel = stringResource(R.string.refresh),
            onRetry = onRetry,
        )
    }
}

@Composable
internal fun EmptyChat(modifier: Modifier = Modifier) {
    val spacing = NanobotThemeDefaults.spacing
    BoxWithConstraints(modifier = modifier) {
        // 由扣除输入区和键盘后的实际高度驱动，跟随系统 IME 的每一帧自然收紧留白。
        // 空间宽裕时把欢迎语放到靠近输入区的位置，空间紧张时优先缩小装饰，正文保持同一字号。
        val room = ((maxHeight - 128.dp) / 152.dp).coerceIn(0f, 1f)
        val markRoom = ((maxHeight - 82.dp) / 94.dp).coerceIn(0f, 1f)
        val markSize = 56.dp * markRoom
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(vertical = spacing.xs + spacing.md * room),
            contentAlignment = BiasAlignment(horizontalBias = 0f, verticalBias = 0.62f * room),
        ) {
            Column(
                // 窄窗保留两侧留白；宽窗限制引导文案行长，让猫标、标题和说明形成一组。
                modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().padding(horizontal = spacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (markSize > 0.dp) {
                    Icon(
                        painter = painterResource(DesignR.drawable.nanobot_mark),
                        contentDescription = null,
                        // 窗口再缩小时让猫标在变得难以辨认前淡出，布局仍按同一高度连续收拢。
                        modifier = Modifier.size(markSize).graphicsLayer {
                            alpha = ((markSize - 14.dp) / 14.dp).coerceIn(0f, 1f)
                        },
                        tint = Color.Unspecified,
                    )
                    Spacer(Modifier.height(spacing.md * markRoom))
                }
                Text(
                    text = stringResource(R.string.empty_title),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(spacing.xxs))
                Text(
                    text = stringResource(R.string.empty_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
