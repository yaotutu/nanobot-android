package com.nanobot.android.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 锁定 Nanobot Android 在 Material 3 之上对齐官方 WebUI 的令牌契约。
 *
 * 这些测试不渲染 UI，只验证主题入口已彻底切换到官方 WebUI 暖中性/炭灰体系，
 * 不会悄然退回模板紫色（#6750A4）或旧版冷钴蓝（#2B5BB8），同时保障间距与字阶完整。
 * 组件实际呈现由指定平板验收。
 */
class Material3ThemeTokensTest {
    @Test
    fun colorSchemesUseTheNanobotBrandRoles() {
        // 方案 A：清透中性画布搭配 Nanobot 品牌暖橙主色与 WebUI 青绿/琥珀点缀，兼顾品牌温度与高对比度。
        assertEquals(Color(0xFFD46212), NanobotLightColorScheme.primary)
        assertEquals(Color(0xFFFFF4E8), NanobotLightColorScheme.primaryContainer)
        assertEquals(Color(0xFFF4A949), NanobotDarkColorScheme.primary)
        assertEquals(Color(0xFF3A3129), NanobotDarkColorScheme.primaryContainer)
        assertEquals(Color(0xFFFFFFFF), NanobotLightColorScheme.background)
        assertEquals(Color(0xFFF6F6F8), NanobotLightColorScheme.surfaceContainerLow)
        assertEquals(Color(0xFFF0F1F4), NanobotLightColorScheme.surfaceContainer)
        assertEquals(Color(0xFFEBECEF), NanobotLightColorScheme.surfaceContainerHigh)
        assertEquals(Color(0xFF1E1F22), NanobotDarkColorScheme.background)
        assertEquals(Color(0xFF2C2E33), NanobotDarkColorScheme.surfaceContainer)
        assertEquals(Color(0xFF32343A), NanobotDarkColorScheme.surfaceContainerHigh)

        // 青绿次强调、内容链接、行内引用及五色语法高亮保持 WebUI 语义色，绝不退回模板紫或旧冷钴蓝。
        assertEquals(Color(0xFF1E757F), NanobotLightColorScheme.tertiary)
        assertEquals(Color(0xFF91D6DE), NanobotDarkColorScheme.tertiary)
        assertEquals(Color(0xFF207781), LightContentColors.link)
        assertEquals(Color(0xFFAD450B), LightContentColors.inlineHighlight)
        assertEquals(Color(0xFFAD450B), LightContentColors.codeKeyword)
        assertEquals(Color(0xFF207781), LightContentColors.codeString)
        assertEquals(Color(0xFF50598E), LightContentColors.codeFunction)
        assertEquals(Color(0xFF91D6DE), DarkContentColors.link)
        assertEquals(Color(0xFFEF8E30), DarkContentColors.inlineHighlight)
        assertEquals(Color(0xFFF4A949), DarkContentColors.codeKeyword)
        assertEquals(Color(0xFF91D6DE), DarkContentColors.codeString)
        assertEquals(Color(0xFFC6C9E4), DarkContentColors.codeFunction)

        assertNotEquals(Color(0xFF6750A4), NanobotLightColorScheme.primary)
        assertNotEquals(Color(0xFF2B5BB8), NanobotLightColorScheme.primary)
        assertNotEquals(Color(0xFFADC6FF), NanobotDarkColorScheme.primary)
        assertNotEquals(Color(0xFFF8F9FE), NanobotLightColorScheme.background)
        assertNotEquals(Color(0xFF111319), NanobotDarkColorScheme.background)
    }

    @Test
    fun spacingKeepsTheMd3GridAndTouchTarget() {
        val spacing = NanobotSpacing()

        assertEquals(4.dp, spacing.xxs)
        assertEquals(8.dp, spacing.xs)
        assertEquals(16.dp, spacing.md)
        assertEquals(48.dp, spacing.touchTarget)
    }

    @Test
    fun typographyExposesTheCompleteMaterial3Scale() {
        assertEquals(57.sp, NanobotTypography.displayLarge.fontSize)
        assertEquals(32.sp, NanobotTypography.headlineLarge.fontSize)
        assertEquals(16.sp, NanobotTypography.bodyLarge.fontSize)
        assertEquals(11.sp, NanobotTypography.labelSmall.fontSize)
    }
}
