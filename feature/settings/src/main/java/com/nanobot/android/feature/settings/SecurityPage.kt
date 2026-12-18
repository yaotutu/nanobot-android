package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.model.RuntimeSurface

/** 负责展示访问规则，本地开关编辑后仍走既有设置保存流程。 */
@Composable
internal fun SecurityPage(state: SettingsUiState, viewModel: SettingsViewModel) {
    val payload = state.payload
    val advanced = payload?.advanced
    val currentLocalAccess = advanced?.webuiAllowLocalServiceAccess == true
    val currentAccessMode = advanced?.webuiDefaultAccessMode ?: "default"
    var localAccess by rememberSaveable(currentLocalAccess) { mutableStateOf(currentLocalAccess) }
    var accessMode by rememberSaveable(currentAccessMode) { mutableStateOf(currentAccessMode) }
    val dirty = localAccess != currentLocalAccess || accessMode != currentAccessMode
    val saving = "network" in state.pending
    val nativeSurface = payload?.runtimeSurface == RuntimeSurface.NATIVE

    SettingsGroup(if (nativeSurface) "App safety" else "Web safety") {
        // 开关与分段选择器优先水平放在右侧，窄屏或超大字体下自动降级为上下排布。
        SettingsActionRow(
            minHorizontalWidth = 280.dp,
            infoContent = {
                Text("Local Service Access", style = MaterialTheme.typography.titleMedium)
                Text(
                    text =
                        if (nativeSurface) {
                            "Allow Full Access shell commands to reach services on this device."
                        } else {
                            "Allow Full Access shell commands to reach localhost services."
                        },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            actionContent = {
                ToggleSetting(checked = localAccess, onCheckedChange = { localAccess = it })
            },
        )
        CardDivider()
        SettingsActionRow(
            minHorizontalWidth = 480.dp,
            infoContent = {
                Text("Default access", style = MaterialTheme.typography.titleMedium)
                Text(
                    text =
                        if (nativeSurface) {
                            "Used by native chats without a project-specific permission."
                        } else {
                            "Used by web chats without a project-specific permission."
                        },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            actionContent = {
                SegmentedSetting(
                    options = listOf("Default Permission", "Full Access"),
                    selectedIndex = if (accessMode == "full") 1 else 0,
                    onSelected = { accessMode = if (it == 1) "full" else "default" },
                )
            },
        )
        SettingsSaveFooter(
            dirty = dirty,
            saving = saving,
            pendingRestart = state.restartPendingFor("runtime", "security"),
            error = state.error,
            onSave = { viewModel.network(localAccess, accessMode) },
        )
    }
    Spacer(Modifier.height(20.dp))
    Text(
        text =
            "Web fetches always protect local, private, and metadata services. Core channel safety stays in config.json.",
        modifier = Modifier.padding(horizontal = 4.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}
