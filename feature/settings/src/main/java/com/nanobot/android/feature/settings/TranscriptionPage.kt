package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotStatusLabel
import com.nanobot.android.core.designsystem.NanobotStatusTone

/** 语音表单根据 Gateway 返回的转写能力展示对应配置与保存状态。 */
@Composable
internal fun TranscriptionPage(
    state: SettingsUiState,
    showBrandLogos: Boolean,
    onOpenProviders: () -> Unit,
    onSave: (TranscriptionSettingsUpdate) -> Unit,
) {
    val settings = state.payload?.transcription
    if (settings == null) {
        // 与 Image/Web section 保持一致：网关没有暴露 transcription 配置时，
        // 不展示可编辑的本地默认值，避免用户误保存一份虚构配置。
        UnavailableSettingsPage("Voice input")
        return
    }

    var enabled by rememberSaveable(settings.enabled) { mutableStateOf(settings.enabled) }
    var provider by rememberSaveable(settings.provider) { mutableStateOf(settings.provider) }
    var model by rememberSaveable(settings.model) { mutableStateOf(settings.model) }
    var language by
        rememberSaveable(settings.language) { mutableStateOf(settings.language.orEmpty()) }
    var maxDuration by
        rememberSaveable(settings.maxDurationSec) { mutableStateOf(settings.maxDurationSec) }
    var maxUpload by rememberSaveable(settings.maxUploadMb) { mutableStateOf(settings.maxUploadMb) }

    val selectedProvider = settings.providers.firstOrNull { it.name == provider }
    val providerConfigured =
        if (settings.providers.isEmpty()) {
            settings.providerConfigured
        } else {
            selectedProvider?.configured == true
        }
    val dirty =
        enabled != settings.enabled ||
            provider != settings.provider ||
            model != settings.model ||
            language != settings.language.orEmpty() ||
            maxDuration != settings.maxDurationSec ||
            maxUpload != settings.maxUploadMb
    val saving = "voice" in state.pending

    SettingsGroup("Voice input") {
        FormSettingRow(
            title = "Transcription",
            description =
                "Transcribe microphone input before sending it. Chat channel voice messages use the same settings.",
        ) {
            ToggleSetting(checked = enabled, onCheckedChange = { enabled = it })
        }
        CardDivider()
        FormSettingRow("Provider") {
            PillPicker(
                value = provider,
                options = settings.providers.map { it.name to it.label }.withCurrent(provider),
                showProviderLogos = showBrandLogos,
                onSelected = { provider = it },
            )
        }
        CardDivider()
        FormSettingRow(
            title = "Provider status",
            description = "API keys stay under providers, not in transcription settings.",
        ) {
            NanobotStatusLabel(
                label = if (providerConfigured) "Configured" else "Not configured",
                tone =
                    if (providerConfigured) NanobotStatusTone.Success
                    else NanobotStatusTone.Warning,
            )
            if (!providerConfigured) {
                Spacer(Modifier.height(9.dp))
                OutlinedButton(onClick = onOpenProviders) {
                    Text(stringResource(R.string.settings_configure_provider))
                }
            }
        }
        CardDivider()
        FormSettingRow(
            title = "Model",
            description =
                "Leave as the resolved default unless your provider needs a custom model id.",
        ) {
            PillTextField(value = model, onValueChange = { model = it })
        }
        CardDivider()
        FormSettingRow(
            title = "Language",
            description = "Optional ISO-639 hint such as en, zh, ja, or ko.",
        ) {
            PillTextField(value = language, onValueChange = { language = it }, placeholder = "Auto")
        }
        CardDivider()
        FormSettingRow("Limits") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NumberStepper(
                    value = maxDuration,
                    range = 1..600,
                    suffix = "s",
                    onValueChange = { maxDuration = it },
                )
                NumberStepper(
                    value = maxUpload,
                    range = 1..100,
                    suffix = "MB",
                    onValueChange = { maxUpload = it },
                )
            }
        }
        SettingsSaveFooter(
            dirty = dirty,
            saving = saving,
            pendingRestart = state.restartPendingFor("runtime", "voice", "transcription"),
            error = state.error,
            onSave = {
                onSave(
                    TranscriptionSettingsUpdate(
                        enabled = enabled,
                        provider = provider,
                        model = model.trim(),
                        language = language.trim(),
                        maxDurationSec = maxDuration,
                        maxUploadMb = maxUpload,
                    )
                )
            },
        )
    }
}
