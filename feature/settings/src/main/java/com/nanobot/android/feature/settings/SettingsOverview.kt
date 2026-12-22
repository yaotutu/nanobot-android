package com.nanobot.android.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nanobot.android.core.model.SettingsUsage
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** 展示 Gateway 配置与使用情况的概览。 */
@Composable
internal fun OverviewPage(
    state: SettingsUiState,
    showBrandLogos: Boolean,
    onSectionChange: (String) -> Unit,
    onCheckVersion: () -> Unit,
) {
    val payload = state.payload
    val agent = payload?.agent
    val activePresetName = agent?.modelPreset
    val activePreset =
        activePresetName
            ?.takeIf { it != "default" }
            ?.let { name -> payload.modelPresets.firstOrNull { it.name == name } }
    val activeProvider =
        agent?.resolvedProvider?.takeIf { it.isNotBlank() }
            ?: agent?.provider?.takeIf { it.isNotBlank() }
    val activeProviderRow = payload?.providers?.firstOrNull { it.name == activeProvider }
    val activeProviderConfigured = activeProviderRow?.configured == true
    val activeProviderLabel =
        activeProviderRow?.label?.takeIf { it.isNotBlank() } ?: activeProvider.orEmpty()
    val modelName =
        if (activeProviderConfigured) {
            agent?.model?.takeIf { it.isNotBlank() } ?: stringResource(R.string.settings_not_configured)
        } else {
            stringResource(R.string.settings_not_configured)
        }
    val modelCaption =
        if (activeProviderConfigured) {
            listOfNotNull(activeProvider, activePreset?.label?.takeIf { it.isNotBlank() })
                .joinToString(" · ")
        } else {
            listOfNotNull(
                    activeProviderLabel.takeIf { it.isNotBlank() },
                    agent?.model?.takeIf { it.isNotBlank() },
                )
                .joinToString(" · ")
                .ifBlank { stringResource(R.string.settings_no_configured_providers) }
        }

    TokenUsageHeatmapCard(payload?.usage)

    GroupSpacer()
    SettingsGroup(stringResource(R.string.settings_group_ai)) {
        SettingsRow(
            icon = Icons.Outlined.SmartToy,
            title = stringResource(R.string.settings_current_model),
            subtitle = modelCaption,
            value = modelName,
            valueLogoProvider = activeProvider,
            showBrandLogos = showBrandLogos,
            // 概览只展示 Gateway 的当前模型，切换入口属于聊天会话。
            showChevron = false,
        )
    }

    val webSearch = payload?.webSearch
    val webProvider =
        webSearch?.providers?.firstOrNull { it.name == webSearch.provider }
            ?: webSearch?.providers?.firstOrNull()
    val webProviderLabel =
        webProvider?.label?.takeIf { it.isNotBlank() } ?: webSearch?.provider.orEmpty()
    val webCredentialStatus =
        when (webProvider?.credential) {
            "none" -> stringResource(R.string.settings_no_key_required)
            "optional_api_key" ->
                if (webSearch?.apiKeyHint.isNullOrBlank()) {
                    stringResource(R.string.settings_no_key_required)
                } else {
                    stringResource(R.string.settings_configured)
                }
            "base_url" ->
                if (webSearch?.baseUrl.isNullOrBlank()) {
                    stringResource(R.string.settings_not_configured)
                } else {
                    stringResource(R.string.settings_configured)
                }
            else ->
                if (webSearch?.apiKeyHint.isNullOrBlank()) {
                    stringResource(R.string.settings_not_configured)
                } else {
                    stringResource(R.string.settings_configured)
                }
        }
    val image = payload?.imageGeneration
    val imageProviderLabel =
        image
            ?.providers
            ?.firstOrNull { it.name == image.provider }
            ?.label
            ?.takeIf { it.isNotBlank() } ?: image?.provider.orEmpty()
    val voice = payload?.transcription
    val voiceProviderLabel =
        voice
            ?.providers
            ?.firstOrNull { it.name == voice.provider }
            ?.label
            ?.takeIf { it.isNotBlank() } ?: voice?.provider.orEmpty()

    GroupSpacer()
    SettingsGroup(stringResource(R.string.settings_group_ai_capabilities)) {
        SettingsRow(
            icon = Icons.Outlined.Public,
            title = stringResource(R.string.settings_web_search),
            subtitle =
                listOf(webProviderLabel, webCredentialStatus)
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
            value =
                if (payload?.web?.enable == true) {
                    stringResource(R.string.settings_enabled)
                } else {
                    stringResource(R.string.settings_disabled)
                },
            valueLogoProvider = webSearch?.provider,
            showBrandLogos = showBrandLogos,
            onClick = { onSectionChange(SETTINGS_SECTION_WEB) },
        )
        CardDivider()
        SettingsRow(
            icon = Icons.Outlined.Image,
            title = stringResource(R.string.settings_image_generation),
            subtitle =
                listOf(
                        imageProviderLabel,
                        if (image?.providerConfigured == true) {
                            stringResource(R.string.settings_configured)
                        } else {
                            stringResource(R.string.settings_not_configured)
                        },
                    )
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
            value =
                if (image?.enabled == true) {
                    stringResource(R.string.settings_enabled)
                } else {
                    stringResource(R.string.settings_disabled)
                },
            valueLogoProvider = image?.provider,
            showBrandLogos = showBrandLogos,
            onClick = { onSectionChange(SETTINGS_SECTION_IMAGE) },
        )
        CardDivider()
        SettingsRow(
            icon = Icons.Outlined.MicNone,
            title = stringResource(R.string.settings_voice),
            subtitle =
                listOf(
                        voiceProviderLabel,
                        if (voice?.providerConfigured == true) {
                            stringResource(R.string.settings_configured)
                        } else {
                            stringResource(R.string.settings_not_configured)
                        },
                    )
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
            value =
                if (voice?.enabled == true) {
                    stringResource(R.string.settings_enabled)
                } else {
                    stringResource(R.string.settings_disabled)
                },
            valueLogoProvider = voice?.provider,
            showBrandLogos = showBrandLogos,
            onClick = { onSectionChange(SETTINGS_SECTION_VOICE) },
        )
    }

    GroupSpacer()
    SettingsGroup(stringResource(R.string.settings_group_system_security)) {
        val host = payload?.runtime?.gatewayHost.orEmpty()
        val port = payload?.runtime?.gatewayPort ?: 0
        SettingsRow(
            icon = Icons.Outlined.Dns,
            title = stringResource(R.string.settings_gateway),
            subtitle =
                if (payload?.requiresRestart == true) stringResource(R.string.settings_restart_pending)
                else if (payload != null) {
                    stringResource(R.string.settings_ready)
                } else {
                    stringResource(R.string.settings_not_connected)
                },
            value =
                if (host.isNotBlank() && port > 0) "$host:$port"
                else stringResource(R.string.settings_unavailable),
            onClick = { onSectionChange(SETTINGS_SECTION_SYSTEM) },
        )
        CardDivider()
        SettingsRow(
            icon = Icons.Outlined.FolderOpen,
            title = stringResource(R.string.settings_workspaces),
            subtitle =
                shortPath(
                    payload?.runtime?.workspacePath,
                    stringResource(R.string.settings_no_workspace_selected),
                ),
            value = stringResource(R.string.settings_default_workspace),
            onClick = { onSectionChange(SETTINGS_SECTION_SYSTEM) },
        )
    }

    GroupSpacer()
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
            onCheckVersion = onCheckVersion,
        )
    }
}

@Composable
internal fun TokenUsageHeatmapCard(usage: SettingsUsage?) {
    // java.time 在 minSdk 24 上需要额外 desugaring；热力图只需要本地自然日，使用 Calendar
    // 可以直接覆盖所有受支持系统版本，并在生成 key 前统一归零时分秒，避免夏令时边界漂移。
    val todayStart =
        remember {
            Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
    val endStart =
        remember(todayStart) {
            Calendar.getInstance().apply {
                timeInMillis = todayStart
                val daysUntilSaturday = (Calendar.SATURDAY - get(Calendar.DAY_OF_WEEK) + 7) % 7
                add(Calendar.DAY_OF_YEAR, daysUntilSaturday)
            }.timeInMillis
        }
    val configuration = LocalConfiguration.current
    val displayLocale = configuration.locales[0] ?: Locale.getDefault()
    val dayKeyFormat = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val monthFormat = remember(displayLocale) { SimpleDateFormat("MMM", displayLocale) }
    val days =
        remember(endStart) {
            List(371) { index ->
                Calendar.getInstance().apply {
                    timeInMillis = endStart
                    add(Calendar.DAY_OF_YEAR, index - 370)
                }.timeInMillis
            }
        }
    val totals =
        remember(usage?.days) { usage?.days.orEmpty().associate { it.date to it.totalTokens } }
    val maxTokens = remember(totals) { totals.values.maxOrNull()?.coerceAtLeast(0L) ?: 0L }
    val monthLabels =
        remember(days, displayLocale) {
            days.mapNotNull { day ->
                Calendar.getInstance().apply { timeInMillis = day }
                    .takeIf { it.get(Calendar.DAY_OF_MONTH) == 1 }
                    ?.let { monthFormat.format(it.time) }
            }
        }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
            Text(
                text = stringResource(R.string.settings_token_usage),
                modifier = Modifier.align(Alignment.End),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
            )
            Spacer(Modifier.height(8.dp))
            if (monthLabels.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    monthLabels
                        .filterIndexed { index, _ -> index % 2 == 0 }
                        .forEach { month ->
                            Text(
                                text = month,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                }
                Spacer(Modifier.height(4.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                repeat(53) { column ->
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        repeat(7) { row ->
                            val day = days[column * 7 + row]
                            val tokens = totals[dayKeyFormat.format(day)] ?: 0L
                            val level =
                                when {
                                    day > todayStart -> -1
                                    tokens <= 0L || maxTokens <= 0L -> 0
                                    tokens.toDouble() / maxTokens >= 0.75 -> 4
                                    tokens.toDouble() / maxTokens >= 0.45 -> 3
                                    tokens.toDouble() / maxTokens >= 0.20 -> 2
                                    else -> 1
                                }
                            val color =
                                when (level) {
                                    -1 -> Color.Transparent
                                    4 -> MaterialTheme.colorScheme.primary
                                    3 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.78f)
                                    2 -> MaterialTheme.colorScheme.primary.copy(alpha = 0.52f)
                                    1 -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceContainerHighest
                                }
                            Box(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .background(color)
                            )
                        }
                    }
                }
            }
        }
    }
}
