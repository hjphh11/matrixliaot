package ink.qingwu.changting.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 微信同款配色（只做浅色，和微信一致）。 */
object WeColors {
    val Green = Color(0xFF07C160)
    val Action = Color(0xFF007844)
    val ActionSurface = Color(0xFFE4F5EB)
    val BubbleMine = Color(0xFF95EC69)
    val BubbleOther = Color(0xFFFFFFFF)
    val ChatBg = Color(0xFFEDEDED)
    val BarBg = Color(0xFFEDEDED)
    val BottomBar = Color(0xFFF7F7F7)
    val ListBg = Color(0xFFFFFFFF)
    val TextPrimary = Color(0xFF191919)
    val TextSecondary = Color(0xFF595F5C)
    val TextHint = Color(0xFF656B68)
    val Divider = Color(0xFFE5E5E5)
    val Badge = Color(0xFFFA5151)
    val Link = Color(0xFF576B95)
    val InputBg = Color(0xFFF7F7F7)
    val WarnBg = Color(0xFFFFF5D6)
    val WarnText = Color(0xFF8A6D1D)
    val ErrorBg = Color(0xFFFDECEC)
    val ErrorText = Color(0xFFC0392B)
}

@Composable
fun ChangtingTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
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
        ),
        content = content
    )
}
