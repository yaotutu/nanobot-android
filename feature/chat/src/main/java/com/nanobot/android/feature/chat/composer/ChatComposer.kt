package com.nanobot.android.feature.chat.composer

import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.model.NewTopicWorkspaceSelector
import com.nanobot.android.feature.chat.ui.ChatScreen
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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

/** Composer 只编排输入、附件、引用和发送状态；网络、文件与会话副作用仍由 ViewModel/Repository 承担。 */
@Composable
internal fun HeroComposer(
    state: ComposerUiState,
    active: Boolean,
    stopping: Boolean = false,
    slashCommands: List<SlashCommand>,
    skills: List<SkillSummary>,
    cliApps: List<CliAppInfo>,
    mcpPresets: List<McpPresetInfo>,
    onTextChange: (String, Int) -> Unit,
    onSelectSlashCommand: (SlashCommand) -> Unit,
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
        isHero = true,
        slashCommands = slashCommands,
        skills = skills,
        cliApps = cliApps,
        mcpPresets = mcpPresets,
        placeholder = stringResource(R.string.composer_placeholder),
        onTextChange = onTextChange,
        onSelectSlashCommand = onSelectSlashCommand,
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
    slashCommands: List<SlashCommand>,
    skills: List<SkillSummary>,
    cliApps: List<CliAppInfo>,
    mcpPresets: List<McpPresetInfo>,
    onTextChange: (String, Int) -> Unit,
    onSelectSlashCommand: (SlashCommand) -> Unit,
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
        isHero = false,
        slashCommands = slashCommands,
        skills = skills,
        cliApps = cliApps,
        mcpPresets = mcpPresets,
        placeholder = stringResource(R.string.composer_placeholder),
        onTextChange = onTextChange,
        onSelectSlashCommand = onSelectSlashCommand,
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ComposerLayout(
    state: ComposerUiState,
    active: Boolean,
    stopping: Boolean = false,
    isHero: Boolean = false,
    slashCommands: List<SlashCommand>,
    skills: List<SkillSummary>,
    cliApps: List<CliAppInfo>,
    mcpPresets: List<McpPresetInfo>,
    placeholder: String,
    onTextChange: (String, Int) -> Unit,
    onSelectSlashCommand: (SlashCommand) -> Unit,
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
    val draftEditable = !state.sending
    val sendEnabled =
        !active &&
            draftEditable &&
            // hydration 期间仍允许编辑，但发送必须等磁盘 revision 收敛后再开放。
            !state.hydrating &&
            !state.deliveryUnconfirmed &&
            !state.voice.isRecording &&
            !state.voice.isTranscribing &&
            hasDraft
    val slashSuggestions =
        if (state.slashMenuDismissed) emptyList()
        else visibleSlashCommands(state.text, slashCommands, active)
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
    // 按当前主题表面明度决定输入胶囊的悬浮对比：浅色用纯白表面 + 轻阴影与描边；深色用高阶灰表面 + 细描边。
    // 禁止读取 isSystemInDarkTheme()，确保应用内手动切换主题后始终一致。
    val isLightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val inputContainerColor = if (isLightSurface) {
        MaterialTheme.colorScheme.surfaceContainerLowest
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val actionActive = !stopButton && sendEnabled && hasDraft
    // 方案 A 主操作配色：
    // - 发送就绪：品牌暖橙圆形实底 + 纯白/深褐图标，承担整页交互焦点；
    // - 停止运行：柔和品牌暖橙浅底 + 暖橙方块，让用户一眼识别当前回合处于运行中；
    // - 禁用/空草稿：克制中性浅底，不喧宾夺主。
    val actionColor = when {
        stopButton -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        actionActive -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    }
    val actionContentColor = when {
        stopButton -> MaterialTheme.colorScheme.primary
        actionActive -> MaterialTheme.colorScheme.onPrimary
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                slashSuggestions.isNotEmpty() ->
                    SlashCommandSuggestions(slashSuggestions, onSelectSlashCommand)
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
                ComposerContextStrip(
                    icon = Icons.Rounded.AttachFile,
                    label = stringResource(R.string.attachments),
                ) {
                    state.attachments.take(3).forEachIndexed { index, attachment ->
                        AssistChip(
                            onClick = { onRemoveAttachment(index) },
                            enabled = draftEditable,
                            label = {
                                Text(
                                    attachment.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.remove_attachment),
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                        )
                    }
                    if (state.encodingCount > 0) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                }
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
                    // 区分首页 Hero（26dp）与会话内（22dp）容器圆角，对齐 WebUI --radius-prominent / [22px] 比例。
                    shape = RoundedCornerShape(if (isHero) 26.dp else 22.dp),
                    color = inputContainerColor,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(
                            alpha = if (isLightSurface) 0.85f else 0.6f,
                        ),
                    ),
                    tonalElevation = 0.dp,
                    shadowElevation = if (isLightSurface) 2.dp else 0.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        AttachmentMenuButton(
                            enabled =
                                draftEditable &&
                                    !state.voice.isRecording &&
                                    !state.voice.isTranscribing,
                            onPickImages = onPickImages,
                            onPickFiles = onPickFiles,
                        )
                        ComposerTextField(
                            state = state,
                            modifier = Modifier.weight(1f),
                            // Active turn 期间可以准备下一条 Draft；只有显式点击独立队列入口才会入队。
                            placeholder = placeholder,
                            textColor = MaterialTheme.colorScheme.onSurface,
                            mutedColor = mutedColor,
                            sendAllowed = sendEnabled,
                            onTextChange = onTextChange,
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

@Composable
internal fun ComposerContextStrip(
    icon: ImageVector,
    label: String,
    content: @Composable RowScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
        }
    }
}

@Composable
internal fun Composer(
    state: ComposerUiState,
    active: Boolean,
    stopping: Boolean = false,
    slashCommands: List<SlashCommand>,
    skills: List<SkillSummary>,
    cliApps: List<CliAppInfo>,
    mcpPresets: List<McpPresetInfo>,
    isHero: Boolean,
    onTextChange: (String, Int) -> Unit,
    onSelectSlashCommand: (SlashCommand) -> Unit,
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
            slashCommands = slashCommands,
            skills = skills,
            cliApps = cliApps,
            mcpPresets = mcpPresets,
            onTextChange = onTextChange,
            onSelectSlashCommand = onSelectSlashCommand,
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
            slashCommands = slashCommands,
            skills = skills,
            cliApps = cliApps,
            mcpPresets = mcpPresets,
            onTextChange = onTextChange,
            onSelectSlashCommand = onSelectSlashCommand,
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
