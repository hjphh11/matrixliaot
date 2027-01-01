package ink.qingwu.changting.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import ui.feice.mochi.ios.IosPalette
import ui.feice.mochi.ios.MochiIosTheme

// 自绘内容和仍使用 Material 的控件共用 Mochi 的 iOS 语义色。
object WeColors {
    private val palette @Composable get() = IosPalette.of(isSystemInDarkTheme())
    val Green @Composable get() = palette.tint
    val Action @Composable get() = palette.tint
    val ActionSurface @Composable get() = palette.tertiaryFill
    val ChatBg @Composable get() = palette.groupedBackground
    val BarBg @Composable get() = palette.groupedBackground
    val BottomBar @Composable get() = palette.secondaryGroupedBackground
    val ListBg @Composable get() = palette.secondaryGroupedBackground
    val TextPrimary @Composable get() = palette.label
    val TextSecondary @Composable get() = palette.secondaryLabel
    val TextHint @Composable get() = palette.secondaryLabel
    val Divider @Composable get() = palette.separator
    val Badge @Composable get() = palette.red
    val Link @Composable get() = palette.link
    val InputBg @Composable get() = palette.secondaryBackground
    val WarnBg @Composable get() = palette.secondaryGroupedBackground
    val WarnText @Composable get() = palette.label
    val ErrorBg @Composable get() = palette.secondaryGroupedBackground
    val ErrorText @Composable get() = palette.red
}

@Composable
fun ChangtingTheme(content: @Composable () -> Unit) {
    MochiIosTheme {
        val dark = isSystemInDarkTheme()
        val ios = IosPalette.of(dark)
        val scheme = if (dark) darkColorScheme() else lightColorScheme()
        MaterialTheme(
            colorScheme = scheme.copy(
                primary = ios.tint,
                onPrimary = IosPalette.Light.background,
                background = ios.groupedBackground,
                onBackground = ios.label,
                surface = ios.background,
                surfaceContainerHigh = ios.secondaryGroupedBackground,
                surfaceTint = ios.tint,
                onSurface = ios.label,
                surfaceVariant = ios.secondaryBackground,
                onSurfaceVariant = ios.secondaryLabel,
                outline = ios.opaqueSeparator,
                error = ios.red
            )
        ) {
            CompositionLocalProvider(LocalContentColor provides ios.label, content = content)
        }
    }
}
