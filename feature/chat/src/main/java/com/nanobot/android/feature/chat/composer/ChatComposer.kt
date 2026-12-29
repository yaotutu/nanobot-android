package com.nanobot.android.feature.chat.composer

import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.media.ComposerAttachment
import com.nanobot.android.feature.chat.media.FullScreenImagePreview
import com.nanobot.android.feature.chat.model.NewTopicWorkspaceSelector
import com.nanobot.android.feature.chat.ui.ChatScreen
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.model.CliAppInfo
import com.nanobot.android.core.model.McpPresetInfo
import com.nanobot.android.core.model.SkillSummary
import com.nanobot.android.core.model.SlashCommand
import com.nanobot.android.core.model.WorkspaceScope
import com.nanobot.android.core.model.WorkspacesPayload
import com.nanobot.android.core.model.WorkspaceDirectories
import com.nanobot.android.core.model.WorkspaceDirectory
import com.nanobot.android.core.designsystem.NanobotMotion
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import kotlinx.coroutines.flow.first

/** Composer 只编排输入、附件、引用和发送状态；网络、文件与会话副作用仍由 ViewModel/Repository 承担。 */
@Composable
internal fun HeroComposer(
    state: ComposerUiState,
    active: Boolean,
    stopping: Boolean = false,
    enabled: Boolean = true,
    commandChoices: List<SlashCommand>,
    commandPicker: SlashCommandPickerState,
    skills: List<SkillSummary>,
    cliApps: List<CliAppInfo>,
    mcpPresets: List<McpPresetInfo>,
    onTextChange: (String, Int) -> Unit,
    onSelectSkillMention: (SkillMentionCandidate) -> Unit,
    onSelectCapabilityMention: (CapabilityMentionCandidate) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onRemoveAttachment: (Int) -> Unit,
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
    workspaceScope: WorkspaceScope? = null,
    workspaceCatalog: WorkspacesPayload? = null,
    workspaceEditable: Boolean = false,
    browseWorkspace: (suspend (String, String) -> WorkspaceDirectories)? = null,
    resolveWorkspace: (suspend (String) -> WorkspaceDirectory)? = null,
    onWorkspaceSelected: (WorkspaceScope) -> Unit = {},
) {
    ComposerLayout(
        state = state,
        active = active,
        stopping = stopping,
        enabled = enabled,
        isHero = true,
        commandChoices = commandChoices,
        commandPicker = commandPicker,
        skills = skills,
        cliApps = cliApps,
        mcpPresets = mcpPresets,
        placeholder = stringResource(R.string.composer_placeholder),
        onTextChange = onTextChange,
        onSelectSkillMention = onSelectSkillMention,
        onSelectCapabilityMention = onSelectCapabilityMention,
        onSend = onSend,
        onStop = onStop,
        onRemoveAttachment = onRemoveAttachment,
        onPickImages = onPickImages,
        onPickFiles = onPickFiles,
        workspaceScope = workspaceScope,
        workspaceCatalog = workspaceCatalog,
        workspaceEditable = workspaceEditable,
        browseWorkspace = browseWorkspace,
        resolveWorkspace = resolveWorkspace,
        onWorkspaceSelected = onWorkspaceSelected,
    )
}

@Composable
internal fun ConversationComposer(
    state: ComposerUiState,
    active: Boolean,
    stopping: Boolean = false,
    enabled: Boolean = true,
    commandChoices: List<SlashCommand>,
    commandPicker: SlashCommandPickerState,
    skills: List<SkillSummary>,
    cliApps: List<CliAppInfo>,
    mcpPresets: List<McpPresetInfo>,
    onTextChange: (String, Int) -> Unit,
    onSelectSkillMention: (SkillMentionCandidate) -> Unit,
    onSelectCapabilityMention: (CapabilityMentionCandidate) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onRemoveAttachment: (Int) -> Unit,
    onClearQuote: () -> Unit,
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
) {
    ComposerLayout(
        state = state,
        active = active,
        stopping = stopping,
        enabled = enabled,
        isHero = false,
        commandChoices = commandChoices,
        commandPicker = commandPicker,
        skills = skills,
        cliApps = cliApps,
        mcpPresets = mcpPresets,
        placeholder = stringResource(R.string.composer_placeholder),
        onTextChange = onTextChange,
        onSelectSkillMention = onSelectSkillMention,
        onSelectCapabilityMention = onSelectCapabilityMention,
        onSend = onSend,
        onStop = onStop,
        onRemoveAttachment = onRemoveAttachment,
        onClearQuote = onClearQuote,
        onPickImages = onPickImages,
        onPickFiles = onPickFiles,
    )
}

/**
 * Chat 输入区的唯一视觉骨架。
 *
 * 这里把“附件/引用等临时上下文”和“可编辑输入框”分成两个层级：上层只承载当前草稿上下文，
 * 下层负责输入与主操作。队列入口由 ChatScreen 独立呈现，Composer 只维护一份可恢复 Draft。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ComposerLayout(
    state: ComposerUiState,
    active: Boolean,
    stopping: Boolean = false,
    enabled: Boolean = true,
    isHero: Boolean = false,
    commandChoices: List<SlashCommand>,
    commandPicker: SlashCommandPickerState,
    skills: List<SkillSummary>,
    cliApps: List<CliAppInfo>,
    mcpPresets: List<McpPresetInfo>,
    placeholder: String,
    onTextChange: (String, Int) -> Unit,
    onSelectSkillMention: (SkillMentionCandidate) -> Unit,
    onSelectCapabilityMention: (CapabilityMentionCandidate) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onRemoveAttachment: (Int) -> Unit,
    onClearQuote: () -> Unit = {},
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
    workspaceScope: WorkspaceScope? = null,
    workspaceCatalog: WorkspacesPayload? = null,
    workspaceEditable: Boolean = false,
    browseWorkspace: (suspend (String, String) -> WorkspaceDirectories)? = null,
    resolveWorkspace: (suspend (String) -> WorkspaceDirectory)? = null,
    onWorkspaceSelected: (WorkspaceScope) -> Unit = {},
) {
    val hasDraft =
        state.text.isNotBlank() ||
            state.attachments.isNotEmpty() ||
            !state.quotedContext.isNullOrBlank()
    // 产品取舍：只要服务端 turn 仍在运行，主操作始终是 Stop。即使用户已经输入下一份
    // Draft，也不能把按钮切回 Send，否则又需要维护第二条待发送消息及其结果归属状态。
    val stopButton = active
    // acceptance 等待期使用同一个不可编辑边界，避免按钮、IME、附件与引用对“当前 Draft
    // 是否还能变化”产生不一致判断。Active turn 和 hydration 期间仍允许输入；Coordinator 会让
    // hydration 期间产生的新 revision 优先于磁盘旧草稿。
    // 切换会话时调用方传入空草稿，仅保留输入栏的外形。输入框和附件入口共用锁定状态，
    // 避免时间线仍在加载时通过键盘或文件选择器修改草稿。
    val draftEditable = enabled && !state.sending
    val sendEnabled =
        !active &&
            draftEditable &&
            // hydration 期间仍允许编辑，但发送必须等磁盘 revision 收敛后再开放。
            !state.hydrating &&
            !state.deliveryUnconfirmed &&
            !state.voice.isRecording &&
            !state.voice.isTranscribing &&
            hasDraft
    val canChooseCommand = commandChoices.isNotEmpty() && state.canChooseSlashCommand(draftEditable)
    val skillSuggestions =
        if (state.slashMenuDismissed) emptyList()
        else
            skillMentionCandidates(
                skillMentionQuery(state.text, state.cursorPosition),
                skills,
                state.recentCommands,
            )
    val capabilitySuggestions =
        if (state.mentionMenuDismissed) emptyList()
        else
            capabilityMentionCandidates(
                capabilityMentionQuery(state.text, state.cursorPosition),
                cliApps,
                mcpPresets,
            )
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    // 焦点来自文本框本身，外接键盘也能获得反馈；附件弹窗或键盘可见性不直接驱动描边。
    // 请求发送期间即使焦点尚未释放也恢复空闲边框，与文本框不可编辑状态一致。
    val fieldInteractions = remember { MutableInteractionSource() }
    val fieldFocused by fieldInteractions.collectIsFocusedAsState()
    val inputFocused = draftEditable && fieldFocused
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.isImeVisible
    val focusManager = LocalFocusManager.current
    val fieldFocusRequester = remember { FocusRequester() }
    val composerWindow = LocalWindowInfo.current
    fun openCommandPicker(fromTextField: Boolean) {
        if (!canChooseCommand || commandPicker.isOpen) return
        // 打开局部面板前结束输入会话。取消时根据来源恢复原焦点及键盘，不改变编辑缓冲。
        val focusOnCancel = when {
            (fromTextField || fieldFocused) && imeVisible -> ComposerFocusReturn.Keyboard
            fromTextField || fieldFocused -> ComposerFocusReturn.Focus
            else -> null
        }
        keyboard?.hide()
        focusManager.clearFocus()
        commandPicker.open(focusOnCancel)
    }
    LaunchedEffect(commandPicker, canChooseCommand) {
        if (!canChooseCommand) commandPicker.dismiss(restoreInput = false)
    }
    LaunchedEffect(commandPicker, commandPicker.focusRequest, draftEditable) {
        val target = commandPicker.focusRequest ?: return@LaunchedEffect
        if (draftEditable) {
            // “+”弹层和输入法可能仍在交接窗口焦点，等待主窗口就绪后才恢复输入。
            snapshotFlow { composerWindow.isWindowFocused }.first { it }
            if (fieldFocusRequester.requestFocus() && target == ComposerFocusReturn.Keyboard) keyboard?.show()
        }
        commandPicker.consumeFocusRequest()
    }
    val colors = MaterialTheme.colorScheme
    // 用主题表面层级表现焦点。浅色聚焦时提亮输入面，深色同样提亮一阶；两种状态的描边同步过渡。
    val inputContainerColor by animateColorAsState(
        targetValue = when {
            colors.surface.luminance() > 0.5f ->
                if (inputFocused) colors.surfaceContainerLowest else colors.surfaceContainerLow
            inputFocused -> colors.surfaceContainerHigh
            else -> colors.surfaceContainer
        },
        animationSpec = NanobotMotion.effectsFast(),
        label = "composer-focus-surface",
    )
    val inputBorderColor by animateColorAsState(
        targetValue = if (inputFocused) {
            mutedColor.copy(alpha = 0.76f)
        } else {
            MaterialTheme.colorScheme.outlineVariant
        },
        animationSpec = NanobotMotion.effectsFast(),
        label = "composer-focus-border",
    )
    val actionActive = !stopButton && sendEnabled && hasDraft
    // 保持输入区的大面为中性底。发送就绪仅给箭头上品牌色，运行中的停止图形使用统一状态色。
    val actionColor = if (stopButton || actionActive) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    }
    val actionContentColor = when {
        stopButton -> NanobotThemeDefaults.statusColors.warning
        actionActive -> NanobotThemeDefaults.brandAccent
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    }

    Surface(
        modifier =
            Modifier.fillMaxWidth()
                // Composer 是页面布局的一部分，Insets 只作用于这一整块底栏，消息区不会被覆盖。
                .navigationBarsPadding()
                .imePadding(),
        // 底栏自身不再绘制整块色带，让时间轴的页面背景自然延伸到底部；真正需要边界的
        // 只有输入容器，避免动态配色下出现一整条厚重色带。
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            // 正文、输入框与输入上方提示共同响应显示密度，保持同一条横向基准线。
            modifier = Modifier.fillMaxWidth().padding(horizontal = NanobotThemeDefaults.spacing.md, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                skillSuggestions.isNotEmpty() ->
                    SkillMentionSuggestions(skillSuggestions, onSelectSkillMention)
                capabilitySuggestions.isNotEmpty() ->
                    CapabilityMentionSuggestions(capabilitySuggestions, onSelectCapabilityMention)
            }

            state.quotedContext?.takeIf(String::isNotBlank)?.let { quote ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Row(
                        modifier =
                            Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.FormatQuote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = quote,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        IconButton(
                            onClick = onClearQuote,
                            enabled = draftEditable,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.remove_quoted_context),
                            )
                        }
                    }
                }
            }

            if (state.attachments.isNotEmpty() || state.encodingCount > 0) {
                ComposerAttachments(
                    attachments = state.attachments,
                    encoding = state.encodingCount > 0,
                    editable = draftEditable,
                    onRemove = onRemoveAttachment,
                )
            }

            // 状态紧贴草稿，临时错误条关闭后仍可看见原消息正在等待 Gateway 确认。
            if (state.sending || state.deliveryUnconfirmed) {
                Text(
                    text = stringResource(
                        if (state.sending) R.string.chat_queue_sending else R.string.chat_error_delivery_unknown_title,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }

            workspaceScope?.let { scope ->
                NewTopicWorkspaceSelector(
                    currentScope = scope,
                    catalog = workspaceCatalog,
                    enabled = workspaceEditable,
                    browseWorkspace = browseWorkspace,
                    resolveWorkspace = resolveWorkspace,
                    onSelect = onWorkspaceSelected,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                // 输入框增长为多行时，输入胶囊仍贴住底部，避免操作区随文字高度发生垂直漂移。
                verticalAlignment = Alignment.Bottom,
            ) {
                Surface(
                    modifier =
                        Modifier.weight(1f)
                            // 测试标签只标记输入胶囊的真实视觉边界，用于验证会话按钮确实在其外侧；
                            // 不参与业务状态，也不会改变 TalkBack 的 contentDescription。
                            .testTag(CHAT_INPUT_CONTAINER_TEST_TAG),
                    // 新对话使用主题的大圆角；会话内保留紧凑轮廓，避免多行编辑区显得松散。
                    shape = if (isHero) MaterialTheme.shapes.extraLarge else RoundedCornerShape(22.dp),
                    color = inputContainerColor,
                    border = BorderStroke(1.dp, inputBorderColor),
                    tonalElevation = 0.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        ComposerAddMenuButton(
                            enabled = draftEditable && !state.voice.isRecording && !state.voice.isTranscribing,
                            onPickImages = onPickImages,
                            onPickFiles = onPickFiles,
                            commandEnabled = canChooseCommand,
                            onOpenCommands = if (commandChoices.isNotEmpty()) {
                                { openCommandPicker(fromTextField = false) }
                            } else null,
                        )
                        ComposerTextField(
                            state = state,
                            modifier = Modifier.weight(1f).focusRequester(fieldFocusRequester),
                            interactionSource = fieldInteractions,
                            // Active turn 期间可以准备下一条 Draft；只有显式点击独立队列入口才会入队。
                            placeholder = placeholder,
                            textColor = MaterialTheme.colorScheme.onSurface,
                            mutedColor = mutedColor,
                            editable = draftEditable,
                            sendAllowed = sendEnabled,
                            onTextChange = onTextChange,
                            onFirstSlash = { openCommandPicker(fromTextField = true) },
                            onSend = onSend,
                        )
                        ComposerPrimaryActionButton(
                            showSendAction = hasDraft,
                            stopButton = stopButton,
                            sendEnabled = sendEnabled,
                            sending = state.sending,
                            stopping = stopping,
                            // 悬浮输入栏右侧保留 36dp 视觉圆底（外层保持 48dp 触控区），随状态在炭黑发送与柔和停止之间切换。
                            controlColor = actionColor,
                            sendColor = actionColor,
                            sendContentColor = actionContentColor,
                            onSend = onSend,
                            onStop = onStop,
                        )
                    }
                }
            }
        }
    }
}

/** 草稿中的全部附件按发送顺序展示。只让文件列表滚动，计数和编码进度始终留在可见区域。 */
@Composable
private fun ComposerAttachments(
    attachments: List<ComposerAttachment>,
    encoding: Boolean,
    editable: Boolean,
    onRemove: (Int) -> Unit,
) {
    // 预览跟随草稿中的同一个附件实例。继续编码其他附件时保留大图，切换草稿或移除它时立即关闭。
    var previewAttachment by remember { mutableStateOf<ComposerAttachment?>(null) }
    val activePreview = previewAttachment?.takeIf { selected -> attachments.any { it === selected } }
    LaunchedEffect(previewAttachment, activePreview) {
        if (activePreview == null) previewAttachment = null
    }
    // 只统计已进入草稿的附件，仍在编码的文件由独立进度指示，避免把处理失败的文件算作待发送。
    val countLabel = pluralStringResource(R.plurals.composer_attachment_count, attachments.size, attachments.size)
    val foreground = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.clearAndSetSemantics { contentDescription = countLabel },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Rounded.AttachFile, null, Modifier.size(18.dp), tint = foreground)
                Text(attachments.size.toString(), style = MaterialTheme.typography.labelMedium, color = foreground)
            }
            Row(
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                attachments.forEachIndexed { index, attachment ->
                    val canPreview = attachment.outbound.dataUrl.startsWith("data:image/", ignoreCase = true)
                    val previewAction = if (canPreview) {
                        Modifier.clickable(role = Role.Button) { previewAttachment = attachment }
                    } else Modifier
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                modifier = Modifier.heightIn(min = 48.dp)
                                    .then(previewAction)
                                    .padding(start = 12.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (canPreview) {
                                    Icon(Icons.Rounded.Image, null, Modifier.size(16.dp), tint = foreground)
                                }
                                Text(
                                    text = attachment.name,
                                    modifier = Modifier.widthIn(max = 168.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                            // 移除是独立触控区，沿用草稿索引，同名附件也能分别操作。
                            IconButton(onClick = { onRemove(index) }, enabled = editable) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.remove_attachment),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (encoding) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
    activePreview?.let { attachment ->
        FullScreenImagePreview(
            resolvedUrl = attachment.outbound.dataUrl,
            name = attachment.name,
            onDismiss = { previewAttachment = null },
        )
    }
}

@Composable
internal fun Composer(
    state: ComposerUiState,
    active: Boolean,
    stopping: Boolean = false,
    enabled: Boolean = true,
    commandChoices: List<SlashCommand>,
    commandPicker: SlashCommandPickerState,
    skills: List<SkillSummary>,
    cliApps: List<CliAppInfo>,
    mcpPresets: List<McpPresetInfo>,
    isHero: Boolean,
    onTextChange: (String, Int) -> Unit,
    onSelectSkillMention: (SkillMentionCandidate) -> Unit,
    onSelectCapabilityMention: (CapabilityMentionCandidate) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onRemoveAttachment: (Int) -> Unit,
    onClearQuote: () -> Unit,
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
    workspaceScope: WorkspaceScope? = null,
    workspaceCatalog: WorkspacesPayload? = null,
    workspaceEditable: Boolean = false,
    browseWorkspace: (suspend (String, String) -> WorkspaceDirectories)? = null,
    resolveWorkspace: (suspend (String) -> WorkspaceDirectory)? = null,
    onWorkspaceSelected: (WorkspaceScope) -> Unit = {},
) {
    if (isHero) {
        HeroComposer(
            state = state,
            active = active,
            stopping = stopping,
            enabled = enabled,
            commandChoices = commandChoices,
            commandPicker = commandPicker,
            skills = skills,
            cliApps = cliApps,
            mcpPresets = mcpPresets,
            onTextChange = onTextChange,
            onSelectSkillMention = onSelectSkillMention,
            onSelectCapabilityMention = onSelectCapabilityMention,
            onSend = onSend,
            onStop = onStop,
            onRemoveAttachment = onRemoveAttachment,
            onPickImages = onPickImages,
            onPickFiles = onPickFiles,
            workspaceScope = workspaceScope,
            workspaceCatalog = workspaceCatalog,
            workspaceEditable = workspaceEditable,
            browseWorkspace = browseWorkspace,
            resolveWorkspace = resolveWorkspace,
            onWorkspaceSelected = onWorkspaceSelected,
        )
    } else {
        ConversationComposer(
            state = state,
            active = active,
            stopping = stopping,
            enabled = enabled,
            commandChoices = commandChoices,
            commandPicker = commandPicker,
            skills = skills,
            cliApps = cliApps,
            mcpPresets = mcpPresets,
            onTextChange = onTextChange,
            onSelectSkillMention = onSelectSkillMention,
            onSelectCapabilityMention = onSelectCapabilityMention,
            onSend = onSend,
            onStop = onStop,
            onRemoveAttachment = onRemoveAttachment,
            onClearQuote = onClearQuote,
            onPickImages = onPickImages,
            onPickFiles = onPickFiles,
        )
    }
}

/** 供 Compose 仪器测试定位输入胶囊真实边界，避免把整个底栏误当作输入框。 */
internal const val CHAT_INPUT_CONTAINER_TEST_TAG = "chat_input_container"
