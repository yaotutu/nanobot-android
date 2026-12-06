package com.nanobot.android.core.persistence

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** GitHub 更新凭据独立于 Gateway 登录，明文只在保存和发起查询时短暂存在。 */
@Singleton
class UpdateCredentialStore @Inject constructor(
    private val preferences: UserPreferencesRepository,
) {
    private val cipher = KeystoreSecretCipher("nanobot.github-update.v1")

    suspend fun read(): String? = withContext(Dispatchers.IO) {
        preferences.readUpdateCredential()?.let(cipher::decrypt)
    }

    suspend fun write(token: String?) = withContext(Dispatchers.IO) {
        preferences.writeUpdateCredential(token?.let(cipher::encrypt))
    }

    suspend fun isConfigured(): Boolean = preferences.readUpdateCredential() != null
}
