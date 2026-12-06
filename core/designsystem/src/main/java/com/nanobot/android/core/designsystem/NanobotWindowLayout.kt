package com.nanobot.android.core.designsystem

/**
 * 多栏页面都需要足够高度容纳独立的导航或表单。各页面传入自己的最小内容宽度，
 * 窗口缩放时应使用配置尺寸，避免输入法出现或消失触发页面形态切换。
 */
fun supportsNanobotPanes(widthDp: Float, heightDp: Float, minimumWidthDp: Float): Boolean =
    widthDp >= minimumWidthDp && heightDp >= 480f
