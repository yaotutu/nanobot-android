package com.nanobot.android.feature.settings

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.persistence.DensityPreference
import com.nanobot.android.core.persistence.FileEditDisplay
import com.nanobot.android.core.persistence.ThemePreference
import com.nanobot.android.core.persistence.UserPreferences

/** 单选项首页显示当前值，说明与全部选项在原生弹窗中呈现，减少常驻控件占用。 */
@Composable
internal fun AppearancePage(
    preferences: UserPreferences,
    viewModel: SettingsViewModel,
    valuesOnEnd: Boolean,
) {
    SettingsGroup(stringResource(R.string.settings_group_interface)) {
        // 直接显示保存的偏好。即使系统当前为深色，「跟随系统」也仍是独立的选项。
        val themeChoices = listOf(ThemePreference.SYSTEM, ThemePreference.LIGHT, ThemePreference.DARK)
        AppearanceChoice(
            icon = Icons.Outlined.Palette,
            title = stringResource(R.string.settings_theme),
            description = stringResource(R.string.settings_theme_summary),
            choices = listOf(
                stringResource(R.string.settings_language_system_default),
                stringResource(R.string.settings_theme_light),
                stringResource(R.string.settings_theme_dark),
            ),
            selectedIndex = themeChoices.indexOf(preferences.theme),
            valueOnEnd = valuesOnEnd,
            onSelect = { viewModel.setTheme(themeChoices[it]) },
        )
        // 旧系统无法生成动态色板，不提供无效开关。支持时可独立于浅色、深色切换。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            CardDivider()
            AppearanceToggle(
                icon = Icons.Outlined.Wallpaper,
                title = stringResource(R.string.settings_dynamic_color),
                description = stringResource(R.string.settings_dynamic_color_summary),
                checked = preferences.useDynamicColor,
                onChange = viewModel::setDynamicColor,
            )
        }
        CardDivider()
        LanguagePreference(preferences.languageTag, valuesOnEnd, viewModel::setLanguage)
        CardDivider()
        // 整个应用共用的主题、语言和密度集中在界面分组。
        AppearanceChoice(
            icon = Icons.Outlined.ViewAgenda,
            title = stringResource(R.string.settings_density),
            description = stringResource(R.string.settings_density_summary),
            choices = listOf(
                stringResource(R.string.settings_density_comfortable),
                stringResource(R.string.settings_density_compact),
            ),
            selectedIndex = if (preferences.density == DensityPreference.COMPACT) 1 else 0,
            valueOnEnd = valuesOnEnd,
            onSelect = {
                viewModel.setDensity(if (it == 0) DensityPreference.COMFORTABLE else DensityPreference.COMPACT)
            },
        )
        CardDivider()
        AppearanceToggle(
            icon = Icons.Outlined.Image,
            title = stringResource(R.string.settings_brand_logos),
            description = stringResource(R.string.settings_brand_logos_summary),
            checked = preferences.showBrandLogos,
            onChange = viewModel::logos,
        )
    }

    // 分组标题已有独立留白，避免大字体下再叠加整段空白。
    GroupSpacer(8.dp)
    // 聊天显示偏好放在独立分组，方便查找并核对刚保存的值。
    SettingsGroup(stringResource(R.string.settings_group_chat_display)) {
        AppearanceChoice(
            icon = Icons.Outlined.FormatListBulleted,
            title = stringResource(R.string.settings_activity_detail),
            description = stringResource(R.string.settings_activity_detail_summary),
            choices = listOf(
                stringResource(R.string.settings_activity_auto),
                stringResource(R.string.settings_activity_expanded),
            ),
            selectedIndex = if (preferences.showActivityDetails) 1 else 0,
            valueOnEnd = valuesOnEnd,
            onSelect = { viewModel.activity(it == 1) },
        )
        CardDivider()
        val fileEditModes = listOf(FileEditDisplay.SUMMARY, FileEditDisplay.DIFF, FileEditDisplay.HIDDEN)
        AppearanceChoice(
            icon = Icons.Outlined.Description,
            title = stringResource(R.string.settings_file_edit_display),
            description = stringResource(R.string.settings_file_edit_display_summary),
            choices = listOf(
                stringResource(R.string.settings_file_edit_summary),
                stringResource(R.string.settings_file_edit_diff),
                stringResource(R.string.settings_file_edit_collapsed_diff),
            ),
            selectedIndex = fileEditModes.indexOf(preferences.fileEditDisplay),
            valueOnEnd = valuesOnEnd,
            onSelect = { viewModel.fileEdits(fileEditModes[it]) },
        )
        CardDivider()
        AppearanceToggle(
            icon = Icons.Outlined.Code,
            title = stringResource(R.string.settings_code_wrapping),
            description = stringResource(R.string.settings_code_wrapping_summary),
            checked = preferences.wrapCode,
            onChange = viewModel::wrap,
        )
    }
}

@Composable
private fun LanguagePreference(languageTag: String?, valueOnEnd: Boolean, onChange: (String?) -> Unit) {
    // null 表示跟随系统；旧版本留下未知语言标签时仍回退到系统语言。
    val languages = listOf(
        null to stringResource(R.string.settings_language_system_default),
        "en" to stringResource(R.string.settings_language_english),
        "zh-CN" to stringResource(R.string.settings_language_simplified_chinese),
        "zh-TW" to stringResource(R.string.settings_language_traditional_chinese),
        "ja" to stringResource(R.string.settings_language_japanese),
        "ko" to stringResource(R.string.settings_language_korean),
        "es" to stringResource(R.string.settings_language_spanish),
        "fr" to stringResource(R.string.settings_language_french),
        "pt-BR" to stringResource(R.string.settings_language_portuguese),
        "vi" to stringResource(R.string.settings_language_vietnamese),
        "id" to stringResource(R.string.settings_language_indonesian),
    )
    AppearanceChoice(
        icon = Icons.Outlined.Language,
        title = stringResource(R.string.settings_language),
        description = stringResource(R.string.settings_language_summary),
        choices = languages.map { it.second },
        selectedIndex = languages.indexOfFirst { it.first == languageTag }.coerceAtLeast(0),
        valueOnEnd = valueOnEnd,
        onSelect = { onChange(languages[it].first) },
    )
}

@Composable
private fun AppearanceChoice(
    icon: ImageVector,
    title: String,
    description: String,
    choices: List<String>,
    selectedIndex: Int,
    valueOnEnd: Boolean,
    onSelect: (Int) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val selectedValue = choices[selectedIndex]
    // 双栏把当前值与箭头放在同一条线，单栏把值放在标题下，为窄窗和长文案留出完整行宽。
    SettingsRow(
        icon = icon,
        title = title,
        subtitle = selectedValue.takeUnless { valueOnEnd },
        value = selectedValue.takeIf { valueOnEnd },
        onClick = { open = true },
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = {
                // 语言列表与较大的字体都可能超过弹窗高度，整组选项保持可滚动。
                Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                    Text(
                        text = description,
                        modifier = Modifier.padding(bottom = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    choices.forEachIndexed { index, choice ->
                        val selected = index == selectedIndex
                        ListItem(
                            headlineContent = { Text(choice) },
                            // 单选沿用全局控件色，整行 selectable 负责向读屏表达选中状态。
                            leadingContent = { RadioButton(selected = selected, onClick = null) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .selectable(selected = selected, role = Role.RadioButton) {
                                    // 先关闭弹窗再提交，语言切换所需的 Activity 重建不会重新打开它。
                                    open = false
                                    onSelect(index)
                                },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun AppearanceToggle(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    // 原生开关跟随当前 Material 色板，行级 toggleable 统一处理点击和读屏状态。
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        leadingContent = {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    )
}
