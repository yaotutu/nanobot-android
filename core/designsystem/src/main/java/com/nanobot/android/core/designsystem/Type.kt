package com.nanobot.android.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Material 3 Expressive 五级圆角契约。
 *
 * 将 extraLarge 对齐到 M3E 标准的 28dp（用于 Dialog、ModalBottomSheet 与悬浮输入胶囊），
 * 与卡片/分组容器（16dp-24dp）和普通控件（8dp-12dp）形成清晰的几何层次。
 */
val NanobotShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private fun material3TextStyle(
    size: TextUnit,
    lineHeight: TextUnit,
    weight: FontWeight = FontWeight.Normal,
    letterSpacing: TextUnit = 0.sp,
): TextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size,
    lineHeight = lineHeight,
    letterSpacing = letterSpacing,
)

/**
 * 完整 Material 3 Expressive type scale。
 *
 * 显式填满 15 个层级并增强 Display / Headline / Title / labelLarge 字重（SemiBold），
 * 使标题与正文一目了然；同时收紧英文基线中偏宽的正文字距，让中文和中英混排更紧凑耐看。
 */
val NanobotTypography = Typography(
    displayLarge = material3TextStyle(57.sp, 64.sp, FontWeight.SemiBold, letterSpacing = (-0.25).sp),
    displayMedium = material3TextStyle(45.sp, 52.sp, FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    displaySmall = material3TextStyle(36.sp, 44.sp, FontWeight.SemiBold, letterSpacing = (-0.15).sp),
    headlineLarge = material3TextStyle(32.sp, 40.sp, FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    headlineMedium = material3TextStyle(28.sp, 36.sp, FontWeight.SemiBold, letterSpacing = (-0.15).sp),
    headlineSmall = material3TextStyle(24.sp, 32.sp, FontWeight.SemiBold, letterSpacing = (-0.1).sp),
    titleLarge = material3TextStyle(22.sp, 28.sp, FontWeight.SemiBold),
    titleMedium = material3TextStyle(16.sp, 24.sp, FontWeight.SemiBold, 0.1.sp),
    titleSmall = material3TextStyle(14.sp, 20.sp, FontWeight.SemiBold, 0.1.sp),
    bodyLarge = material3TextStyle(16.sp, 24.sp),
    bodyMedium = material3TextStyle(14.sp, 20.sp),
    bodySmall = material3TextStyle(12.sp, 16.sp),
    labelLarge = material3TextStyle(14.sp, 20.sp, FontWeight.SemiBold, 0.1.sp),
    labelMedium = material3TextStyle(12.sp, 16.sp, FontWeight.Medium, 0.1.sp),
    labelSmall = material3TextStyle(11.sp, 16.sp, FontWeight.Medium, 0.1.sp),
)
