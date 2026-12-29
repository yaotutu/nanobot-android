package com.nanobot.android.feature.chat.composer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.model.SlashCommand
import com.nanobot.android.feature.chat.R

/** 只保存当前聊天窗格的临时交互状态。切换会话时由调用方换掉整个实例，不恢复旧草稿焦点。 */
internal class SlashCommandPickerState {
    var isOpen by mutableStateOf(false)
        private set
    var focusRequest by mutableStateOf<ComposerFocusReturn?>(null)
        private set
    private var focusOnCancel: ComposerFocusReturn? = null

    fun open(focusOnCancel: ComposerFocusReturn?) {
        this.focusOnCancel = focusOnCancel
        focusRequest = null
        isOpen = true
    }

    fun dismiss(restoreInput: Boolean = true) {
        // 权限变化后的关闭与主动取消走同一条路径，但只有主动取消能恢复上一段输入。
        if (!isOpen) return
        isOpen = false
        focusRequest = focusOnCancel.takeIf { restoreInput }
    }

    fun select(command: SlashCommand, onSelect: (SlashCommand) -> Unit) {
        // 连续触摸和退场期间只允许选择一次。草稿更新后才请求焦点，使参数从新命令的末尾继续输入。
        if (!isOpen) return
        isOpen = false
        onSelect(command)
        focusRequest = ComposerFocusReturn.Keyboard.takeIf { command.acceptsArgs }
    }

    fun consumeFocusRequest() {
        focusRequest = null
    }
}

/** 外接键盘或已收起软键盘时，取消只恢复焦点；停靠软键盘正在使用时一起恢复。 */
internal enum class ComposerFocusReturn { Focus, Keyboard }

/** 命令会替换文本，已有正文不能进入点选流程。附件等上下文继续由原草稿持有。 */
internal fun ComposerUiState.canChooseSlashCommand(editable: Boolean): Boolean =
    editable && (text.isEmpty() || text == "/") && !voice.isRecording && !voice.isTranscribing

/** 将命令选择器叠在聊天窗格内，遮罩和触摸范围自然止于调用方给出的会话区边界。 */
@Composable
internal fun SlashCommandPickerHost(
    state: SlashCommandPickerState,
    commands: List<SlashCommand>,
    visible: Boolean,
    onSelect: (SlashCommand) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier) {
        Column(
            modifier = Modifier.fillMaxSize().then(
                // 遮罩挡住聊天内容时，禁止键盘焦点重新进入底下的聊天区。独立的侧栏仍可获得焦点。
                if (visible) Modifier.focusProperties { onEnter = { cancelFocusChange() } }.focusGroup()
                    .clearAndSetSemantics { hideFromAccessibility() } else Modifier,
            ),
            content = content,
        )
        if (visible) {
            SlashCommandPicker(
                commands = commands,
                onDismiss = { state.dismiss() },
                onSelect = { command -> state.select(command, onSelect) },
            )
        }
    }
}

/** 沿会话区的安全可用范围居中。标题和关闭按钮固定，只有命令列表参与滚动。 */
@Composable
private fun SlashCommandPicker(
    commands: List<SlashCommand>,
    onDismiss: () -> Unit,
    onSelect: (SlashCommand) -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(closeFocus) { closeFocus.requestFocus() }
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.matchParentSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.28f))
                // 局部遮罩消费聊天区的点击并支持取消，读屏使用面板的明确关闭按钮。
                .clickable(interactionSource = null, indication = null, onClick = onDismiss)
                .clearAndSetSemantics {},
        )
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Surface(
                modifier = Modifier.align(Alignment.Center).widthIn(max = 440.dp).fillMaxWidth()
                    .semantics { isTraversalGroup = true }.focusGroup(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                // 宽屏也保留面板上下的会话上下文，短窗和大字体继续通过列表滚动访问尾部。
                Column(Modifier.fillMaxWidth().heightIn(max = 424.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.slash_commands_label),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        IconButton(onClick = onDismiss, modifier = Modifier.focusRequester(closeFocus)) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.close))
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 20.dp))
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        items(commands, key = SlashCommand::command) { command ->
                            val label = listOf(command.command, command.argHint).filter(String::isNotBlank).joinToString(" ")
                            val description = command.description.ifBlank { command.title }
                            ListItem(
                                headlineContent = { Text(label, style = MaterialTheme.typography.titleSmall) },
                                supportingContent = { Text(description, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clickable(role = Role.Button) { onSelect(command) },
                            )
                        }
                    }
                }
            }
        }
    }
}
