package com.nanobot.android.widget

import com.nanobot.android.core.network.GatewayRead
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nanobot.android.R
import com.nanobot.android.core.designsystem.NanobotSearchBar
import com.nanobot.android.core.designsystem.NanobotTheme
import com.nanobot.android.core.model.SessionsPayload
import com.nanobot.android.core.model.SidebarStatePayload
import com.nanobot.android.core.network.GatewayApiClient
import com.nanobot.android.core.network.GatewayException
import com.nanobot.android.core.persistence.StartupCacheStore
import com.nanobot.android.core.persistence.ThemePreference
import com.nanobot.android.core.persistence.UserPreferences
import com.nanobot.android.core.persistence.UserPreferencesRepository
import com.nanobot.android.feature.auth.AuthSessionRepository
import com.nanobot.android.feature.auth.AuthState
import com.nanobot.android.feature.auth.GatewayConnectionState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import javax.inject.Inject

@AndroidEntryPoint
class ConversationWidgetConfiguration : AppCompatActivity() {
    @Inject lateinit var auth: AuthSessionRepository
    @Inject lateinit var cache: StartupCacheStore
    @Inject lateinit var api: GatewayApiClient
    @Inject lateinit var preferences: UserPreferencesRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        val manager = AppWidgetManager.getInstance(this)
        // 离开、按返回或配置失败时 Launcher 会收到取消，只有绑定和首次渲染都完成才返回成功。
        setResult(RESULT_CANCELED, result)
        if (intent.action != AppWidgetManager.ACTION_APPWIDGET_CONFIGURE ||
            !ConversationWidget.owns(this, manager, id)
        ) {
            finish()
            return
        }
        enableEdgeToEdge()
        auth.start()
        setContent {
            val session by auth.state.collectAsStateWithLifecycle()
            val userPreferences by preferences.preferences.collectAsStateWithLifecycle(UserPreferences())
            val dark = when (userPreferences.theme) {
                ThemePreference.SYSTEM -> isSystemInDarkTheme()
                ThemePreference.DARK -> true
                ThemePreference.LIGHT -> false
            }
            SideEffect {
                // 配置页由 Launcher 单独打开，同样要根据应用主题同步 edge-to-edge 系统栏的图标对比度。
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            NanobotTheme(darkTheme = dark) {
                // 身份变化立即丢弃选择和结果，迟到的旧请求不会显示到另一个账号。
                key((session as? AuthState.Ready)?.profileId, session.sessionEpoch) {
                    Picker(session) { expected, choice ->
                        val current = auth.state.value as? AuthState.Ready
                        if (current?.profileId == expected.profileId &&
                            current.sessionEpoch == expected.sessionEpoch &&
                            ConversationWidget.owns(this, manager, id)
                        ) {
                            ConversationWidget.bind(
                                context = this,
                                manager = manager,
                                id = id,
                                target = WidgetConversation(current.profileId, choice.key),
                                title = choice.title,
                            )
                            setResult(RESULT_OK, result)
                        }
                        finish()
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Picker(session: AuthState, onChoose: (AuthState.Ready, WidgetChoice) -> Unit) {
        val ready = session as? AuthState.Ready
        var attempt by remember { mutableIntStateOf(0) }
        var choices by remember { mutableStateOf<List<WidgetChoice>?>(null) }
        var loading by remember { mutableStateOf(true) }
        var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
        val query = rememberTextFieldState()
        LaunchedEffect(ready, attempt) {
            if (ready == null) return@LaunchedEffect
            loading = true
            choices = loadChoices(ready)
            loading = false
        }
        val selected = choices?.firstOrNull { it.key == selectedKey }
        Scaffold(
            topBar = { TopAppBar(title = { Text(stringResource(R.string.widget_choose_conversation)) }) },
            bottomBar = {
                // 固定确认区拥有系统栏边距，搜索键盘弹出时按钮仍然可以触达。
                Surface {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = ::finish) { Text(stringResource(android.R.string.cancel)) }
                        Button(
                            enabled = ready != null && selected != null && !loading,
                            onClick = { if (ready != null && selected != null) onChoose(ready, selected) },
                        ) { Text(stringResource(R.string.widget_bind_conversation)) }
                    }
                }
            },
            modifier = Modifier.imePadding(),
        ) { insets ->
            Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
                    when {
                        session is AuthState.Booting || (ready != null && loading) -> {
                            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(24.dp))
                        }
                        ready == null -> Text(stringResource(R.string.widget_sign_in_first))
                        choices == null -> {
                            Text(stringResource(R.string.widget_sessions_unavailable))
                            TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.retry)) }
                        }
                        choices.orEmpty().isEmpty() -> Text(stringResource(R.string.widget_no_sessions))
                        else -> {
                            Text(
                                stringResource(R.string.widget_title_on_home),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                            NanobotSearchBar(
                                state = query,
                                placeholder = stringResource(R.string.widget_search_sessions),
                                clearContentDescription = stringResource(R.string.widget_clear_search),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            // 标题用于查找，完整会话 ID 也能精确匹配。选择以稳定 key 为准，重名不会串绑。
                            val filter = query.text.toString().trim()
                            val visible = choices.orEmpty().filter {
                                it.title.contains(filter, ignoreCase = true) ||
                                    it.key.contains(filter, ignoreCase = true) ||
                                    it.chatId.contains(filter, ignoreCase = true)
                            }
                            LazyColumn(
                                modifier = Modifier.weight(1f).selectableGroup(),
                                contentPadding = PaddingValues(vertical = 8.dp),
                            ) {
                                if (visible.isEmpty()) {
                                    item { Text(stringResource(R.string.widget_no_matching_sessions)) }
                                }
                                items(visible, key = WidgetChoice::key) { choice ->
                                    val checked = choice.key == selectedKey
                                    ListItem(
                                        modifier = Modifier.selectable(
                                            selected = checked,
                                            role = Role.RadioButton,
                                            onClick = { selectedKey = choice.key },
                                        ),
                                        leadingContent = { RadioButton(selected = checked, onClick = null) },
                                        headlineContent = {
                                            Text(choice.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        },
                                        supportingContent = {
                                            Text(choice.chatId, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun loadChoices(session: AuthState.Ready): List<WidgetChoice>? {
        // 配置 Activity 可以比主界面先启动。独立读取同一个 Gateway 契约，避免重置正在使用的 Sidebar 仓库。
        if (session.connection == GatewayConnectionState.ONLINE) {
            try {
                return coroutineScope {
                    val sessions = async { api.read<SessionsPayload>(GatewayRead.SESSIONS) }
                    val sidebar = async { api.read<SidebarStatePayload>(GatewayRead.SIDEBAR_STATE) }
                    val state = sidebar.await()
                    sessions.await().sessions.mapNotNull { row ->
                        // 归档来自会话行，侧栏偏好只用于标题等展示配置。
                        row.key.takeUnless { row.archived }?.let { key ->
                            val chatId = row.chatId ?: key.substringAfter(':')
                            WidgetChoice(
                                key = key,
                                chatId = chatId,
                                title = state.titleOverrides[key] ?: row.title?.takeIf(String::isNotBlank)
                                    ?: row.preview?.takeIf(String::isNotBlank) ?: chatId,
                            )
                        }
                    }
                }
            } catch (_: GatewayException) {
                // 网络错误时仍能使用该登录身份的本地快照，协程取消继续向上传播。
            }
        }
        val snapshot = cache.loadSidebar(session.profileId)?.snapshot ?: return null
        return snapshot.sessions.filterNot { it.archived }.map { row ->
            WidgetChoice(
                key = row.key,
                chatId = row.chatId,
                title = snapshot.sidebar.titleOverrides[row.key] ?: row.title?.takeIf(String::isNotBlank)
                    ?: row.preview.takeIf(String::isNotBlank) ?: row.chatId,
            )
        }
    }
}

private data class WidgetChoice(val key: String, val chatId: String, val title: String)
