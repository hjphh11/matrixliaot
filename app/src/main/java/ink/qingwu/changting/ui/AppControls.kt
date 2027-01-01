package ink.qingwu.changting.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.*

@Composable
internal fun AppButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    if (useMochi) {
        MochiButton(onClick, modifier, enabled) {
            CompositionLocalProvider(LocalContentColor provides Color.White) { content() }
        }
    } else {
        Row(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp)).background(WeColors.Action)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            CompositionLocalProvider(LocalContentColor provides Color.White) { content() }
        }
    }
}

@Composable
internal fun AppTextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    if (useMochi) {
        MochiButton(onClick, modifier, enabled, style = MochiButtonStyle.Text) {
            val tint = if (enabled) WeColors.Action else WeColors.TextHint
            CompositionLocalProvider(LocalContentColor provides tint) { content() }
        }
    } else TextButton(onClick, modifier, enabled, content = content)
}

@Composable
internal fun AppIconButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit
) {
    if (useMochi) MochiIconButton(onClick, modifier, enabled, style = MochiButtonStyle.Text, content = content)
    else IconButton(onClick, modifier, enabled, content = content)
}

@Composable
internal fun ComposerButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    if (useMochi) MochiComposerIconButton(onClick, content = content)
    else IconButton(onClick, content = content)
}

@Composable
internal fun AppCheckbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier,
    enabled: Boolean = true) {
    if (useMochi) MochiCheckbox(checked, onCheckedChange, modifier, enabled)
    else Checkbox(checked, onCheckedChange, modifier, enabled)
}

@Composable
internal fun AppSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    if (useMochi) MochiSwitch(checked, onCheckedChange)
    else Switch(checked, onCheckedChange, colors = SwitchDefaults.colors(
        checkedTrackColor = WeColors.Green, checkedThumbColor = Color.White,
        uncheckedThumbColor = Color.White, uncheckedTrackColor = Color(0xFFD9D9D9),
        uncheckedBorderColor = Color.Transparent))
}

@Composable
internal fun AppSpinner(modifier: Modifier = Modifier, color: Color = WeColors.Action, strokeWidth: Dp = 4.dp) {
    if (useMochi) MochiActivityIndicator(modifier, color = color)
    else CircularProgressIndicator(modifier, color = color, strokeWidth = strokeWidth)
}

@Composable
internal fun AppDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null, title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null, containerColor: Color = WeColors.ListBg
) {
    if (useMochi) {
        MochiDialog(visible = true, onDismissRequest = onDismissRequest, title = "",
            actions = persistentListOf(), dismissOnOutsideTap = true) {
            CompositionLocalProvider(LocalContentColor provides WeColors.TextPrimary) {
                ProvideTextStyle(MaterialTheme.typography.titleMedium) { title?.invoke() }
                text?.invoke()
                Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.End) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    } else AlertDialog(onDismissRequest = onDismissRequest, confirmButton = confirmButton,
        dismissButton = dismissButton, title = title, text = text, containerColor = containerColor)
}
