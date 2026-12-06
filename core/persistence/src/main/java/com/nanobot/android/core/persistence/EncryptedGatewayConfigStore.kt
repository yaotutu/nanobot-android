package com.nanobot.android.core.persistence

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 持久化层向认证模块返回的完整 Gateway 配置；Secret 在离开本类前已经完成解密。 */
data class StoredGatewayConnectionConfig(
    val serverUrl: String,
    val bootstrapSecret: String,
    val profileId: String,
)

/**
 * 完整 Gateway 配置的加密持久化实现。
 *
 * 地址和 Secret 属于不可拆分的活动配置：先在内存中完成 Secret 加密，再通过一次 DataStore
 * edit 同时替换地址和密文。任何一步失败都不会留下“新地址 + 旧 Secret”或反向组合。
 */
@Singleton
class EncryptedGatewayConfigStore @Inject constructor(
    private val preferences: UserPreferencesRepository,
) {
    private val cipher = KeystoreSecretCipher("nanobot.gateway-config.v3")

    suspend fun save(config: StoredGatewayConnectionConfig) = withContext(Dispatchers.IO) {
        val encryptedSecret = cipher.encrypt(config.bootstrapSecret)
        preferences.writeEncryptedGatewayConfig(
            profileId = config.profileId,
            serverUrl = config.serverUrl,
            encryptedSecret = encryptedSecret,
        )
    }

    suspend fun load(): StoredGatewayConnectionConfig? = withContext(Dispatchers.IO) {
        val record = preferences.readEncryptedGatewayConfig() ?: return@withContext null
        try {
            StoredGatewayConnectionConfig(
                profileId = record.profileId,
                serverUrl = record.serverUrl,
                bootstrapSecret = cipher.decrypt(record.encryptedSecret),
            )
        } catch (_: Exception) {
            // KeyStore 被重置、密文损坏或格式非法时，整组配置都已经不可恢复。必须同时删除地址
            // 和密文，禁止只丢 Secret 后把旧地址伪装成仍然可用的活动配置。
            preferences.clearEncryptedGatewayConfig()
            null
        }
    }

    suspend fun clear() = preferences.clearEncryptedGatewayConfig()

}
