package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotRowDivider

@Composable
internal fun CardDivider() {
    // 保留既有调用名以控制改动范围，实际分隔线统一使用设计系统的正文缩进规则。
    NanobotRowDivider()
}

@Composable
internal fun GroupSpacer(height: androidx.compose.ui.unit.Dp = 24.dp) {
    Spacer(Modifier.height(height))
}
