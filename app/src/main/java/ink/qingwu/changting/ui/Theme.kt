package ink.qingwu.changting.ui

import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import android.app.Activity
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import ui.feice.mochi.ios.IosPalette
import ui.feice.mochi.ios.MochiIosTheme

internal enum class Appearance(val label: String) {
    ORIGINAL("原版"), IOS("Mochi iOS")
}

internal enum class ColorMode(val label: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色")
}

internal val LocalColorMode = compositionLocalOf { ColorMode.SYSTEM }
internal val LocalSetColorMode = staticCompositionLocalOf<(ColorMode) -> Unit> { error("未提供配色设置") }
internal val LocalDark = compositionLocalOf { false }
internal val LocalFontSize = compositionLocalOf { 100 }
internal val LocalSetFontSize = staticCompositionLocalOf<(Int) -> Unit> { error("未提供字体设置") }
internal val LocalAppearance = compositionLocalOf { Appearance.IOS }
internal val LocalSelectAppearance = staticCompositionLocalOf<(Appearance) -> Unit> { error("未提供外观设置") }
internal val useMochi: Boolean @Composable get() = LocalAppearance.current == Appearance.IOS

// 自绘内容和仍使用 Material 的控件共用 Mochi 的 iOS 语义色。
object WeColors {
    private val palette @Composable get() = IosPalette.of(LocalDark.current)
    val Green @Composable get() = if (useMochi) palette.tint else Color(0xFF07C160)
    val Action @Composable get() = if (useMochi) palette.tint else if (LocalDark.current) Green else Color(0xFF007844)
    val OriginalOutgoing @Composable get() = if (LocalDark.current) Color(0xFF176644) else Color(0xFF95EC69)
    val ActionSurface @Composable get() = if (useMochi || LocalDark.current) palette.tertiaryFill else Color(0xFFE4F5EB)
    val ChatBg @Composable get() = if (useMochi || LocalDark.current) palette.groupedBackground else Color(0xFFEDEDED)
    val BarBg @Composable get() = if (useMochi || LocalDark.current) palette.groupedBackground else Color(0xFFEDEDED)
    val BottomBar @Composable get() = if (useMochi || LocalDark.current) palette.secondaryGroupedBackground else Color(0xFFF7F7F7)
    val ListBg @Composable get() = if (useMochi || LocalDark.current) palette.secondaryGroupedBackground else Color(0xFFFFFFFF)
    val TextPrimary @Composable get() = if (useMochi || LocalDark.current) palette.label else Color(0xFF191919)
    val TextSecondary @Composable get() = if (useMochi && !LocalDark.current) Color(0xFF62626A) else if (LocalDark.current) palette.secondaryLabel else Color(0xFF595F5C)
    val TextHint @Composable get() = if (useMochi) TextSecondary else if (LocalDark.current) palette.secondaryLabel else Color(0xFF656B68)
    val Divider @Composable get() = if (useMochi || LocalDark.current) palette.separator else Color(0xFFE5E5E5)
    val Badge @Composable get() = if (useMochi || LocalDark.current) palette.red else Color(0xFFFA5151)
    val Link @Composable get() = if (useMochi || LocalDark.current) palette.link else Color(0xFF576B95)
    val InputBg @Composable get() = if (useMochi || LocalDark.current) palette.secondaryBackground else Color(0xFFF7F7F7)
    val WarnBg @Composable get() = if (useMochi || LocalDark.current) palette.secondaryGroupedBackground else Color(0xFFFFF5D6)
    val WarnText @Composable get() = if (useMochi || LocalDark.current) palette.label else Color(0xFF8A6D1D)
    val ErrorBg @Composable get() = if (useMochi || LocalDark.current) palette.secondaryGroupedBackground else Color(0xFFFDECEC)
    val ErrorText @Composable get() = if (useMochi || LocalDark.current) palette.red else Color(0xFFC0392B)
}

@Composable
fun ChangtingTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("appearance", 0) }
    var selected by remember(preferences) {
        mutableStateOf(if (preferences.getBoolean("mochi_ios", true)) Appearance.IOS else Appearance.ORIGINAL)
    }
    val select = remember(preferences) {
        { appearance: Appearance ->
            preferences.edit().putBoolean("mochi_ios", appearance == Appearance.IOS).apply()
            selected = appearance
        }
    }
    var size by remember(preferences) { mutableIntStateOf(preferences.getInt("fontPercent", 100)) }
    val setSize = remember(preferences) {
        { percent: Int ->
            size = percent.coerceIn(85, 135)
            preferences.edit().putInt("fontPercent", size).apply()
        }
    }
    val density = LocalDensity.current
    val scaled = remember(density, size) { Density(density.density, density.fontScale * size / 100f) }
    var mode by remember(preferences) {
        mutableStateOf(ColorMode.entries.find { it.name == preferences.getString("colorMode", null) } ?: ColorMode.SYSTEM)
    }
    val setMode = remember(preferences) {
        { value: ColorMode ->
            preferences.edit().putString("colorMode", value.name).apply()
            mode = value
        }
    }
    val dark = when (mode) {
        ColorMode.SYSTEM -> isSystemInDarkTheme()
        ColorMode.LIGHT -> false
        ColorMode.DARK -> true
    }
    val view = LocalView.current
    DisposableEffect(view, dark) {
        (view.context as? Activity)?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        onDispose { }
    }
    // 保持组合树稳定，切换外观时保留路由、滚动位置和输入状态。
    CompositionLocalProvider(LocalAppearance provides selected, LocalSelectAppearance provides select,
        LocalDark provides dark, LocalColorMode provides mode, LocalSetColorMode provides setMode,
        LocalDensity provides scaled, LocalFontSize provides size, LocalSetFontSize provides setSize) {
        MochiIosTheme(isDark = dark) {
            val ios = IosPalette.of(dark)
            val scheme = if (dark) darkColorScheme() else lightColorScheme()
            val colors = if (useMochi) scheme.copy(
                primary = ios.tint, onPrimary = Color.White,
                background = ios.groupedBackground, onBackground = ios.label,
                surface = ios.background, surfaceContainerHigh = ios.secondaryGroupedBackground,
                surfaceTint = ios.tint, onSurface = ios.label, surfaceVariant = ios.secondaryBackground,
                onSurfaceVariant = ios.secondaryLabel, outline = ios.opaqueSeparator, error = ios.red
            ) else scheme.copy(
                primary = WeColors.Action,
                onPrimary = Color.White,
                background = WeColors.ChatBg,
                surface = WeColors.ListBg,
                surfaceContainerHigh = WeColors.ListBg,
                surfaceTint = WeColors.ListBg,
                onSurface = WeColors.TextPrimary,
                onBackground = WeColors.TextPrimary,
                surfaceVariant = WeColors.BottomBar,
                onSurfaceVariant = WeColors.TextSecondary,
                outline = WeColors.Divider
            )
            MaterialTheme(colorScheme = colors) {
                CompositionLocalProvider(LocalContentColor provides colors.onSurface, content = content)
            }
        }
    }
}
