package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotStatusLabel
import com.nanobot.android.core.designsystem.NanobotStatusTone

/** 保留 Gateway 接受的宽高比与尺寸，既有选择仍可在表单中编辑。 */
private val IMAGE_ASPECT_RATIOS = listOf("1:1", "3:4", "9:16", "4:3", "16:9", "3:2", "2:3", "21:9")
private val IMAGE_SIZES = listOf("1K", "2K", "4K", "1024x1024", "1536x1024", "1024x1536")

/** 图像表单与模型目录联动，草稿和保存边界集中在本页。 */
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
