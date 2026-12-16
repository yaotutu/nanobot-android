package com.nanobot.android.core.persistence

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal val Context.nanobotDataStore by preferencesDataStore(name = "nanobot_preferences")

enum class ThemePreference { SYSTEM, LIGHT, DARK }
enum class DensityPreference { COMFORTABLE, COMPACT }
enum class FileEditDisplay { SUMMARY, DIFF, HIDDEN }

data class UserPreferences(
    val theme: ThemePreference = ThemePreference.SYSTEM,
    val languageTag: String? = null,
    val density: DensityPreference = DensityPreference.COMFORTABLE,
    val showActivityDetails: Boolean = false,
    val wrapCode: Boolean = false,
    val showBrandLogos: Boolean = true,
    val fileEditDisplay: FileEditDisplay = FileEditDisplay.SUMMARY,
    // 系统配色与浅色、深色选择分别保存；升级后的旧数据默认沿用固定配色。
    val useDynamicColor: Boolean = false,
)

/** DataStore 内的一次性 Gateway 配置记录；地址和加密 Secret 只能成对出现。 */
internal data class EncryptedGatewayConfigRecord(
    val profileId: String,
    val serverUrl: String,
    val encryptedSecret: String,
)

@Singleton
class UserPreferencesRepository @Inject constructor(@param:ApplicationContext private val context: Context) {
    val preferences: Flow<UserPreferences> = context.nanobotDataStore.data.map(::decode)

    suspend fun setTheme(value: ThemePreference) = update(Keys.theme, value.name)
    suspend fun setUseDynamicColor(value: Boolean) = update(Keys.dynamicColor, value)
    suspend fun setLanguage(value: String?) { context.nanobotDataStore.edit { if (value == null) it.remove(Keys.language) else it[Keys.language] = value } }
    suspend fun setDensity(value: DensityPreference) = update(Keys.density, value.name)
    suspend fun setShowActivityDetails(value: Boolean) = update(Keys.activityDetails, value)
    suspend fun setWrapCode(value: Boolean) = update(Keys.wrapCode, value)
    suspend fun setShowBrandLogos(value: Boolean) = update(Keys.brandLogos, value)
    suspend fun setFileEditDisplay(value: FileEditDisplay) = update(Keys.fileEditDisplay, value.name)

    /**
     * 读取新的完整 Gateway 配置记录。
     *
     * 旧版本分离保存的 server_url/bootstrap_secret_ciphertext 不再参与恢复。项目明确不做
     * 兼容迁移，因此只有同一次 DataStore 事务写入的 v3 profileId、地址和密文才构成有效活动配置。
     */
    internal suspend fun readEncryptedGatewayConfig(): EncryptedGatewayConfigRecord? =
        context.nanobotDataStore.data.map { values ->
            val profileId = values[Keys.gatewayProfileId]
            val serverUrl = values[Keys.gatewayServerUrl]
            val encryptedSecret = values[Keys.gatewaySecretCiphertext]
            if (profileId.isNullOrBlank() || serverUrl.isNullOrBlank() || encryptedSecret.isNullOrBlank()) {
                null
            } else {
                EncryptedGatewayConfigRecord(
                    profileId = profileId,
                    serverUrl = serverUrl,
                    encryptedSecret = encryptedSecret,
                )
            }
        }.firstValue()

    /**
     * 原子替换完整 Gateway 配置。
     *
     * DataStore 的 edit 要么整体提交地址和密文，要么整体失败；同时删除旧格式字段，避免
     * logout 或后续排障时设备上继续残留一份已经失去业务意义的旧 Secret。
     */
    internal suspend fun writeEncryptedGatewayConfig(
        profileId: String,
        serverUrl: String,
        encryptedSecret: String,
    ) {
        context.nanobotDataStore.edit { values ->
            values[Keys.gatewayProfileId] = profileId
            values[Keys.gatewayServerUrl] = serverUrl
            values[Keys.gatewaySecretCiphertext] = encryptedSecret
            values.remove(Keys.v2GatewayServerUrl)
            values.remove(Keys.v2GatewaySecretCiphertext)
            values.remove(Keys.legacyServerUrl)
            values.remove(Keys.legacyBootstrapSecret)
        }
    }

    /** 地址、Secret 以及不再支持的旧格式字段必须在同一个事务中一起清除。 */
    internal suspend fun clearEncryptedGatewayConfig() {
        context.nanobotDataStore.edit { values ->
            values.remove(Keys.gatewayProfileId)
            values.remove(Keys.gatewayServerUrl)
            values.remove(Keys.gatewaySecretCiphertext)
            values.remove(Keys.v2GatewayServerUrl)
            values.remove(Keys.v2GatewaySecretCiphertext)
            values.remove(Keys.legacyServerUrl)
            values.remove(Keys.legacyBootstrapSecret)
        }
    }

    /**
     * 读取最近一次 App 更新检查时间。
     *
     * 该值只用于自动检查节流，不参与版本判断；版本信息始终来自
     * BuildConfig 与 GitHub Release，避免本地持久化形成第二套版本来源。
     */
    suspend fun readLastAppUpdateCheckAtMillis(): Long? =
        context.nanobotDataStore.data.map { it[Keys.lastAppUpdateCheckAtMillis] }.firstValue()

    /** 在检查开始时立即记录时间，使失败的自动请求也遵循统一的节流间隔。 */
    suspend fun writeLastAppUpdateCheckAtMillis(value: Long) = update(Keys.lastAppUpdateCheckAtMillis, value)

    // null 表示尚未选择，首次由安装包类型决定；显式选择跨同包名覆盖安装保留。
    suspend fun readReceiveDevUpdates(): Boolean? =
        context.nanobotDataStore.data.map { it[Keys.receiveDevUpdates] }.firstValue()

    suspend fun writeReceiveDevUpdates(value: Boolean) = update(Keys.receiveDevUpdates, value)

    // 只持久化设备密钥加密后的内容，更新凭据不进入 Gateway 配置或用户偏好模型。
    internal suspend fun readUpdateCredential(): String? =
        context.nanobotDataStore.data.map { it[Keys.updateCredential] }.firstValue()

    internal suspend fun writeUpdateCredential(ciphertext: String?) {
        context.nanobotDataStore.edit {
            if (ciphertext == null) it.remove(Keys.updateCredential) else it[Keys.updateCredential] = ciphertext
        }
    }

    private suspend fun <T> update(key: Preferences.Key<T>, value: T) { context.nanobotDataStore.edit { it[key] = value } }

    private fun decode(values: Preferences): UserPreferences = UserPreferences(
        theme = values[Keys.theme]?.let { runCatching { ThemePreference.valueOf(it) }.getOrNull() } ?: ThemePreference.SYSTEM,
        languageTag = values[Keys.language],
        density = values[Keys.density]?.let { runCatching { DensityPreference.valueOf(it) }.getOrNull() } ?: DensityPreference.COMFORTABLE,
        showActivityDetails = values[Keys.activityDetails] ?: false,
        wrapCode = values[Keys.wrapCode] ?: false,
        showBrandLogos = values[Keys.brandLogos] ?: true,
        fileEditDisplay = values[Keys.fileEditDisplay]?.let { runCatching { FileEditDisplay.valueOf(it) }.getOrNull() } ?: FileEditDisplay.SUMMARY,
        useDynamicColor = values[Keys.dynamicColor] ?: false,
    )

    private object Keys {
        val updateCredential = stringPreferencesKey("app_update_credential_ciphertext")
        val theme = stringPreferencesKey("theme")
        val dynamicColor = booleanPreferencesKey("use_dynamic_color")
        val language = stringPreferencesKey("language")
        val density = stringPreferencesKey("density")
        val activityDetails = booleanPreferencesKey("activity_details")
        val wrapCode = booleanPreferencesKey("wrap_code")
        val brandLogos = booleanPreferencesKey("brand_logos")
        val fileEditDisplay = stringPreferencesKey("file_edit_display")
        val gatewayProfileId = stringPreferencesKey("gateway_config_v3_profile_id")
        val gatewayServerUrl = stringPreferencesKey("gateway_config_v3_server_url")
        val gatewaySecretCiphertext = stringPreferencesKey("gateway_config_v3_secret_ciphertext")
        // 旧字段只用于彻底清理，不参与任何恢复或迁移逻辑。
        val v2GatewayServerUrl = stringPreferencesKey("gateway_config_v2_server_url")
        val v2GatewaySecretCiphertext = stringPreferencesKey("gateway_config_v2_secret_ciphertext")
        val legacyServerUrl = stringPreferencesKey("server_url")
        val legacyBootstrapSecret = stringPreferencesKey("bootstrap_secret_ciphertext")
        val receiveDevUpdates = booleanPreferencesKey("receive_dev_app_updates")
        val lastAppUpdateCheckAtMillis = longPreferencesKey("last_app_update_check_at_millis")
    }
}

private suspend fun <T> Flow<T>.firstValue(): T = first()
