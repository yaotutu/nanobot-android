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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Nanobot Android 的固定浅色角色（Google Pixel / M3 Expressive 冷钴蓝与冷灰阶梯）。
 *
 * 相比旧版几乎全白无层次的灰色调，这里显式拉开 `surface` / `surfaceContainerLow` /
 * `surfaceContainerLowest` 与 `primaryContainer` 的明度与色相步进：
 * - 页面主画布或侧栏使用 `surfaceContainerLow`，分组内容容器使用纯白 `surfaceContainerLowest`，
 *   即使不使用阴影和重描边也能一眼看清信息分组。
 * - 固定 scheme 避免壁纸动态色让 Gateway 状态、选中态等业务语义在不同设备上发生漂移。
 */
val NanobotLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF2B5BB8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD8E2FF),
    onPrimaryContainer = Color(0xFF001A43),
    inversePrimary = Color(0xFFADC6FF),
    secondary = Color(0xFF525E7A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE3F9),
    onSecondaryContainer = Color(0xFF101C33),
    tertiary = Color(0xFF65558F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEADDFF),
    onTertiaryContainer = Color(0xFF211047),
    background = Color(0xFFF8F9FE),
    onBackground = Color(0xFF181B22),
    surface = Color(0xFFF8F9FE),
    // 五级容器严格沿冷色调渐进，确保设置卡片、侧边栏、输入框与对话框各自有明确的 tonal 位置。
    surfaceDim = Color(0xFFD7DCE8),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F4FB),
    surfaceContainer = Color(0xFFEAF0F8),
    surfaceContainerHigh = Color(0xFFE3E9F4),
    surfaceContainerHighest = Color(0xFFDCE3F0),
    onSurface = Color(0xFF181B22),
    surfaceVariant = Color(0xFFE0E5F0),
    onSurfaceVariant = Color(0xFF444A58),
    surfaceTint = Color(0xFF2B5BB8),
    inverseSurface = Color(0xFF2D3038),
    inverseOnSurface = Color(0xFFEFF1F9),
    outline = Color(0xFF737A89),
    outlineVariant = Color(0xFFC4CAD8),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    scrim = Color(0xFF000000),
)

/**
 * Nanobot Android 的固定深色角色。
 *
 * 深色方案采用独立 tonal roles，而不是机械反相：暗色下 `surfaceContainerLowest`（深渊黑灰）与
 * `surfaceContainerLow` / `surfaceContainerHigh` 保持稳健反差，避免夜间模式下卡片边界塌陷。
 */
val NanobotDarkColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFADC6FF),
    onPrimary = Color(0xFF002E6E),
    primaryContainer = Color(0xFF1A438E),
    onPrimaryContainer = Color(0xFFD8E2FF),
    inversePrimary = Color(0xFF2B5BB8),
    secondary = Color(0xFFBAC6E3),
    onSecondary = Color(0xFF243049),
    secondaryContainer = Color(0xFF394662),
    onSecondaryContainer = Color(0xFFDCE3F9),
    tertiary = Color(0xFFD0BCFF),
    onTertiary = Color(0xFF36275D),
    tertiaryContainer = Color(0xFF4D3D75),
    onTertiaryContainer = Color(0xFFEADDFF),
    background = Color(0xFF111319),
    onBackground = Color(0xFFE2E6F0),
    surface = Color(0xFF111319),
    // 深色容器保持冷灰阶梯，输入胶囊与弹层自然浮于阅读画布之上。
    surfaceDim = Color(0xFF111319),
    surfaceBright = Color(0xFF363C4B),
    surfaceContainerLowest = Color(0xFF0B0E14),
    surfaceContainerLow = Color(0xFF181C24),
    surfaceContainer = Color(0xFF1E232D),
    surfaceContainerHigh = Color(0xFF262C38),
    surfaceContainerHighest = Color(0xFF303746),
    onSurface = Color(0xFFE2E6F0),
    surfaceVariant = Color(0xFF434857),
    onSurfaceVariant = Color(0xFFC3C9D7),
    surfaceTint = Color(0xFFADC6FF),
    inverseSurface = Color(0xFFE2E6F0),
    inverseOnSurface = Color(0xFF2D3038),
    outline = Color(0xFF8D93A2),
    outlineVariant = Color(0xFF434857),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color(0xFF000000),
)

/**
 * Material 3 没有 Success 与 Warning 角色，因此只在这里补充 Nanobot 业务所需的语义颜色。
 * Active 继续使用 Material `primary`，Error 继续使用 Material `error`，避免复制 MD3 已有定义。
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

private val LightStatusColors = NanobotStatusColors(
    success = Color(0xFF2D6A4F),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFB9F0D0),
    onSuccessContainer = Color(0xFF002114),
    warning = Color(0xFF805600),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFDEA4),
    onWarningContainer = Color(0xFF281900),
)

private val DarkStatusColors = NanobotStatusColors(
    success = Color(0xFF9BD8B5),
    onSuccess = Color(0xFF003824),
    successContainer = Color(0xFF0C5038),
    onSuccessContainer = Color(0xFFB9F0D0),
    warning = Color(0xFFF7BD58),
    onWarning = Color(0xFF432C00),
    warningContainer = Color(0xFF614100),
    onWarningContainer = Color(0xFFFFDEA4),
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

object NanobotThemeDefaults {
    /** 当前 CompositionLocal 中的全局间距令牌。 */
    val spacing: NanobotSpacing
        @Composable get() = LocalNanobotSpacing.current

    /** Material 3 未覆盖的 Success / Warning 产品状态颜色。 */
    val statusColors: NanobotStatusColors
        @Composable get() = LocalNanobotStatusColors.current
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
    val spacing = if (compact) CompactSpacing else ComfortableSpacing

    CompositionLocalProvider(
        LocalNanobotSpacing provides spacing,
        LocalNanobotStatusColors provides statusColors,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = NanobotTypography,
            shapes = NanobotShapes,
            content = content,
        )
    }
}
