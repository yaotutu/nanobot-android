package com.nanobot.android.feature.chat.ui

import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.composer.AttachmentRejection
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotThemeDefaults

internal const val CHAT_INLINE_ERROR_TEST_TAG = "chat_inline_error"
internal const val CHAT_INLINE_ERROR_DISMISS_TEST_TAG = "chat_inline_error_dismiss"

/**
 * 显示在 Composer 上方的可关闭错误条。
 *
 * 该组件只负责视觉和关闭事件，不直接清理 ViewModel/Repository 错误。关闭状态由 ChatScreen
 * 以错误 key 维护，因此不会破坏发送、模型切换或时间轴状态机。可修正的提示礼貌播报，真正失败
 * 立即播报；关闭按钮仍保留独立节点和至少 48dp 触控区。
 */
@Composable
internal fun ChatInlineErrorNotice(
    presentation: ChatErrorPresentation,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    attachmentRejections: List<AttachmentRejection> = emptyList(),
    dismissEnabled: Boolean = true,
    actions: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val statusColors = NanobotThemeDefaults.statusColors
    val containerColor = if (presentation.isWarning) statusColors.warningContainer else colors.errorContainer
    val contentColor = if (presentation.isWarning) statusColors.onWarningContainer else colors.onErrorContainer
    val accentColor = if (presentation.isWarning) statusColors.warning else colors.error

    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .testTag(CHAT_INLINE_ERROR_TEST_TAG)
                .semantics {
                    liveRegion = if (presentation.isWarning) LiveRegionMode.Polite else LiveRegionMode.Assertive
                },
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                modifier = Modifier.padding(top = 2.dp).size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(
                modifier = Modifier.weight(1f).padding(vertical = 2.dp),
            ) {
                Text(
                    text = stringResource(presentation.titleRes),
                    style = MaterialTheme.typography.labelLarge,
                )
                if (attachmentRejections.isEmpty()) {
                    Text(
                        text = stringResource(presentation.bodyRes),
                        modifier = Modifier.padding(top = 2.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor,
                    )
                } else {
                    // 多选失败仍逐项可读，但失败列表占用固定上限，为输入区和停靠键盘留出空间。
                    LazyColumn(Modifier.padding(top = 2.dp).heightIn(max = 88.dp)) {
                        items(attachmentRejections) { rejection ->
                            val reason = when (rejection.reason) {
                                "too_many_attachments" -> R.string.chat_error_attachment_count_title
                                "too_large" -> R.string.chat_error_attachment_size_title
                                "total_too_large" -> R.string.chat_attachments_total_too_large
                                "unsupported_type" -> R.string.chat_error_attachment_type_title
                                "empty_file" -> R.string.chat_error_attachment_empty_title
                                else -> R.string.chat_attachment_unreadable
                            }
                            Text(
                                text = stringResource(
                                    R.string.chat_attachment_rejection_detail,
                                    rejection.name ?: stringResource(R.string.media_file),
                                    stringResource(reason),
                                ),
                                modifier = Modifier.padding(bottom = 2.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                // 操作属于调用方。普通输入错误沿用原布局，恢复提示可在同一组件中放置实际可用的动作。
                actions()
            }
            IconButton(
                onClick = onDismiss,
                enabled = dismissEnabled,
                modifier =
                    Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag(CHAT_INLINE_ERROR_DISMISS_TEST_TAG),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.dismiss_chat_error),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
