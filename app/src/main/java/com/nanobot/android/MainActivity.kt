package com.nanobot.android

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import com.nanobot.android.widget.ConversationWidget
import com.nanobot.android.widget.ConversationWidgetLaunchActivity
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private val appViewModel: AppViewModel by viewModels()
    private lateinit var connectivityManager: ConnectivityManager
    private var lastWidgetClick: String? = null
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = appViewModel.setNetworkAvailable(true)
        override fun onLost(network: Network) {
            // 默认网络丢失回调可能先于 activeNetwork 快照更新。刚丢失的网络不算当前可用，
            // 只有已经切换到另一条默认网络时才保留在线；后续 onAvailable 负责恢复连接。
            val activeNetwork = connectivityManager.activeNetwork
            appViewModel.setNetworkAvailable(activeNetwork != null && activeNetwork != network)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        connectivityManager = getSystemService(ConnectivityManager::class.java)
        appViewModel.setNetworkAvailable(connectivityManager.activeNetwork != null)
        connectivityManager.registerDefaultNetworkCallback(networkCallback)
        // 进程回收后的新点击也可能带有旧任务的 saved state。比较点击标识，允许新的请求，
        // 同时让旋转和普通任务恢复沿用已消费状态。
        lastWidgetClick = savedInstanceState?.getString(LAST_WIDGET_CLICK)
        openWidgetConversation(intent)
        setContent { NanobotRoot(appViewModel) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 桌面点击复用已有 Activity，保留草稿与当前连接，只提交新的会话选择。
        openWidgetConversation(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        // 保存一次性投递标记，避免点开小组件后手工切换会话，随后的系统重建又跳回原会话。
        outState.putString(LAST_WIDGET_CLICK, lastWidgetClick)
        super.onSaveInstanceState(outState)
    }

    private fun openWidgetConversation(intent: Intent) {
        val click = intent.getStringExtra(ConversationWidgetLaunchActivity.EXTRA_CLICK) ?: return
        if (click == lastWidgetClick) return
        val target = ConversationWidget.target(this, intent) ?: return
        lastWidgetClick = click
        appViewModel.requestWidgetConversation(target)
    }

    override fun onStart() {
        super.onStart()
        appViewModel.onForeground()
    }

    override fun onStop() {
        appViewModel.onBackground()
        super.onStop()
    }

    override fun onDestroy() {
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        super.onDestroy()
    }

    private companion object {
        const val LAST_WIDGET_CLICK = "lastWidgetClick"
    }
}


