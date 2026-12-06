package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.nanobot.android.core.designsystem.NanobotStatusLabel
import com.nanobot.android.core.designsystem.NanobotStatusTone
import com.nanobot.android.core.model.RuntimeSurface
import com.nanobot.android.core.network.GatewayServerAddressError
import com.nanobot.android.core.network.GatewayServerAddressResult
import com.nanobot.android.core.network.normalizeGatewayServerAddress

/** System、Security、Image、Voice 与 Web 等能力页。 */

/** 将严格地址校验错误映射为 Settings 内可直接展示的说明。 */
internal fun gatewayAddressErrorLabel(error: GatewayServerAddressError): String = when (error) {
    GatewayServerAddressError.EMPTY -> "Enter a Gateway address."
    GatewayServerAddressError.MISSING_SCHEME -> "Include http:// or https://."
    GatewayServerAddressError.UNSUPPORTED_SCHEME -> "Only http:// and https:// are supported."
    GatewayServerAddressError.INVALID_URL -> "Enter a valid Gateway address."
    GatewayServerAddressError.MISSING_HOST -> "The Gateway address must include a host."
    GatewayServerAddressError.EMBEDDED_CREDENTIALS -> "Do not include credentials in the address."
    GatewayServerAddressError.QUERY_NOT_ALLOWED -> "Query parameters are not allowed."
    GatewayServerAddressError.FRAGMENT_NOT_ALLOWED -> "Fragments are not allowed."
}

/**
 * Settings Gateway Manage 的提交资格纯规则。
 *
 * 规则故意不比较当前地址：同一 URL 配合新的 Secret 仍是一次完整重配。Secret 只做空白判断，
 * 不 trim、不规范化，避免改变服务端定义的不透明凭据值。
 */
internal fun canSubmitGatewayReconfiguration(
    address: GatewayServerAddressResult,
    bootstrapSecret: String,
    submitting: Boolean,
): Boolean = address is GatewayServerAddressResult.Valid &&
    bootstrapSecret.isNotBlank() &&
    !submitting

@Composable
internal fun SystemPage(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    connectionStatus: String,
    gatewayEndpoint: String,
    onReconnect: () -> Unit,
    onReconfigureGateway: (serverUrl: String, bootstrapSecret: String) -> Unit,
    reconfigurationInProgress: Boolean,
    reconfigurationError: String?,
    reconfigurationSuccessGeneration: Long,
) {
    val payload = state.payload
    val service = state.apiService
    var serverUrl by rememberSaveable(gatewayEndpoint) { mutableStateOf(gatewayEndpoint) }
    // Bootstrap Secret 是一次性提交凭据，禁止使用 rememberSaveable。旋转屏幕或进程恢复后
    // 主动清空比把凭据写入 Bundle 更安全；地址不是秘密，可以保留编辑进度。
    var bootstrapSecret by remember { mutableStateOf("") }
    var editedSinceFailure by remember { mutableStateOf(false) }
    var editingGateway by rememberSaveable { mutableStateOf(reconfigurationInProgress) }
    var handledSuccess by rememberSaveable { mutableStateOf(reconfigurationSuccessGeneration) }
    val normalizedAddress = normalizeGatewayServerAddress(serverUrl)
    val addressError = (normalizedAddress as? GatewayServerAddressResult.Invalid)?.error
    val canSubmit = canSubmitGatewayReconfiguration(
        address = normalizedAddress,
        bootstrapSecret = bootstrapSecret,
        submitting = reconfigurationInProgress,
    )

    LaunchedEffect(reconfigurationSuccessGeneration, gatewayEndpoint) {
        if (handledSuccess != reconfigurationSuccessGeneration) {
            handledSuccess = reconfigurationSuccessGeneration
            // 成功代次而不是地址变化是唯一清空信号：同一 URL 换一整套配置同样属于成功重配。
            serverUrl = gatewayEndpoint
            bootstrapSecret = ""
            editedSinceFailure = false
            editingGateway = false
        }
    }

    val (connectionLabel, connectionTone) = gatewayConnectionPresentation(connectionStatus)
    SettingsGroup(stringResource(R.string.settings_gateway_connection)) {
        if (editingGateway || reconfigurationInProgress) {
            SettingsRow(
                icon = Icons.Outlined.Dns,
                title = gatewayEndpointLabel(
                    gatewayEndpoint = gatewayEndpoint,
                    emptyLabel = stringResource(R.string.settings_gateway_endpoint_unavailable),
                ),
                supportingStatus = connectionLabel to connectionTone,
                showChevron = false,
            )
            CardDivider()
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_gateway_replace),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(R.string.settings_gateway_replace_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = {
                        serverUrl = it
                        editedSinceFailure = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !reconfigurationInProgress,
                    shape = MaterialTheme.shapes.medium,
                    label = { Text(stringResource(R.string.settings_gateway_address)) },
                    supportingText = addressError?.let { error ->
                        { Text(gatewayAddressErrorLabel(error)) }
                    },
                    isError = addressError != null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    value = bootstrapSecret,
                    onValueChange = {
                        bootstrapSecret = it
                        editedSinceFailure = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !reconfigurationInProgress,
                    shape = MaterialTheme.shapes.medium,
                    label = { Text(stringResource(R.string.settings_gateway_secret)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                if (reconfigurationError != null && !editedSinceFailure) {
                    Text(
                        text = reconfigurationError,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                // 编辑操作与常规对话框保持一致：取消在左、确认提交在右，避免全宽按钮上下堆叠。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            // 取消只清理未提交的值，保留已生效连接，并丢弃内存中的凭据。
                            editingGateway = false
                            serverUrl = gatewayEndpoint
                            bootstrapSecret = ""
                            editedSinceFailure = true
                        },
                        enabled = !reconfigurationInProgress,
                    ) { Text(stringResource(R.string.settings_cancel)) }
                    Button(
                        onClick = {
                            val valid = normalizedAddress as? GatewayServerAddressResult.Valid
                            if (valid != null && bootstrapSecret.isNotBlank()) {
                                editedSinceFailure = false
                                // Secret 是不透明值，只判断 blank，不 trim、不规范化、不写入 UI 状态。
                                onReconfigureGateway(valid.url, bootstrapSecret)
                            }
                        },
                        enabled = canSubmit,
                        shape = CircleShape,
                    ) {
                        if (reconfigurationInProgress) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.size(8.dp))
                        }
                        Text(
                            stringResource(
                                if (reconfigurationInProgress) R.string.settings_gateway_validating
                                else R.string.settings_gateway_replace,
                            ),
                        )
                    }
                }
            }
        } else {
            // 非编辑态将地址/状态（左）与操作按钮（右）放在同一行，充分利用右侧空间。
            SettingsActionRow(
                leadingIcon = Icons.Outlined.Dns,
                minHorizontalWidth = 360.dp,
                infoContent = {
                    Text(
                        text = gatewayEndpointLabel(
                            gatewayEndpoint = gatewayEndpoint,
                            emptyLabel = stringResource(R.string.settings_gateway_endpoint_unavailable),
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NanobotStatusLabel(label = connectionLabel, tone = connectionTone)
                    if (reconfigurationSuccessGeneration > 0L) {
                        Text(
                            text = stringResource(R.string.settings_gateway_reconfigured),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actionContent = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (connectionTone == NanobotStatusTone.Error ||
                            connectionTone == NanobotStatusTone.Neutral
                        ) {
                            TextButton(onClick = onReconnect) {
                                Text(stringResource(R.string.settings_reconnect))
                            }
                        }
                        FilledTonalButton(
                            onClick = { editingGateway = true },
                            shape = CircleShape,
                        ) {
                            Text(stringResource(R.string.settings_gateway_replace))
                        }
                    }
                },
            )
        }
    }

    GroupSpacer(8.dp)
    SettingsGroup(stringResource(R.string.settings_gateway_runtime)) {
        SettingsRow(
            icon = Icons.Outlined.FolderOpen,
            title = stringResource(R.string.settings_gateway_default_workspace),
            subtitle =
                shortPath(
                    path = payload?.runtime?.workspacePath,
                    emptyLabel = stringResource(R.string.settings_no_workspace_selected),
                ),
            showChevron = false,
        )
    }

    GroupSpacer(8.dp)
    SettingsGroup(stringResource(R.string.settings_gateway_api_service)) {
        // 刷新期间保留上次有效数据，首次查询和查询不可用分别提供反馈；状态与操作左右对齐在同一行。
        val loadingService = service == null && state.loading
        val showRetry = service == null && !loadingService
        SettingsActionRow(
            leadingIcon = Icons.Outlined.Terminal,
            minHorizontalWidth = 340.dp,
            infoContent = {
                Text(
                    text = stringResource(when (service?.running) {
                        true -> R.string.settings_gateway_api_running
                        false -> R.string.settings_gateway_api_stopped
                        null -> if (loadingService) R.string.settings_gateway_loading else R.string.settings_connection_unknown
                    }),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (!loadingService) {
                    Text(
                        text = service?.endpoint?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.settings_gateway_api_unavailable),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            actionContent = when {
                showRetry -> {
                    {
                        FilledTonalButton(
                            onClick = { viewModel.refresh() },
                            shape = CircleShape,
                        ) {
                            Text(stringResource(R.string.settings_retry))
                        }
                    }
                }
                service != null -> {
                    {
                        SegmentedSetting(
                            options = listOf(
                                stringResource(R.string.settings_gateway_api_stop),
                                stringResource(R.string.settings_gateway_api_start),
                            ),
                            selectedIndex = if (service.running) 1 else 0,
                            onSelected = { index ->
                                if (index == 1 && !service.running) viewModel.apiService(true)
                                if (index == 0 && service.running) viewModel.apiService(false)
                            },
                        )
                    }
                }
                else -> null
            },
        )
    }

    // Gateway 版本检查从首页移到管理页；这与检查 Android 应用更新是两条独立路径。
    GroupSpacer(8.dp)
    SettingsGroup(stringResource(R.string.settings_about)) {
        val checkedVersion = state.versionCheck?.updateAvailable
        val version =
            checkedVersion?.currentVersion
                ?: payload?.version?.get("current")
                ?: payload?.version?.values?.firstOrNull()
                ?: "nanobot"
        val updateText = checkedVersion?.latestVersion?.let {
                stringResource(R.string.settings_update_available_version, it)
            }
        VersionCheckRow(
            version = version,
            updateText = updateText,
            checked = state.versionCheck != null,
            checking = "version" in state.pending,
            onCheckVersion = viewModel::checkVersion,
        )
    }
}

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

@Composable
internal fun ImageGenerationPage(
    state: SettingsUiState,
    showBrandLogos: Boolean,
    onOpenProviders: () -> Unit,
    onSave: (ImageGenerationSettingsUpdate) -> Unit,
) {
    val settings = state.payload?.imageGeneration
    if (settings == null) {
        UnavailableSettingsPage("Image generation")
        return
    }

    var enabled by rememberSaveable(settings.enabled) { mutableStateOf(settings.enabled) }
    var provider by rememberSaveable(settings.provider) { mutableStateOf(settings.provider) }
    var model by rememberSaveable(settings.model) { mutableStateOf(settings.model) }
    var aspect by
        rememberSaveable(settings.defaultAspectRatio) {
            mutableStateOf(settings.defaultAspectRatio)
        }
    var imageSize by
        rememberSaveable(settings.defaultImageSize) { mutableStateOf(settings.defaultImageSize) }
    var maxImages by
        rememberSaveable(settings.maxImagesPerTurn) { mutableStateOf(settings.maxImagesPerTurn) }

    // 服务端返回 provider 列表时，未知 provider 不能静默回退到第一项，
    // 否则会把另一个 provider 的凭据状态和模型误显示到当前配置上。
    // provider 列表非空时严格按当前 provider 匹配；列表为空才使用服务端
    // 给出的整体 configured 状态，避免未知 provider 借用第一项的状态。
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
            aspect != settings.defaultAspectRatio ||
            imageSize != settings.defaultImageSize ||
            maxImages != settings.maxImagesPerTurn
    val saving = "image" in state.pending

    SettingsGroup("Image generation") {
        FormSettingRow("Image generation") {
            ToggleSetting(checked = enabled, onCheckedChange = { enabled = it })
        }
        CardDivider()
        FormSettingRow("Image provider") {
            PillPicker(
                value = provider,
                options = settings.providers.map { it.name to it.label }.withCurrent(provider),
                showProviderLogos = showBrandLogos,
                onSelected = { next ->
                    provider = next
                    settings.providers
                        .firstOrNull { it.name == next }
                        ?.let { row ->
                            model = row.defaultModel ?: row.models.firstOrNull() ?: model
                        }
                },
            )
        }
        CardDivider()
        FormSettingRow(
            title = "Provider status",
            description = "Image generation reuses provider credentials from Providers.",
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
        ReadOnlyFormRow(
            title = "Provider base",
            value =
                selectedProvider?.apiBase
                    ?: selectedProvider?.defaultApiBase
                    ?: selectedProvider?.name
                    ?: "Not available",
        )
    }

    GroupSpacer()
    SettingsGroup("Defaults") {
        FormSettingRow("Image model") {
            ModelIdPicker(
                provider = provider,
                providerConfigured = providerConfigured,
                showProviderLogos = showBrandLogos,
                value = model,
                models = selectedProvider?.models.orEmpty(),
                onSelected = { model = it },
            )
        }
        CardDivider()
        FormSettingRow("Default aspect") {
            PillPicker(
                value = aspect,
                options = IMAGE_ASPECT_RATIOS.map { it to it }.withCurrent(aspect),
                onSelected = { aspect = it },
            )
        }
        CardDivider()
        FormSettingRow("Default size") {
            PillPicker(
                value = imageSize,
                options = IMAGE_SIZES.map { it to it }.withCurrent(imageSize),
                onSelected = { imageSize = it },
            )
        }
        CardDivider()
        FormSettingRow("Max images per turn") {
            NumberStepper(value = maxImages, range = 1..8, onValueChange = { maxImages = it })
        }
        CardDivider()
        ReadOnlyFormRow("Save directory", settings.saveDir.ifBlank { "Not available" })
        SettingsSaveFooter(
            dirty = dirty,
            saving = saving,
            pendingRestart = state.restartPendingFor("image", "runtime"),
            disabledMessage =
                if (enabled && !providerConfigured) {
                    "Configure this provider before enabling image generation."
                } else {
                    null
                },
            error = state.error,
            onSave = {
                onSave(
                    ImageGenerationSettingsUpdate(
                        enabled = enabled,
                        provider = provider,
                        model = model.trim(),
                        defaultAspectRatio = aspect,
                        defaultImageSize = imageSize,
                        maxImagesPerTurn = maxImages,
                    )
                )
            },
        )
    }
}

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
    var apiKey by rememberSaveable(settings.provider) { mutableStateOf("") }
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

@Composable
internal fun UnavailableSettingsPage(title: String) {
    SettingsGroup(title) {
        PreferenceBlock(
            title = "Unavailable",
            description = "This gateway did not expose this settings section.",
        )
    }
}
