package com.nanobot.android.widget

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.nanobot.android.MainActivity
import java.util.UUID

/** 桌面 PendingIntent 可重复使用，每次真正点按都在这里生成新的主界面导航请求。 */
class ConversationWidgetLaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            // 先确认实例仍有效，再通过原有任务栈打开主界面。中转 Activity 不展示界面，也不留在返回栈。
            if (savedInstanceState == null && ConversationWidget.target(this, intent) != null) {
                startActivity(
                    Intent(intent).setClass(this, MainActivity::class.java)
                        .putExtra(EXTRA_CLICK, UUID.randomUUID().toString())
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            }
        } finally {
            finish()
        }
    }

    internal companion object {
        const val EXTRA_CLICK = "widget.click"
    }
}
