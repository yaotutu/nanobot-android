package com.nanobot.android.feature.chat.model

import com.nanobot.android.core.model.ModelPresetInfo

data class ChatModelSelection(
    val activePreset: String = DEFAULT_MODEL_PRESET,
    val displayLabel: String = NANOBOT_MODEL_FALLBACK,
    val presets: List<ModelPresetInfo> = emptyList(),
    val pendingPreset: String? = null,
    val error: String? = null,
    val enabled: Boolean = false,
    val catalogStatus: ModelCatalogStatus = ModelCatalogStatus.Loading,
)

/** 目录状态与切换请求分开，读取失败时不会把上次的预设列表误显示为最新。 */
enum class ModelCatalogStatus { Loading, Ready, Failed }

internal data class LocalModelSelection(
    val scopeKey: String,
    val preset: String,
)

internal const val NEW_TOPIC_MODEL_SCOPE = "__new__"
internal const val DEFAULT_MODEL_PRESET = "default"
internal const val NANOBOT_MODEL_FALLBACK = "nanobot"

internal fun orderedModelPresets(
    presets: List<ModelPresetInfo>,
    callOrder: List<String>,
): List<ModelPresetInfo> {
    val order = callOrder.mapIndexed { index, name -> name.trim() to index }.toMap()
    return presets.sortedBy { preset -> order[preset.name.trim()] ?: Int.MAX_VALUE }
}

/** Gateway 的预设目录就是切换白名单。服务端默认项有实际模型时也允许选择。 */
internal fun selectableModelPresets(presets: List<ModelPresetInfo>): List<ModelPresetInfo> =
    presets.filter { it.name.isNotBlank() && it.model.isNotBlank() }.distinctBy(ModelPresetInfo::name)

internal fun resolveActiveModelPreset(
    scopeKey: String,
    localSelection: LocalModelSelection?,
    sessionModelPreset: String?,
    settingsModelPreset: String?,
): String = sequenceOf(
    localSelection?.takeIf { it.scopeKey == scopeKey }?.preset,
    sessionModelPreset,
    settingsModelPreset,
    DEFAULT_MODEL_PRESET,
).mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
    .first()

internal fun resolveModelDisplayLabel(
    activePreset: String,
    presets: List<ModelPresetInfo>,
    turnModelName: String?,
    runtimeModelName: String?,
    bootstrapModelName: String?,
): String {
    val presetLabel = presets.firstOrNull { it.name == activePreset }
        ?.label
        ?.trim()
        ?.takeIf(String::isNotEmpty)
    return sequenceOf(
        presetLabel,
        turnModelName,
        runtimeModelName,
        bootstrapModelName,
        activePreset,
        NANOBOT_MODEL_FALLBACK,
    ).mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        .first()
}