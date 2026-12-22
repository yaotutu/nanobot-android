package com.nanobot.android.feature.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.model.ChatModelSelection
import com.nanobot.android.feature.chat.model.ModelCatalogStatus

/** 选择器只消费 Gateway 给出的预设，模型和凭据的创建、编辑均由服务端负责。 */
@Composable
internal fun ModelPresetDialog(
    model: ChatModelSelection,
    disabled: Boolean,
    onChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    var requestedPreset by remember { mutableStateOf<String?>(null) }

    // 服务端确认后才关闭弹窗。切换失败时保持原选择，错误留在当前操作的上下文内。
    LaunchedEffect(requestedPreset, model.pendingPreset, model.error, model.activePreset) {
        val requested = requestedPreset ?: return@LaunchedEffect
        if (model.pendingPreset == null && model.error == null && model.activePreset == requested) {
            onDismiss()
        }
    }

    val pending = model.pendingPreset != null
    val canSwitch = !pending && !disabled && model.enabled && model.catalogStatus == ModelCatalogStatus.Ready

    AlertDialog(
        onDismissRequest = { if (!pending) onDismiss() },
        title = { Text(stringResource(R.string.model_select_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (model.catalogStatus) {
                    ModelCatalogStatus.Loading -> Text(stringResource(R.string.model_catalog_loading))
                    ModelCatalogStatus.Failed -> Text(stringResource(R.string.model_catalog_failed))
                    ModelCatalogStatus.Ready -> if (model.presets.isEmpty()) {
                        Text(stringResource(R.string.model_catalog_empty))
                    }
                }
                if (model.presets.isNotEmpty()) {
                    // 请求期间保留列表位置和原有选中项，读屏也能分别读到已选与不可操作状态。
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).selectableGroup()) {
                        items(model.presets, key = { it.name }) { preset ->
                            val selected = preset.name == model.activePreset
                            val label = if (preset.isDefault) stringResource(R.string.model_catalog_default)
                            else preset.label.ifBlank { preset.name }
                            ListItem(
                                headlineContent = { Text(label) },
                                supportingContent = if (label == preset.model) null else {
                                    { Text(preset.model, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                                },
                                trailingContent = {
                                    if (preset.name == model.pendingPreset) {
                                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    } else if (selected) {
                                        Icon(Icons.Rounded.Check, contentDescription = null)
                                    }
                                },
                                colors = ListItemDefaults.colors(
                                    containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surface,
                                ),
                                modifier = Modifier.selectable(
                                    selected = selected,
                                    enabled = canSwitch,
                                    role = Role.RadioButton,
                                ) {
                                    if (selected) onDismiss() else {
                                        requestedPreset = preset.name
                                        onChange(preset.name)
                                    }
                                },
                            )
                        }
                    }
                }
                if (requestedPreset != null && model.error != null) {
                    Text(
                        stringResource(R.string.chat_error_model_body),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        dismissButton = if (model.catalogStatus == ModelCatalogStatus.Failed) {
            { TextButton(onClick = onRefresh) { Text(stringResource(R.string.model_catalog_retry)) } }
        } else null,
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !pending) { Text(stringResource(R.string.close)) }
        },
    )
}
