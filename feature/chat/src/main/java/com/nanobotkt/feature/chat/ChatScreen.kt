package com.nanobotkt.feature.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nanobotkt.core.designsystem.NanobotEmptyState
import com.nanobotkt.core.designsystem.NanobotErrorState
import com.nanobotkt.core.designsystem.NanobotThemeDefaults
import com.nanobotkt.core.model.UiMessage
import com.nanobotkt.core.model.displayName
import com.nanobotkt.core.transport.TransportStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 从聊天消息区中部右滑打开左侧 Drawer 的触发阈值。
 * 选用 48dp：高于系统 touch slop，降低误触；同时低于半屏，不需要大幅移动就能打开。
 */
private val DRAWER_OPEN_DRAG_THRESHOLD = 48.dp

/** Chat 页面组合入口与顶部状态区域。复杂消息和输入组件按职责放在同包文件中。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    title: String,
    onOpenDrawer: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenModelSettings: () -> Unit,
    onToggleTheme: () -> Unit = {},
    transportStatus: TransportStatus,
    workspaceOptions: List<WorkspaceOption> = emptyList(),
    conversationItems: List<ConversationListItem> = emptyList(),
    archivedConversationItems: List<ConversationListItem> = emptyList(),
    selectedConversationKey: String? = null,
    onSelectConversation: (ConversationListItem) -> Unit = {},
    onNewConversation: () -> Unit = {},
    onToggleConversationPinned: (String) -> Unit = {},
    onRenameConversation: (ConversationListItem, String) -> Unit = { _, _ -> },
    conversationMutationError: String? = null,
    onClearConversationMutationError: () -> Unit = {},
    onArchiveConversation: (String) -> Unit = {},
    onDeleteConversation: (ConversationListItem) -> Unit = {},
    onSessionCreated: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val composer by viewModel.composer.collectAsStateWithLifecycle()
    val queue by viewModel.queue.collectAsStateWithLifecycle()
    // 新会话首次发送后 Repository 会先发布会话标识，队列入口无需等待 Sidebar 刷新。
    LaunchedEffect(state.sessionKey) { viewModel.loadQueueForSession(state.sessionKey) }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val queueHead = queue.queue.items.firstOrNull()
    val queueConnection by viewModel.queueConnectionGeneration.collectAsStateWithLifecycle(initialValue = null)
    // 连线恢复、发送回执或当前轮次结束都可能解除出队条件；未知记录只核对，不会重发。
    LaunchedEffect(
        lifecycleState, queueConnection, state.sessionKey, state.activeTurnId, state.loading,
        state.sendingTurnIds, composer.sending, queue.sessionKey, queueHead?.id, queueHead?.delivery,
    ) {
        val sessionKey = state.sessionKey
        if (lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && queueConnection != null &&
            !state.loading && state.sendingTurnIds.isEmpty() && !composer.sending &&
            sessionKey != null && queue.sessionKey == sessionKey && queueHead != null
        ) {
            viewModel.reconcileQueueHead(sessionKey, queueHead.id)
        }
    }
    val spacing = NanobotThemeDefaults.spacing
    val context = LocalContext.current
    val forkTitle = stringResource(R.string.fork_title, title)
    var quoteDraft by remember { mutableStateOf<String?>(null) }
    var promptNavigatorOpen by remember { mutableStateOf(false) }
    var sessionInfoOpen by remember { mutableStateOf(false) }
    var modelDialogOpen by remember { mutableStateOf(false) }
    var accessDialogOpen by remember { mutableStateOf(false) }
    // 关闭错误条只影响当前页面的视觉反馈，不清理 ViewModel 或 Repository 中的业务错误。
    // key 绑定会话，避免用户切换会话后旧页面的关闭选择错误地隐藏新会话反馈。
    var dismissedInlineErrorKey by remember(state.sessionKey) { mutableStateOf<String?>(null) }
    // 这是纯 UI 临时状态，不进入 AppViewModel/SavedStateHandle；会话业务选择仍由 Root
    // 的 SessionSelection 负责，避免把 Bottom Sheet 的动画生命周期混入会话竞态保护。
    var conversationSheetOpen by rememberSaveable { mutableStateOf(false) }
    val imagePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(8)) {
            viewModel.addAttachments(it)
        }
    val filePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
            viewModel.addAttachments(it)
        }

    LaunchedEffect(state.sessionKey) { state.sessionKey?.let(onSessionCreated) }

    LaunchedEffect(state.sessionKey) {
        // 会话配置弹层绑定当前会话；切换时统一关闭，避免用户误把旧配置操作应用到新会话。
        promptNavigatorOpen = false
        sessionInfoOpen = false
        modelDialogOpen = false
        accessDialogOpen = false
    }

    val hasUserPrompts =
        remember(state.messages) {
            // 顶部菜单只在 Prompt 导航实际存在可定位条目时启用；失败消息不属于
            // 已执行 Prompt，不能仅凭 role=user 就错误显示入口。
            extractPromptAnchors(state.messages).isNotEmpty()
        }
    val listState = rememberLazyListState()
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
    val isUserDragging by listState.interactionSource.collectIsDraggedAsState()
    var jumpTargetKey by remember { mutableStateOf<String?>(null) }
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }
    var menuDismissSignal by remember { mutableStateOf(0) }
    var autoFollow by remember { mutableStateOf(true) }
    val incomingTurnKeys =
        remember(state.messages) {
            incomingAssistantTurnKeys(state.messages)
        }
    // 已确认的 key 只用于当前会话内的视觉提示，不属于业务未读状态。用户位于底部或开启
    // auto-follow 时，当前所有 assistant turn 都视为已看到；用户向上浏览后才开始累计尾部新增 turn。
    var acknowledgedIncomingTurnKeys by
        remember(state.sessionKey) { mutableStateOf(incomingTurnKeys.toSet()) }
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

    LaunchedEffect(state.sessionKey) {
        // 新会话从底部开始；旧会话的手动浏览状态不能泄漏到新会话。
        autoFollow = true
    }
    LaunchedEffect(incomingTurnKeys, autoFollow) {
        if (autoFollow) {
            // 流式 delta 会不断修改同一条消息，但 turn key 不变，因此这里不会把每个 token
            // 当成一条新消息；同时在底部自动跟随时立即确认，避免按钮短暂闪出错误 Badge。
            acknowledgedIncomingTurnKeys = incomingTurnKeys.toSet()
        }
    }
    LaunchedEffect(listState, state.sessionKey, isUserDragging) {
        snapshotFlow { isUserDragging to listState.canScrollForward }
            .collect { (dragging, canScrollForward) ->
                if (dragging) {
                    // isScrollInProgress 同时包含程序化滚动；若用它判断，首次自动定位和点击“新消息”
                    // 也会错误关闭 auto-follow。interactionSource 只表示用户手指拖动，因此只有用户
                    // 真正离开尾部时才暂停跟随；用户在底部轻微拖动但没有离开时仍保持跟随。
                    autoFollow = !canScrollForward
                    // 长按菜单锚定在消息附近。用户开始拖动后立即关闭，防止 Popup 悬浮在已经
                    // 移走的消息位置上；递增信号避免让列表直接持有每条消息的展开状态。
                    menuDismissSignal += 1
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
    val inlineError =
        remember(composer.error, state.model.error, state.error, fullLoadFailed) {
            selectChatInlineError(
                composerError = composer.error,
                modelError = state.model.error,
                timelineError = state.error,
                fullLoadFailed = fullLoadFailed,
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
    val currentConversation =
        remember(conversationItems, state.sessionKey, selectedConversationKey) {
            // 已持久化会话可能先出现在 ChatRepository、稍后才进入 Sidebar；只有找到 Sidebar
            // 对应项时才开放重命名，确保修改继续复用同一条乐观更新和失败回滚链路。
            val currentKey = state.sessionKey ?: selectedConversationKey
            (conversationItems + archivedConversationItems).firstOrNull { item -> item.key == currentKey }
        }
    val workspaceEditable =
        // Workspace 选择只属于“尚未创建 chatId 的新主题”。历史会话进入 Chat 后，即使服务端
        // 返回了 workspace_scope，也只能展示原范围，不能把新建会话的选择逻辑误用于历史会话修改。
        // 这里不能再用 canChangeProject 关闭入口：该字段描述的是已建立连接下的项目切换能力，
        // 而新建会话本来就需要把用户选中的路径随 new_chat 一起提交。发送中的竞态仍由 sending
        // 保护，避免请求已开始后又改变草稿范围。
        state.chatId == null &&
            state.activeTurnId == null &&
            !composer.sending

    val composerContent: @Composable () -> Unit = {
        // 只在会话身份一致时展示持久化队列，避免切换后的首帧出现上一会话的操作。
        if (state.sessionKey != null && queue.sessionKey == state.sessionKey) {
            ChatQueueControls(
                state = queue,
                // 已建立会话即使空闲也允许显式存入队列，不将入队与流式回复时长绑定。
                canEnqueue = !composer.sending && !composer.hydrating &&
                    composer.encodingCount == 0 && (composer.text.isNotBlank() || composer.attachments.isNotEmpty() ||
                        !composer.quotedContext.isNullOrBlank()),
                canSend = state.activeTurnId == null && !state.loading && state.error == null &&
                    state.sendingTurnIds.isEmpty() && !composer.sending,
                canGuide = state.activeTurnId != null && state.stoppingTurnId == null && !composer.sending,
                viewModel = viewModel,
            )
        }
        Composer(
            state = composer,
            active = state.activeTurnId != null,
            stopping = state.stoppingTurnId != null,
            slashCommands = state.slashCommands,
            skills = state.skills,
            cliApps = state.cliApps,
            mcpPresets = state.mcpPresets,
            isHero = hero,
            onTextChange = viewModel::updateText,
            onSelectSlashCommand = viewModel::selectSlashCommand,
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
            workspaceOptions = workspaceOptions,
            workspaceEditable = workspaceEditable && hero,
            onWorkspaceSelected = viewModel::setDraftWorkspaceScope,
        )
    }

    // 页面骨架固定为“顶部状态栏 + 中间消息区 + 底部 Composer”。
    // Composer 不再覆盖消息列表，因此消息区只需要负责自己的滚动和跳转。
    Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ChatTopStatusBar(
            title = title,
            transportStatus = transportStatus,
            onOpenDrawer = onOpenDrawer,
            onOpenSettings = onOpenSettings,
            onOpenSessionInfo = { sessionInfoOpen = true },
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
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
                },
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
                MessageList(
                    listState = listState,
                    state = state,
                    timelineItems = visibleTimelineItems,
                    loadOlder = viewModel::loadOlder,
                    onQuote = { quoteDraft = normalizeQuotedContext(it) },
                    onPreview = viewModel::previewFile,
                    onFork = { messageId, beforeUserIndex ->
                        viewModel.fork(messageId, beforeUserIndex, forkTitle, onSessionCreated)
                    },
                    onRetry = viewModel::retry,
                    resolveMediaUrl = viewModel::resolveMediaUrl,
                    highlightedMessageId = highlightedMessageId,
                    menuDismissSignal = menuDismissSignal,
                    modifier = Modifier.fillMaxSize(),
                    autoFollow = autoFollow,
                )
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

        if (!state.loading) {
            inlineErrorPresentation?.let { presentation ->
                ChatInlineErrorNotice(
                    presentation = presentation,
                    onDismiss = {
                        // 只记录当前信号的 key；底层状态保留到原有用户操作或状态转换自然清理。
                        dismissedInlineErrorKey = visibleInlineError?.key
                    },
                    modifier = Modifier.padding(start = spacing.md, top = spacing.sm, end = spacing.md),
                )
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
        sessionKey = state.sessionKey,
        workspaceName = activeWorkspaceScope?.displayName(),
        modelName = state.model.displayLabel,
        transportStatus = transportStatus,
        hasPromptNavigator = state.sessionKey != null && hasUserPrompts,
        hasWorkspaceAccess = activeWorkspaceScope != null,
        renamePending = currentConversation?.pending == true,
        renameFailed = conversationMutationError != null,
        loadJobs = viewModel.loadSessionAutomations,
        visible = sessionInfoOpen,
        onRename = { updatedTitle ->
            // 不在 Chat 内直接写标题；Sidebar item 是跨入口共享的 UI 契约，重命名后顶部、
            // 会话列表和持久化状态会沿同一条 Repository 流同步或一起回滚。
            currentConversation?.let { item -> onRenameConversation(item, updatedTitle) }
        },
        onClearRenameError = onClearConversationMutationError,
        onOpenPromptNavigator = {
            sessionInfoOpen = false
            promptNavigatorOpen = true
        },
        onOpenModel = {
            sessionInfoOpen = false
            modelDialogOpen = true
        },
        onOpenWorkspaceAccess = {
            sessionInfoOpen = false
            accessDialogOpen = true
        },
        onClose = { sessionInfoOpen = false },
    )

    ConversationListSheet(
        items = conversationItems,
        archivedItems = archivedConversationItems,
        selectedKey = selectedConversationKey,
        visible = conversationSheetOpen,
        onDismiss = { conversationSheetOpen = false },
        onSelect = { item ->
            conversationSheetOpen = false
            onSelectConversation(item)
        },
        onNewTopic = {
            conversationSheetOpen = false
            onNewConversation()
        },
        onTogglePinned = onToggleConversationPinned,
        onRename = onRenameConversation,
        onArchive = onArchiveConversation,
        onDelete = onDeleteConversation,
    )

    if (modelDialogOpen) {
        ModelPresetDialog(
            model = state.model,
            disabled = state.activeTurnId != null || composer.sending,
            onChange = viewModel::changeModelPreset,
            onOpenSettings = onOpenModelSettings,
            onDismiss = { modelDialogOpen = false },
        )
    }

    if (accessDialogOpen && activeWorkspaceScope != null) {
        WorkspaceAccessDialog(
            scope = activeWorkspaceScope,
            controls = state.workspaces?.controls,
            disabled = state.activeTurnId != null || composer.sending,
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
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        JumpToLatestMessagesButton(unreadCount = unreadCount, onClick = onClick)
    }
}

/**
 * 显示紧凑的“回到最新消息”悬浮入口。
 *
 * 普通离底状态只显示向下箭头；确实有新 assistant turn 时才叠加数字 Badge。这样“滚动到底部”
 * 与“收到新消息”共享同一入口，但不会用常驻大胶囊遮挡正文或误导用户。
 */
@Composable
private fun JumpToLatestMessagesButton(
    unreadCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentDescription =
        if (unreadCount > 0) {
            stringResource(R.string.jump_to_latest_messages_with_count, unreadCount)
        } else {
            stringResource(R.string.jump_to_latest_messages)
        }
    Box(modifier = modifier.size(52.dp)) {
        FilledTonalIconButton(
            onClick = onClick,
            modifier =
                Modifier.align(Alignment.BottomStart)
                    // FilledTonalIconButton 保留 Material 规定的 48dp 触控面积；视觉上仍只是紧凑
                    // 圆形按钮，不再像旧胶囊一样把时间轴向上推开一整行。
                    .size(48.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = contentDescription,
                modifier = Modifier.size(22.dp),
            )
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
            modifier = Modifier.align(Alignment.End).fillMaxWidth(0.68f).height(74.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            shape = MaterialTheme.shapes.extraLarge,
        ) {}
        Surface(
            modifier = Modifier.fillMaxWidth(0.42f).height(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            shape = MaterialTheme.shapes.small,
        ) {}
        Surface(
            modifier = Modifier.fillMaxWidth().height(18.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            shape = MaterialTheme.shapes.small,
        ) {}
        Surface(
            modifier = Modifier.fillMaxWidth(0.88f).height(18.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            shape = MaterialTheme.shapes.small,
        ) {}
        Surface(
            modifier = Modifier.fillMaxWidth(0.72f).height(18.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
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
    // 空会话只是时间轴尚无内容，不应抢过输入框成为视觉主角。标题下补充一行低强调说明，
    // 让用户明确这是可开始输入的新会话，而不是加载失败或数据缺失。
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        NanobotEmptyState(
            title = stringResource(R.string.empty_title),
            description = stringResource(R.string.empty_body),
        )
    }
}
