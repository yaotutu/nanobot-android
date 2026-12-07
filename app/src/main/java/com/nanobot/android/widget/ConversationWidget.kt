package com.nanobot.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.nanobot.android.R
import java.util.UUID

internal data class WidgetConversation(val profileId: String, val sessionKey: String)

class ConversationWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { render(context, manager, it) }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        // Launcher 移除实例时只删除该实例的绑定，其他快捷入口仍然可用。
        val editor = preferences(context).edit()
        appWidgetIds.forEach { id -> fields.forEach { field -> editor.remove("$id.$field") } }
        editor.apply()
    }

    companion object {
        private const val OPEN = "com.nanobot.android.widget.OPEN_CONVERSATION"
        private const val EXTRA_BINDING = "widget.binding"
        private val fields = listOf("profile", "session", "title", "nonce")

        private fun preferences(context: Context) =
            context.getSharedPreferences("conversation_widgets", Context.MODE_PRIVATE)

        internal fun owns(context: Context, manager: AppWidgetManager, id: Int): Boolean =
            id != AppWidgetManager.INVALID_APPWIDGET_ID &&
                manager.getAppWidgetInfo(id)?.provider == ComponentName(context, ConversationWidget::class.java)

        internal fun bind(context: Context, manager: AppWidgetManager, id: Int, target: WidgetConversation, title: String) {
            // 每次重新绑定都更换随机标识。旧 PendingIntent、复用的 widgetId 或外部伪造的 key
            // 都无法被主 Activity 当成有效跳转；Gateway 身份和会话键只保存在应用私有存储。
            preferences(context).edit()
                .putString("$id.profile", target.profileId)
                .putString("$id.session", target.sessionKey)
                .putString("$id.title", title)
                .putString("$id.nonce", UUID.randomUUID().toString())
                .apply()
            render(context, manager, id)
        }

        internal fun target(context: Context, intent: Intent): WidgetConversation? {
            if (intent.action != OPEN) return null
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            val prefs = preferences(context)
            val nonce = prefs.getString("$id.nonce", null) ?: return null
            if (intent.data != launchUri(id) || intent.getStringExtra(EXTRA_BINDING) != nonce) return null
            val profile = prefs.getString("$id.profile", null) ?: return null
            val session = prefs.getString("$id.session", null) ?: return null
            return WidgetConversation(profile, session)
        }

        private fun launchUri(id: Int): Uri =
            Uri.Builder().scheme("nanobot-widget").authority("conversation").appendPath(id.toString()).build()

        private fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val prefs = preferences(context)
            val nonce = prefs.getString("$id.nonce", null)
            val views = RemoteViews(context.packageName, R.layout.conversation_widget)
            views.setTextViewText(R.id.widget_title, prefs.getString("$id.title", null)
                ?: context.getString(R.string.widget_conversation_name))
            if (nonce != null) {
                // data 用实例 ID 区分不同 PendingIntent；校验值只放 extras，避免出现在系统导航 URI 中。
                val intent = Intent(context, ConversationWidgetLaunchActivity::class.java).setAction(OPEN)
                    .setData(launchUri(id))
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(EXTRA_BINDING, nonce)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val pending = PendingIntent.getActivity(
                    context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
                )
                views.setOnClickPendingIntent(R.id.widget_container, pending)
            }
            manager.updateAppWidget(id, views)
        }
    }
}
