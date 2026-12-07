package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.persistence.MAX_STANDBY_PROMPT_LENGTH
import com.nanobot.android.core.persistence.UserPreferences

/** 由组合根提供当前 Gateway 的可绑定会话，设置模块不读取聊天或侧栏状态。 */
data class StandbyConversationChoice(val chatId: String, val title: String)

@Composable
internal fun StandbySettingsPage(
    preferences: UserPreferences,
    gatewayEndpoint: String,
    conversations: List<StandbyConversationChoice>,
    selectedConversationId: String?,
    conversationError: Boolean,
    onSelectConversation: (String?) -> Unit,
    viewModel: SettingsViewModel,
) {
    var selectingConversation by rememberSaveable { mutableStateOf(false) }
    var editingPrompt by rememberSaveable { mutableStateOf(false) }
    val automatic = stringResource(R.string.settings_standby_automatic_conversation)
    val currentTitle = if (selectedConversationId == null) automatic else
        conversations.firstOrNull { it.chatId == selectedConversationId }?.title
            ?: stringResource(R.string.settings_standby_conversation_unavailable)

    SettingsGroup(stringResource(R.string.settings_group_interface)) {
        // 偏好写入后由根导航进入待机，避免设置页和待机页各自维护开关状态。
        SettingsToggleRow(
            icon = Icons.Outlined.Mic,
            title = stringResource(R.string.settings_standby_mode),
            description = stringResource(R.string.settings_standby_mode_summary),
            checked = preferences.standbyMode,
            onChange = { viewModel.setStandbyMode(it) },
        )
    }
    GroupSpacer(16.dp)
    SettingsGroup(stringResource(R.string.settings_standby_voice_group)) {
        SettingsToggleRow(
            icon = Icons.Outlined.Mic,
            title = stringResource(R.string.settings_standby_wake_enabled),
            description = stringResource(R.string.settings_standby_wake_enabled_summary),
            checked = preferences.standbyWakeEnabled,
            onChange = { viewModel.setStandbyWakeEnabled(it) },
        )
        CardDivider()
        // 语音请求目前走同一个认证网关，唤醒词由运行中的检测服务决定。
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_standby_voice_service)) },
            supportingContent = { Text(gatewayEndpoint) },
            leadingContent = { Icon(Icons.Outlined.Dns, contentDescription = null) },
        )
        CardDivider()
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_standby_wake_word)) },
            supportingContent = { Text(stringResource(R.string.settings_standby_wake_managed, "你好天天")) },
            leadingContent = { Icon(Icons.Outlined.Mic, contentDescription = null) },
        )
        CardDivider()
        SettingsRow(
            icon = Icons.Outlined.ChatBubbleOutline,
            title = stringResource(R.string.settings_standby_conversation),
            subtitle = if (conversationError) stringResource(R.string.settings_standby_binding_error) else currentTitle,
            onClick = { selectingConversation = true },
        )
    }
    GroupSpacer(16.dp)
    SettingsGroup(stringResource(R.string.settings_standby_prompt_group)) {
        SettingsToggleRow(
            icon = Icons.Outlined.Edit,
            title = stringResource(R.string.settings_standby_prompt_enabled),
            description = stringResource(R.string.settings_standby_prompt_summary),
            checked = preferences.standbyPromptEnabled,
            onChange = { viewModel.setStandbyPromptEnabled(it) },
        )
        CardDivider()
        SettingsRow(
            icon = Icons.Outlined.Edit,
            title = stringResource(R.string.settings_standby_prompt_edit),
            subtitle = preferences.standbyPrompt.takeIf(String::isNotBlank),
            onClick = { editingPrompt = true },
        )
    }
    if (selectingConversation) {
        StandbyConversationDialog(
            options = conversations,
            selectedId = selectedConversationId,
            automatic = automatic,
            onDismiss = { selectingConversation = false },
            onSelect = { id ->
                onSelectConversation(id)
                selectingConversation = false
            },
        )
    }
    if (editingPrompt) {
        // 确认保存前只更新对话框草稿，取消或按返回键不会改变下一轮的提示词。
        var draft by rememberSaveable { mutableStateOf(preferences.standbyPrompt) }
        AlertDialog(
            onDismissRequest = { editingPrompt = false },
            title = { Text(stringResource(R.string.settings_standby_prompt_edit)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.settings_standby_prompt_group)) },
                    supportingText = {
                        Text(stringResource(R.string.settings_standby_prompt_length, draft.length, MAX_STANDBY_PROMPT_LENGTH))
                    },
                    minLines = 3,
                    maxLines = 6,
                    isError = draft.length > MAX_STANDBY_PROMPT_LENGTH,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = draft.length <= MAX_STANDBY_PROMPT_LENGTH,
                    onClick = {
                        viewModel.setStandbyPrompt(draft)
                        editingPrompt = false
                    },
                ) { Text(stringResource(R.string.settings_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editingPrompt = false }) {
                    Text(stringResource(R.string.settings_cancel))
                }
            },
        )
    }
}

@Composable
private fun StandbyConversationDialog(
    options: List<StandbyConversationChoice>,
    selectedId: String?,
    automatic: String,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_standby_conversation)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsRow(
                    icon = Icons.Outlined.ChatBubbleOutline,
                    title = automatic,
                    selected = selectedId == null,
                    showChevron = false,
                    onClick = { onSelect(null) },
                )
                if (options.isEmpty()) {
                    Text(stringResource(R.string.settings_standby_no_conversations), style = MaterialTheme.typography.bodyMedium)
                } else {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.settings_standby_find_conversation)) },
                        singleLine = true,
                    )
                    // 只组合可见候选项，长会话列表仍可在对话框内滚动。
                    LazyColumn(Modifier.heightIn(max = 240.dp)) {
                        items(options.filter { it.title.contains(query.trim(), ignoreCase = true) }, key = { it.chatId }) { choice ->
                            SettingsRow(
                                icon = Icons.Outlined.ChatBubbleOutline,
                                title = choice.title,
                                selected = choice.chatId == selectedId,
                                showChevron = false,
                                onClick = { onSelect(choice.chatId) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) }
        },
    )
}
