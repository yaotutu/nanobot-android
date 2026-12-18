package com.nanobot.android.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.nanobot.android.core.designsystem.NanobotStatusLabel
import com.nanobot.android.core.designsystem.NanobotStatusTone

/** 网页搜索表单按提供商的凭据类型确定可用字段与保存内容。 */
@Composable
internal fun WebSearchPage(
    state: SettingsUiState,
    showBrandLogos: Boolean,
    onSave: (WebSearchSettingsUpdate) -> Unit,
) {
    val settings = state.payload?.webSearch
    val web = state.payload?.web
    if (settings == null || web == null) {
        UnavailableSettingsPage("Web search")
        return
    }

    var provider by rememberSaveable(settings.provider) { mutableStateOf(settings.provider) }
    // 搜索密钥只在当前表单内存中保留，进程恢复时重新输入。
    var apiKey by remember(settings.provider) { mutableStateOf("") }
    var baseUrl by rememberSaveable(settings.baseUrl) { mutableStateOf(settings.baseUrl.orEmpty()) }
    var maxResults by rememberSaveable(settings.maxResults) { mutableStateOf(settings.maxResults) }
    var timeout by rememberSaveable(settings.timeout) { mutableStateOf(settings.timeout) }
    var useJinaReader by
        rememberSaveable(web.fetch.useJinaReader) { mutableStateOf(web.fetch.useJinaReader) }
    var showApiKey by rememberSaveable { mutableStateOf(false) }
    var keyEditing by rememberSaveable { mutableStateOf(false) }
    var wasSaving by remember { mutableStateOf(false) }

    val selectedProvider =
        settings.providers.firstOrNull { it.name == provider } ?: settings.providers.firstOrNull()
    val acceptsApiKey =
        selectedProvider?.credential == "api_key" ||
            selectedProvider?.credential == "optional_api_key"
    val requiresApiKey = selectedProvider?.credential == "api_key"
    val hasExistingSecret =
        acceptsApiKey && provider == settings.provider && !settings.apiKeyHint.isNullOrBlank()
    val showKeyInput = acceptsApiKey && (!hasExistingSecret || keyEditing)
    val missingCredential =
        (requiresApiKey && apiKey.isBlank() && !hasExistingSecret) ||
            (selectedProvider?.credential == "base_url" && baseUrl.isBlank())
    val dirty =
        provider != settings.provider ||
            apiKey.isNotBlank() ||
            baseUrl != settings.baseUrl.orEmpty() ||
            maxResults != settings.maxResults ||
            timeout != settings.timeout ||
            useJinaReader != web.fetch.useJinaReader
    val saving = "web" in state.pending

    LaunchedEffect(saving) {
        if (wasSaving && !saving && state.error == null) {
            apiKey = ""
            keyEditing = false
            showApiKey = false
        }
        wasSaving = saving
    }

    SettingsGroup("Web search") {
        FormSettingRow("Provider") {
            PillPicker(
                value = provider,
                options = settings.providers.map { it.name to it.label }.withCurrent(provider),
                showProviderLogos = showBrandLogos,
                onSelected = {
                    provider = it
                    apiKey = ""
                    keyEditing = false
                    showApiKey = false
                    baseUrl = if (it == settings.provider) settings.baseUrl.orEmpty() else ""
                },
            )
        }
        if (selectedProvider?.credential == "none") {
            CardDivider()
            FormSettingRow("Credentials") {
                NanobotStatusLabel(
                    label = "No credential required",
                    tone = NanobotStatusTone.Success,
                )
            }
        }
        if (acceptsApiKey) {
            CardDivider()
            FormSettingRow(
                title = "API key",
                description = "Stored by the gateway and never shown in full again.",
            ) {
                if (showKeyInput) {
                    SecretPillTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        placeholder =
                            if (hasExistingSecret) "Enter a replacement key" else "Enter API key",
                        visible = showApiKey,
                        onToggleVisibility = { showApiKey = !showApiKey },
                    )
                } else {
                    StoredSecretField(
                        hint = settings.apiKeyHint ?: "Configured",
                        onEdit = { keyEditing = true },
                    )
                }
            }
        }
        if (selectedProvider?.credential == "base_url") {
            CardDivider()
            FormSettingRow(
                title = "Base URL",
                description = "Endpoint used by this search provider.",
            ) {
                PillTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    placeholder = "https://…",
                )
            }
        }
    }

    GroupSpacer()
    SettingsGroup("Behavior") {
        FormSettingRow("Max results") {
            NumberStepper(value = maxResults, range = 1..10, onValueChange = { maxResults = it })
        }
        CardDivider()
        FormSettingRow("Timeout") {
            NumberStepper(
                value = timeout,
                range = 1..120,
                suffix = "s",
                onValueChange = { timeout = it },
            )
        }
        CardDivider()
        FormSettingRow(
            title = "Jina reader",
            description = "Use Jina Reader for web_fetch when available.",
        ) {
            ToggleSetting(checked = useJinaReader, onCheckedChange = { useJinaReader = it })
        }
        SettingsSaveFooter(
            dirty = dirty,
            saving = saving,
            pendingRestart = state.restartPendingFor("runtime", "browser", "web"),
            disabledMessage =
                if (missingCredential) "Enter the credential required by this provider." else null,
            error = state.error,
            onSave = {
                onSave(
                    WebSearchSettingsUpdate(
                        provider = provider,
                        apiKey =
                            apiKey.trim().let { key ->
                                when {
                                    key.isNotEmpty() -> key
                                    selectedProvider?.credential == "optional_api_key" &&
                                        keyEditing -> ""
                                    else -> null
                                }
                            },
                        baseUrl =
                            baseUrl.trim().takeIf { selectedProvider?.credential == "base_url" },
                        maxResults = maxResults,
                        timeout = timeout,
                        useJinaReader = useJinaReader,
                    )
                )
            },
        )
    }
}
