package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.persistence.ConversationShortcutPreferences
import com.nanobot.android.core.persistence.ConversationShortcutWindow

/** Settings 只消费应用传入的会话选项；固定操作通过回调交给当前 Gateway 身份的本机偏好。 */
data class ConversationShortcutOption(val key: String, val title: String)

data class ConversationShortcutSettings(
    val preferences: ConversationShortcutPreferences,
    val conversations: List<ConversationShortcutOption>,
    val onWindowChange: (ConversationShortcutWindow) -> Unit,
    val onPinnedChange: (String, Boolean) -> Unit,
)

internal fun LazyListScope.conversationShortcutSettings(
    settings: ConversationShortcutSettings,
    query: String,
    onQueryChange: (String) -> Unit,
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
            // 搜索仅过滤下方的会话选项，勾选立即写入，不随查询清空已选项。
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                label = { Text(stringResource(R.string.shortcut_search_conversations)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    // 列表沿用详情页的 LazyColumn，避免会话很多时一次性布局所有行。选中时位置不跳动。
    val matches = settings.conversations.filter { it.title.contains(query.trim(), ignoreCase = true) }
    items(matches, key = { "shortcut-pin:${it.key}" }) { conversation ->
        val checked = conversation.key in settings.preferences.pinnedKeys
        ListItem(
            headlineContent = { Text(conversation.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingContent = { Checkbox(checked = checked, onCheckedChange = null) },
            modifier = Modifier.toggleable(checked, role = Role.Checkbox) { settings.onPinnedChange(conversation.key, it) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
    if (matches.isEmpty()) item(key = "shortcut-picker-empty") {
        Box(Modifier.padding(vertical = 16.dp)) {
            Text(
                text = stringResource(if (query.isBlank()) R.string.shortcut_no_conversations else R.string.shortcut_no_matches),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
