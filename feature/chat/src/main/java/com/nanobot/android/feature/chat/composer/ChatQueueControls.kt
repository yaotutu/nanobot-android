package com.nanobot.android.feature.chat.composer

import com.nanobot.android.feature.chat.ChatViewModel
import com.nanobot.android.feature.chat.R
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.persistence.ComposerQueueDelivery
import com.nanobot.android.core.persistence.ComposerQueueItem

/** 队列入口独立于发送/停止按钮；会话切换时关闭旧对话框，禁止向新会话提交旧条目。 */
@Composable
internal fun ChatQueueControls(
    state: ChatQueueState,
    canEnqueue: Boolean,
    canSend: Boolean,
    canGuide: Boolean,
    viewModel: ChatViewModel,
) {
    var open by remember(state.sessionKey) { mutableStateOf(false) }
    var editing by remember(state.sessionKey) { mutableStateOf<ComposerQueueItem?>(null) }
    var discarding by remember(state.sessionKey) { mutableStateOf<ComposerQueueItem?>(null) }
    // 队首决定是否能自动继续，收起状态也要展示暂停或待确认，避免用户以为队列正在发送。
    val headStatus = state.queue.items.firstOrNull()?.let { item ->
        when (item.delivery) {
            ComposerQueueDelivery.UNKNOWN -> R.string.chat_error_delivery_unknown_title
            ComposerQueueDelivery.IN_FLIGHT -> R.string.chat_queue_sending
            ComposerQueueDelivery.WAITING -> R.string.chat_queue_manual.takeUnless { item.autoSend }
        }
    }
    // 队列是发送区的辅助操作，与输入框的右侧边线对齐；无内容时不占高度。
    Row(Modifier.padding(horizontal = 16.dp)) {
        if (canEnqueue) TextButton(enabled = !state.busy, onClick = viewModel::enqueueDraft) {
            Text(stringResource(R.string.chat_queue_add))
        }
        if (state.queue.items.isNotEmpty()) TextButton(onClick = { open = true }) {
            Column {
                Text(stringResource(R.string.chat_queue_count, state.queue.items.size))
                if (headStatus != null) {
                    Text(stringResource(headStatus), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    if (state.failed) {
        Text(stringResource(R.string.chat_queue_error), modifier = Modifier.padding(horizontal = 16.dp))
    }
    if (open && editing == null && discarding == null) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.chat_queue_title)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    itemsIndexed(state.queue.items, key = { _, item -> item.id }) { index, item ->
                        val waiting = item.delivery == ComposerQueueDelivery.WAITING
                        ListItem(
                            headlineContent = {
                                Text(item.payload.text.ifBlank { stringResource(R.string.chat_queue_attachment) },
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                Column {
                                    if (!waiting) Text(stringResource(
                                        if (item.delivery == ComposerQueueDelivery.UNKNOWN) R.string.chat_queue_unknown
                                        else R.string.chat_queue_sending,
                                    ))
                                    if (waiting && !item.autoSend) Text(stringResource(R.string.chat_queue_manual))
                                    if (waiting && index == 0) TextButton(enabled = !state.busy && (canSend || canGuide),
                                        onClick = { viewModel.sendQueuedHead(item.id, guide = canGuide) }) {
                                        // Guide 补充正在运行的轮次，不是启动新轮次或提前清除队首。
                                        Text(stringResource(if (canGuide) R.string.chat_queue_guide else R.string.chat_queue_send))
                                    }
                                    if (waiting) {
                                        TextButton(enabled = !state.busy, onClick = { editing = item }) {
                                            Text(stringResource(R.string.chat_queue_edit))
                                        }
                                        if (index > 0 && state.queue.items[index - 1].delivery == ComposerQueueDelivery.WAITING) {
                                            TextButton(enabled = !state.busy, onClick = { viewModel.moveQueuedUp(item.id) }) {
                                                Text(stringResource(R.string.chat_queue_move_up))
                                            }
                                        }
                                    }
                                    if (item.delivery != ComposerQueueDelivery.IN_FLIGHT) {
                                        TextButton(enabled = !state.busy, onClick = { discarding = item }) {
                                            Text(stringResource(R.string.chat_queue_remove))
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(android.R.string.ok)) } },
        )
    }
    editing?.let { item ->
        var text by remember(item.id) { mutableStateOf(item.payload.text) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(R.string.chat_queue_edit)) },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(enabled = !state.busy && (text.isNotBlank() || item.payload.attachments.isNotEmpty() ||
                    !item.payload.quotedContext.isNullOrBlank()), onClick = {
                    viewModel.editQueued(item.id, text)
                    editing = null
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    discarding?.let { item ->
        // 删除只移除本地记录，不表示 Gateway 撤销了既有消息或任务。
        AlertDialog(
            onDismissRequest = { discarding = null },
            title = { Text(stringResource(R.string.chat_queue_remove)) },
            text = { Text(stringResource(R.string.chat_queue_remove_explanation)) },
            confirmButton = { TextButton(enabled = !state.busy, onClick = {
                viewModel.removeQueued(item.id)
                discarding = null
            }) { Text(stringResource(android.R.string.ok)) } },
            dismissButton = { TextButton(onClick = { discarding = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}
