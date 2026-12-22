package com.nanobot.android.core.persistence

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/** 固定与最近使用各自保留少量入口，未读会话仍能按需进入同一名单。 */
const val MaxPinnedConversationShortcuts = 3
private const val MaxRecentConversationShortcuts = 3

data class ConversationShortcutPreferences(
    val pinnedKeys: List<String> = emptyList(),
    val recentKeys: List<String> = emptyList(),
)

/** 快捷名单是当前 Gateway 身份的本机偏好，与服务器侧栏的置顶和排序各自保存。 */
@Singleton
class ConversationShortcutStore @Inject constructor(@param:ApplicationContext context: Context) {
    private val dataStore = context.nanobotDataStore

    fun observe(profileId: String) = dataStore.data.map { values ->
        ConversationShortcutPreferences(
            pinnedKeys = decodeKeys(values[pinKey(profileId)]).take(MaxPinnedConversationShortcuts),
            recentKeys = decodeKeys(values[recentKey(profileId)]).take(MaxRecentConversationShortcuts),
        )
    }.distinctUntilChanged()

    /** 以用户实际打开的顺序记录最近使用，消息到达、改名和目录刷新均不延长停留。 */
    suspend fun recordUse(profileId: String, sessionKey: String, isCurrent: () -> Boolean) {
        dataStore.edit { values ->
            // 事务开始前可能遇到快速切换或认证失效；在读取最新名单时再次核对身份。
            if (!isCurrent()) return@edit
            values.updateKeys(recentKey(profileId)) { keys ->
                (listOf(sessionKey) + (keys - sessionKey)).take(MaxRecentConversationShortcuts)
            }
        }
    }

    suspend fun setPinned(profileId: String, sessionKey: String, pinned: Boolean, isCurrent: () -> Boolean = { true }) {
        dataStore.edit { values ->
            if (!isCurrent()) return@edit
            // 在事务内读取最新顺序。快速勾选不同会话时，各自只修改自己的条目。
            values.updateKeys(pinKey(profileId)) { keys ->
                if (pinned) (keys + sessionKey).distinct().take(MaxPinnedConversationShortcuts)
                else keys - sessionKey
            }
        }
    }

    /** 删除只清理已确认的会话，其他会话的固定和最近使用顺序都保留。 */
    suspend fun removeSession(profileId: String, sessionKey: String) {
        dataStore.edit { values ->
            values.updateKeys(pinKey(profileId)) { it - sessionKey }
            values.updateKeys(recentKey(profileId)) { it - sessionKey }
        }
    }

    /**
     * 完整目录可以整理固定项。最近使用在打开会话时写入，可能先于 Gateway 的列表投影；
     * 目录暂时缺行时由展示层隐藏，只有明确删除该会话后才移除对应的使用记录。
     */
    suspend fun retainSessions(profileId: String, knownKeys: Set<String>, isCurrent: () -> Boolean) {
        dataStore.edit { values ->
            if (!isCurrent()) return@edit
            values.updateKeys(pinKey(profileId)) { it.filter(knownKeys::contains) }
        }
    }

    private fun MutablePreferences.updateKeys(key: Preferences.Key<String>, transform: (List<String>) -> List<String>) {
        val old = decodeKeys(this[key])
        val next = transform(old)
        if (next != old) {
            if (next.isEmpty()) remove(key) else this[key] = Json.encodeToString(next)
        }
    }

    // 复用原有固定名单的 JSON 格式，已有固定项可以直接恢复；旧数据没有最近使用字段时从空名单开始。
    private fun decodeKeys(raw: String?): List<String> = raw?.let {
        runCatching { Json.decodeFromString<List<String>>(it).distinct() }.getOrNull()
    }.orEmpty()

    private fun pinKey(profileId: String) = stringPreferencesKey("conversation_shortcut_pins:$profileId")
    private fun recentKey(profileId: String) = stringPreferencesKey("conversation_shortcut_recent:$profileId")
}
