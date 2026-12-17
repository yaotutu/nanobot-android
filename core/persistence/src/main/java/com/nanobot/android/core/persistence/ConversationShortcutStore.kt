package com.nanobot.android.core.persistence

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

enum class ConversationShortcutWindow(val minutes: Int) {
    OFF(0), FIVE(5), TEN(10),
}

data class ConversationShortcutPreferences(
    val pinnedKeys: List<String> = emptyList(),
    val window: ConversationShortcutWindow = ConversationShortcutWindow.FIVE,
)

/** 快捷名单是当前 Gateway 身份的本机偏好，与服务器侧栏的置顶和排序各自保存。 */
@Singleton
class ConversationShortcutStore @Inject constructor(@param:ApplicationContext context: Context) {
    private val dataStore = context.nanobotDataStore

    fun observe(profileId: String) = dataStore.data.map { values ->
        ConversationShortcutPreferences(
            pinnedKeys = decodePins(values[pinKey(profileId)]),
            window = ConversationShortcutWindow.entries.firstOrNull {
                it.minutes == values[windowKey(profileId)]
            } ?: ConversationShortcutWindow.FIVE,
        )
    }.distinctUntilChanged()

    suspend fun setWindow(profileId: String, window: ConversationShortcutWindow) {
        dataStore.edit { it[windowKey(profileId)] = window.minutes }
    }

    suspend fun setPinned(profileId: String, sessionKey: String, pinned: Boolean) {
        // 在事务内读取最新顺序。快速勾选不同会话时，每次只改自己的条目，避免覆盖前一次写入。
        updatePins(profileId) { keys ->
            if (pinned) (keys + sessionKey).distinct() else keys - sessionKey
        }
    }

    /** 只使用完整的远端目录整理固定项；请求作废或只恢复了缓存时保留原配置。 */
    suspend fun retainSessions(profileId: String, knownKeys: Set<String>, isCurrent: () -> Boolean) {
        updatePins(profileId) { keys -> if (isCurrent()) keys.filter(knownKeys::contains) else keys }
    }

    private suspend fun updatePins(profileId: String, transform: (List<String>) -> List<String>) {
        val key = pinKey(profileId)
        dataStore.edit { values ->
            val old = decodePins(values[key])
            val next = transform(old)
            if (next != old) {
                if (next.isEmpty()) values.remove(key) else values[key] = Json.encodeToString(next)
            }
        }
    }

    // 有序 JSON 保留固定顺序，且会话标识含分隔符时也能无损恢复。
    private fun decodePins(raw: String?): List<String> = raw?.let {
        runCatching { Json.decodeFromString<List<String>>(it).distinct() }.getOrNull()
    }.orEmpty()

    private fun pinKey(profileId: String) = stringPreferencesKey("conversation_shortcut_pins:$profileId")
    private fun windowKey(profileId: String) = intPreferencesKey("conversation_shortcut_window:$profileId")
}
