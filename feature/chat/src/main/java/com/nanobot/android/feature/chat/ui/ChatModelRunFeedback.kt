package com.nanobot.android.feature.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nanobot.android.feature.chat.ChatModelRetry
import com.nanobot.android.feature.chat.ChatUiState
import com.nanobot.android.feature.chat.R
import kotlinx.coroutines.delay
import kotlin.math.ceil

/** 只渲染 Gateway 已报告的进度。倒计时归零后继续显示重试状态，等待真正的终态帧。 */
@Composable
internal fun ChatModelRetryStatus(retry: ChatModelRetry, modifier: Modifier = Modifier) {
    val seconds by produceState(0, retry.retryAtElapsedMs) {
        value = 0
        val deadline = retry.retryAtElapsedMs ?: return@produceState
        do {
            val remaining = deadline - System.nanoTime() / 1_000_000L
            value = ceil(remaining.coerceAtLeast(0) / 1000.0).toInt()
            if (value > 0) delay(1000L)
        } while (value > 0)
    }
    val attempt = retry.event.attempt?.takeIf { it > 0 }
    val maximum = retry.event.maxAttempts?.takeIf { attempt != null && it >= attempt }
    val label = when {
        retry.event.state == "exhausted" -> stringResource(R.string.chat_model_retry_exhausted)
        attempt != null && maximum != null -> stringResource(R.string.chat_model_retry_attempts, attempt, maximum)
        attempt != null -> stringResource(R.string.chat_model_retry_attempt, attempt)
        else -> stringResource(R.string.chat_model_retrying)
    }
    Text(
        text = if (seconds > 0) stringResource(R.string.chat_model_retry_wait, label, seconds) else label,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 回合失败和恢复状态共用一条提示；恢复决策优先，关闭该提示会明确提交 Gateway 的 dismiss。 */
@Composable
internal fun ChatTurnFailureNotice(
    state: ChatUiState,
    actionsEnabled: Boolean,
    recoveryReady: Boolean,
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
    onSwitchModel: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val recovery = state.recovery?.takeIf { it.needsDecision }
    val failure = state.turnFailure
    val modelFailure = recovery?.reason == "model_request_failed" || failure?.kind == "model"
    val errorKind = recovery?.errorKind ?: failure?.errorKind
    val title = if (modelFailure) when (errorKind) {
        "rate_limit" -> R.string.chat_model_rate_limit
        "authentication" -> R.string.chat_model_authentication
        "billing" -> R.string.chat_model_billing
        "connection" -> R.string.chat_model_connection
        "timeout" -> R.string.chat_model_timeout
        "server" -> R.string.chat_model_server
        "unsupported_image", "image_request_rejected" -> R.string.chat_model_image
        "context_window_exceeded" -> R.string.chat_model_context
        else -> R.string.chat_model_run_failed
    } else if (recovery != null) R.string.chat_recovery_interrupted else R.string.chat_turn_failed
    val body = when {
        state.recoveryActionFailed -> R.string.chat_recovery_action_failed
        recovery?.replyPreserved == true -> R.string.chat_recovery_reply_preserved
        recovery?.canContinue == false -> R.string.chat_recovery_unavailable
        modelFailure -> R.string.chat_model_run_failed_body
        else -> R.string.chat_turn_failed_body
    }
    val hasAlternative = state.model.presets.any {
        !it.isDefault && it.name.isNotBlank() && it.name != state.model.activePreset
    }
    val showContinue = recovery != null && recovery.canContinue != false
    val preferSettings = errorKind == "authentication" || errorKind == "billing" || errorKind == "connection"
    ChatInlineErrorNotice(
        presentation = ChatErrorPresentation(title, body),
        onDismiss = onDismiss,
        dismissEnabled = recovery == null || recoveryReady,
        modifier = modifier,
        actions = {
            if (modelFailure || showContinue) {
                // 窄屏或大字体时让文字按钮自然换行，避免缩水触控区或截断动作。
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (preferSettings || (modelFailure && !hasAlternative)) {
                        TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.model_settings)) }
                    }
                    if (modelFailure && hasAlternative) {
                        TextButton(onClick = onSwitchModel, enabled = actionsEnabled) {
                            Text(stringResource(R.string.chat_model_switch))
                        }
                    }
                    if (showContinue) {
                        TextButton(onClick = onContinue, enabled = recoveryReady) {
                            Text(stringResource(R.string.chat_recovery_continue))
                        }
                    }
                }
            }
        },
    )
}

/** 恢复请求确认后到新回合开始之前，保留简短状态反馈。 */
@Composable
internal fun ChatRecoveryProgress(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.chat_recovery_resuming),
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
