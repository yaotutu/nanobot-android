package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotSearchBar
import com.nanobot.android.core.persistence.ConversationShortcutPreferences
import com.nanobot.android.core.persistence.ConversationShortcutWindow

/** Settings 只消费应用传入的会话选项；固定操作通过回调交给当前 Gateway 身份的本机偏好。 */
data class ConversationShortcutOption(
    val key: String,
    val title: String,
    // 工作区和摘要来自会话现有投影，仅用于在设置中辨认候选和筛选。
    val workspaceName: String? = null,
    val preview: String = "",
)

data class ConversationShortcutSettings(
    val preferences: ConversationShortcutPreferences,
    val conversations: List<ConversationShortcutOption>,
    val onWindowChange: (ConversationShortcutWindow) -> Unit,
    val onPinnedChange: (String, Boolean) -> Unit,
)

internal fun LazyListScope.conversationShortcutSettings(
    settings: ConversationShortcutSettings,
    queryState: TextFieldState,
) {
    item(key = "shortcut-window") {
        SettingsGroup(stringResource(R.string.shortcut_active_window)) {
            Column(Modifier.selectableGroup()) {
                ConversationShortcutWindow.entries.forEach { choice ->
                    val selected = choice == settings.preferences.window
                    ListItem(
                        headlineContent = {
                            Text(
                                if (choice == ConversationShortcutWindow.OFF) stringResource(R.string.shortcut_window_off)
                                else stringResource(R.string.shortcut_window_minutes, choice.minutes),
                            )
                        },
                        trailingContent = { RadioButton(selected = selected, onClick = null) },
                        modifier = Modifier.selectable(selected, role = Role.RadioButton) { settings.onWindowChange(choice) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
        }
    }
    item(key = "shortcut-picker") {
        GroupSpacer(16.dp)
        SettingsGroup(stringResource(R.string.shortcut_pinned_conversations), grouped = false) {
            val keyboard = LocalSoftwareKeyboardController.current
            // 与会话列表共用输入与清除动作。键盘搜索键只收起键盘，保留当前筛选结果和勾选状态。
            NanobotSearchBar(
                state = queryState,
                placeholder = stringResource(R.string.shortcut_search_conversations),
                clearContentDescription = stringResource(R.string.shortcut_clear_search),
                onSearch = { keyboard?.hide() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    // 固定项优先，同一组仍按会话原有顺序展示；移动列表行时沿用会话键，保持勾选状态与行身份一致。
    val query = queryState.text.toString().trim()
    val matches = settings.conversations.filter {
        it.title.contains(query, ignoreCase = true) ||
            it.workspaceName.orEmpty().contains(query, ignoreCase = true) ||
            it.preview.contains(query, ignoreCase = true)
    }.sortedByDescending { it.key in settings.preferences.pinnedKeys }
    items(matches, key = { "shortcut-pin:${it.key}" }) { conversation ->
        val checked = conversation.key in settings.preferences.pinnedKeys
        val detail = listOfNotNull(conversation.workspaceName, conversation.preview)
            .map(String::trim)
            .filter { it.isNotEmpty() && it != conversation.title }
            .distinct()
            .joinToString(" · ")
        ListItem(
            headlineContent = { Text(conversation.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingContent = detail.takeIf(String::isNotEmpty)?.let { supporting ->
                { Text(supporting, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            },
            trailingContent = { Checkbox(checked = checked, onCheckedChange = null) },
            modifier = Modifier.toggleable(checked, role = Role.Checkbox) { settings.onPinnedChange(conversation.key, it) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
    if (matches.isEmpty()) item(key = "shortcut-picker-empty") {
        Column(Modifier.padding(vertical = 16.dp)) {
            Text(
                text = stringResource(if (query.isBlank()) R.string.shortcut_no_conversations else R.string.shortcut_no_matches),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // 无匹配项时可原地恢复完整名单，即使搜索框已滚出视口，也不会改动已固定的会话。
            if (query.isNotBlank()) {
                TextButton(onClick = queryState::clearText) {
                    Text(stringResource(R.string.shortcut_clear_search))
                }
            }
        }
    }
}
