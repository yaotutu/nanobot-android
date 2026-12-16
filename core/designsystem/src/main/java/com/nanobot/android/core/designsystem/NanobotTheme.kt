package com.nanobot.android.core.designsystem

import android.os.Build
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 浅色界面的 Material 控件采用中性前景与底色。品牌暖橙单独提供给明确需要点缀的图形，
 * 避免 Button、Switch、焦点描边等默认控件因为读取 primary 而出现大块颜色。
 */
val NanobotLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF42444B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEBECEF),
    onPrimaryContainer = Color(0xFF18191C),
    inversePrimary = Color(0xFFD2D4DA),
    secondary = Color(0xFF595A62),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEBECEF),
    onSecondaryContainer = Color(0xFF18191C),
    tertiary = Color(0xFF595A62),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEBECEF),
    onTertiaryContainer = Color(0xFF18191C),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF18191C),
    surface = Color(0xFFFFFFFF),
    // 浅色容器改用清透无黄偏的雪灰阶梯，保持桌面级通透感。
    surfaceDim = Color(0xFFE2E3E7),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F6F8),
    surfaceContainer = Color(0xFFF0F1F4),
    surfaceContainerHigh = Color(0xFFEBECEF),
    surfaceContainerHighest = Color(0xFFE3E4E8),
    onSurface = Color(0xFF18191C),
    surfaceVariant = Color(0xFFEBECF0),
    onSurfaceVariant = Color(0xFF5F626B),
    surfaceTint = Color(0xFF71747D),
    inverseSurface = Color(0xFF232428),
    inverseOnSurface = Color(0xFFF6F6F8),
    outline = Color(0xFF8A8D96),
    outlineVariant = Color(0xFFE2E4E9),
    error = Color(0xFFC62828),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE4E2),
    onErrorContainer = Color(0xFF550C0C),
    scrim = Color(0xFF000000),
)

/**
 * 深色界面沿用与浅色相同的中性色阶和控件层次，按钮前景与容器保持明暗对比。
 */
val NanobotDarkColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFD2D4DA),
    onPrimary = Color(0xFF25262B),
    primaryContainer = Color(0xFF3A3C42),
    onPrimaryContainer = Color(0xFFF2F3F5),
    inversePrimary = Color(0xFF42444B),
    secondary = Color(0xFFB4B6BE),
    onSecondary = Color(0xFF222327),
    secondaryContainer = Color(0xFF3A3C42),
    onSecondaryContainer = Color(0xFFF3F4F6),
    tertiary = Color(0xFFB4B6BE),
    onTertiary = Color(0xFF222327),
    tertiaryContainer = Color(0xFF3A3C42),
    onTertiaryContainer = Color(0xFFF3F4F6),
    background = Color(0xFF1E1F22),
    onBackground = Color(0xFFF2F3F5),
    surface = Color(0xFF1E1F22),
    // 深色容器保持通透炭灰阶梯，卡片与输入框自然浮出而不显沉闷。
    surfaceDim = Color(0xFF17181B),
    surfaceBright = Color(0xFF3E4047),
    surfaceContainerLowest = Color(0xFF16171A),
    surfaceContainerLow = Color(0xFF25262B),
    surfaceContainer = Color(0xFF2C2E33),
    surfaceContainerHigh = Color(0xFF32343A),
    surfaceContainerHighest = Color(0xFF3D4047),
    onSurface = Color(0xFFF2F3F5),
    surfaceVariant = Color(0xFF383A40),
    onSurfaceVariant = Color(0xFFB0B3BC),
    surfaceTint = Color(0xFF9A9DA6),
    inverseSurface = Color(0xFFF2F3F5),
    inverseOnSurface = Color(0xFF1E1F22),
    outline = Color(0xFF70737C),
    outlineVariant = Color(0xFF3E4047),
    error = Color(0xFFFCA5A5),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF5F1B1B),
    onErrorContainer = Color(0xFFFEE2E2),
    scrim = Color(0xFF000000),
)

// 暖橙只提供给少量产品图形。Material 默认控件和文本不读取这个令牌。
internal val LightBrandAccent = Color(0xFFD46212)
internal val DarkBrandAccent = Color(0xFFF4A949)
private val LocalNanobotBrandAccent = staticCompositionLocalOf { LightBrandAccent }

/**
 * Material 3 没有 Success 与 Warning 角色，因此只在这里补充 Nanobot 业务所需的语义颜色。
 * Active 使用 Warning 色系，Error 使用 Material `error`，避免复制已有状态定义。
 */
@Immutable
data class NanobotStatusColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
)

/**
 * 对齐官方 WebUI `tokens.css` 的内容级语义色（链接、行内引用高亮、Diff 增删色与五色语法高亮）。
 *
 * 将阅读文档与代码块着色集中在此处，保证浅/深色切换时代码、链接与 Diff 的语义对比度
 * 与官方 WebUI 保持一致，避免不同页面各自硬编码高亮色板。
 */
@Immutable
data class NanobotContentColors(
    val link: Color,
    val inlineHighlight: Color,
    val diffAdded: Color,
    val diffAddedForeground: Color,
    val diffDeleted: Color,
    val diffDeletedForeground: Color,
    // 以下 5 个语法角色严格对应 WebUI tokens.css 中的 --code-comment / --code-string /
    // --code-keyword / --code-function / --code-property。
    val codeComment: Color,
    val codeString: Color,
    val codeKeyword: Color,
    val codeFunction: Color,
    val codeProperty: Color,
)

private val LightStatusColors = NanobotStatusColors(
    success = Color(0xFF047857),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFD1FAE5),
    onSuccessContainer = Color(0xFF064E3B),
    warning = Color(0xFFB8550B),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFEEAD2),
    onWarningContainer = Color(0xFF6B2F04),
)

private val DarkStatusColors = NanobotStatusColors(
    success = Color(0xFF6EE7B7),
    onSuccess = Color(0xFF022C22),
    successContainer = Color(0xFF0F3D2E),
    onSuccessContainer = Color(0xFFD1FAE5),
    warning = Color(0xFFF4A949),
    onWarning = Color(0xFF331B00),
    warningContainer = Color(0xFF4A2E10),
    onWarningContainer = Color(0xFFFDE3C2),
)

internal val LightContentColors = NanobotContentColors(
    link = Color(0xFF207781),
    inlineHighlight = Color(0xFFAD450B),
    diffAdded = Color(0x1710B981),
    diffAddedForeground = Color(0xFF047857),
    diffDeleted = Color(0x17F43F5E),
    diffDeletedForeground = Color(0xFFBE123C),
    codeComment = Color(0xFF62626B),
    codeString = Color(0xFF207781),
    codeKeyword = Color(0xFFAD450B),
    codeFunction = Color(0xFF50598E),
    codeProperty = Color(0xFF69513E),
)

internal val DarkContentColors = NanobotContentColors(
    link = Color(0xFF91D6DE),
    inlineHighlight = Color(0xFFEF8E30),
    diffAdded = Color(0x1C6EE7B7),
    diffAddedForeground = Color(0xFF6EE7B7),
    diffDeleted = Color(0x1CFDA4AF),
    diffDeletedForeground = Color(0xFFFDA4AF),
    codeComment = Color(0xFFB0AFB5),
    codeString = Color(0xFF91D6DE),
    codeKeyword = Color(0xFFF4A949),
    codeFunction = Color(0xFFC6C9E4),
    codeProperty = Color(0xFFD4B799),
)

/**
 * 全局间距契约。
 *
 * 主间距遵循 4dp 基线与 8dp 节奏：4dp 用于图标/文字等紧邻元素，8dp 及以上用于布局层级。
 * touchTarget 固定为 48dp，避免“紧凑密度”误伤触控与 TalkBack 的最小目标尺寸。
 */
@Immutable
data class NanobotSpacing(
    val xxs: Dp = 4.dp,
    val xs: Dp = 8.dp,
    val sm: Dp = 12.dp,
    val md: Dp = 16.dp,
    val lg: Dp = 24.dp,
    val xl: Dp = 32.dp,
    val xxl: Dp = 40.dp,
    val touchTarget: Dp = 48.dp,
)

private val ComfortableSpacing = NanobotSpacing()

/**
 * 紧凑模式只压缩大间距，不改变 4dp 基线和 48dp 触控目标。
 * 这让已有 density preference 继续有效，同时不产生非 Material 节奏值。
 */
private val CompactSpacing = NanobotSpacing(
    sm = 8.dp,
    md = 12.dp,
    lg = 16.dp,
    xl = 24.dp,
    xxl = 32.dp,
)

val LocalNanobotSpacing = staticCompositionLocalOf { ComfortableSpacing }
val LocalNanobotStatusColors = staticCompositionLocalOf { LightStatusColors }
val LocalNanobotContentColors = staticCompositionLocalOf { LightContentColors }

object NanobotThemeDefaults {
    /** 发送图标和未读点使用同一个品牌色。普通控件继续从 Material 主题取色。 */
    val brandAccent: Color
        @Composable get() = LocalNanobotBrandAccent.current

    /** 当前 CompositionLocal 中的全局间距令牌。 */
    val spacing: NanobotSpacing
        @Composable get() = LocalNanobotSpacing.current

    /**
     * 会话栏、聊天和设置共用单行顶栏高度，让并排的标题与按钮落在同一水平线上。
     * 用实际字号换算行高，大字体时三个页面一起增高；系统栏 inset 仍由各自容器处理。
     */
    val singleLineTopBarHeight: Dp
        @Composable get() = with(LocalDensity.current) {
            maxOf(56.dp, MaterialTheme.typography.titleLarge.lineHeight.toDp() + 8.dp)
        }

    /** Material 3 未覆盖的 Success / Warning 产品状态颜色。 */
    val statusColors: NanobotStatusColors
        @Composable get() = LocalNanobotStatusColors.current

    /** 对齐官方 WebUI 的链接、行内高亮与 Diff 语义颜色。 */
    val contentColors: NanobotContentColors
        @Composable get() = LocalNanobotContentColors.current
}

/**
 * M3 Expressive 共享弹簧动效参数。
 *
 * Spatial 规格用于位移、尺寸展开与图标旋转，允许轻微自然过冲；
 * Effects 规格用于颜色与透明度过渡，保持临界阻尼（1.0f）以避免闪烁噪点。
 * 统一从此处取用 spec，防止不同屏幕各自写死 tween 时长导致同屏节奏冲突。
 */
object NanobotMotion {
    fun <T> spatialDefault(): SpringSpec<T> = spring(dampingRatio = 0.8f, stiffness = 380f)
    fun <T> spatialFast(): SpringSpec<T> = spring(dampingRatio = 0.8f, stiffness = 650f)
    fun <T> effectsFast(): SpringSpec<T> = spring(dampingRatio = 1.0f, stiffness = 1600f)
}

/**
 * 应用唯一的 Material 3 主题入口。
 *
 * 默认使用固定 scheme，保证产品状态与层级可复现；调用方只有显式开启 dynamicColor 且系统版本支持时
 * 才读取壁纸动态色。Nanobot 扩展状态和间距与 MaterialTheme 在同一 Provider 边界注入，Feature
 * 不得再声明自己的全局色板或间距系统。
 */
@Composable
fun NanobotTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    compact: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> NanobotDarkColorScheme
        else -> NanobotLightColorScheme
    }
    val statusColors = if (darkTheme) DarkStatusColors else LightStatusColors
    val contentColors = if (darkTheme) DarkContentColors else LightContentColors
    val spacing = if (compact) CompactSpacing else ComfortableSpacing

    CompositionLocalProvider(
        LocalNanobotSpacing provides spacing,
        LocalNanobotBrandAccent provides if (darkTheme) DarkBrandAccent else LightBrandAccent,
        LocalNanobotStatusColors provides statusColors,
        LocalNanobotContentColors provides contentColors,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = NanobotTypography,
            shapes = NanobotShapes,
            content = content,
        )
    }
}
