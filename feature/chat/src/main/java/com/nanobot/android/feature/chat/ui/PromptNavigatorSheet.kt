package com.nanobot.android.feature.chat.ui

import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.timeline.PromptNavigatorItem
import com.nanobot.android.feature.chat.timeline.extractPromptAnchors
import com.nanobot.android.feature.chat.timeline.filterPrompts
import com.nanobot.android.feature.chat.timeline.promptSearchLabel
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotSearchBar
import com.nanobot.android.core.model.UiMessage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 在当前会话已加载的提问和 Automation 指令中查找。选中结果后仍由聊天页滚动并高亮原消息。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromptNavigatorSheet(
    messages: List<UiMessage>,
    visible: Boolean,
    onClose: () -> Unit,
    onJumpToPrompt: (String) -> Unit,
) {
    if (!visible) return

    val prompts = remember(messages) { extractPromptAnchors(messages) }
    val sourceByMessageId =
        remember(messages) {
            messages.associate { message -> message.id to message.source }
        }
    // 搜索只在本次打开的弹层内生效，重新进入或切换会话时显示完整列表。
    val searchState = rememberTextFieldState()
    val query = searchState.text.toString().trim()
    val matches = remember(prompts, query) { filterPrompts(prompts, query) }
    val listState = rememberLazyListState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    LaunchedEffect(query) {
        // 改变筛选后从结果首项开始，避免继承完整列表的旧滚动位置。
        listState.scrollToItem(0)
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
    ) {
        // 输入框位于弹层自己的窗口，使用该窗口的控制器收起键盘。
        val keyboard = LocalSoftwareKeyboardController.current
        Column(
            // 固定搜索区并为结果留出可滚动空间。键盘 inset 由 Material 弹层消费。
            modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.prompt_navigator_title),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )

            if (prompts.isEmpty()) {
                Text(
                    text = stringResource(R.string.prompt_navigator_empty),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 28.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                NanobotSearchBar(
                    state = searchState,
                    placeholder = stringResource(R.string.prompt_navigator_search),
                    clearContentDescription = stringResource(R.string.prompt_navigator_clear_search),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    onSearch = { keyboard?.hide() },
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    state = listState,
                ) {
                    if (matches.isEmpty()) item {
                        Text(
                            text = stringResource(R.string.prompt_navigator_no_results),
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    items(matches, key = PromptNavigatorItem::stableId) { prompt ->
                        val source = sourceByMessageId[prompt.messageId]
                        PromptNavigatorRow(
                            item = prompt,
                            label = promptSearchLabel(prompt, query),
                            automationLabel =
                                source?.takeIf { it.kind.equals("automation", ignoreCase = true) }
                                    ?.label,
                            onClick = {
                                // 收起输入法并关闭弹层，再跳转目标，避免键盘遮挡高亮的消息。
                                keyboard?.hide()
                                onClose()
                                onJumpToPrompt(prompt.messageId)
                            },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 56.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PromptNavigatorRow(
    item: PromptNavigatorItem,
    label: String,
    automationLabel: String?,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = (item.ordinal + 1).toString(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            automationLabel?.let { label ->
                Text(
                    text = stringResource(R.string.automation_source, label),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.createdAt > 0L) {
                Text(
                    text = promptNavigatorTime(item.createdAt),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

/** 时间只辅助区分 Prompt，不显示秒级精度，避免列表产生无意义的视觉噪声。 */
private fun promptNavigatorTime(createdAt: Long): String =
    SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()).format(Date(createdAt))
