package ink.qingwu.changting.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import ui.feice.mochi.effect.overscroll.rememberMochiOverscrollEffect
import kotlinx.coroutines.launch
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ui.feice.mochi.picker.MochiDate
import ui.feice.mochi.picker.MochiDatePicker
import java.time.LocalDate
import java.util.Locale
import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.saveable.rememberSaveable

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
                if (title != null) ProvideTextStyle(MaterialTheme.typography.titleMedium.copy(
                    fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold)) { title() }
                // Reserve space for actions even when the keyboard or large text reduces dialog height.
                if (text != null) MochiDialogScrollContent(
                    modifier = Modifier.weight(1f, fill = false), maxHeight = 560.dp
                ) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 15.sp, lineHeight = 21.sp)) { text() }
                }
                FlowRow(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    } else AlertDialog(onDismissRequest = onDismissRequest, confirmButton = confirmButton,
        dismissButton = dismissButton, title = title, text = text, containerColor = containerColor)
}

@Composable
internal fun AppDatePicker(date: LocalDate, onDismiss: () -> Unit, onSelect: (LocalDate) -> Unit) {
    var day by rememberSaveable(date) { mutableLongStateOf(date.toEpochDay()) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择日期") },
        text = {
            // Match the Chinese UI even when Android's system locale uses long month names.
            val current = LocalConfiguration.current
            val chinese = remember(current) { Configuration(current).apply { setLocale(Locale.SIMPLIFIED_CHINESE) } }
            CompositionLocalProvider(LocalConfiguration provides chinese) {
                MochiDatePicker(
                    date = MochiDate.ofEpochDay(day),
                    onDateChange = { day = it.epochDay },
                    modifier = Modifier.fillMaxWidth(),
                    max = MochiDate.today()
                )
            }
        },
        dismissButton = { AppTextButton(onDismiss) { Text("取消") } },
        confirmButton = { AppTextButton({ onSelect(LocalDate.ofEpochDay(day)) }) { Text("确定") } }
    )
}

/** Full-screen tools share the same safe edges as the main routes. The title bar owns the top inset. */
@Composable
internal fun ToolPage(
    dismiss: () -> Unit,
    title: String,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false
    )) {
        val view = androidx.compose.ui.platform.LocalView.current
        val dark = LocalDark.current
        SideEffect {
            (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let {
                androidx.core.view.WindowCompat.getInsetsController(it, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
        Column(Modifier.fillMaxSize().background(WeColors.ChatBg)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
            WeTopBar(title, onBack = dismiss, right = actions)
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppRefreshList(
    modifier: Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onRefresh: (suspend () -> Unit)?,
    pullFromTop: Boolean = false,
    content: LazyListScope.() -> Unit
) {
    val state = rememberLazyListState()
    if (useMochi && !pullFromTop) {
        val overscroll = rememberMochiOverscrollEffect()
        val refresh = rememberMochiRefreshState(overscroll, state, onRefresh)
        Box(modifier) {
            LazyColumn(Modifier.fillMaxSize().mochiRefreshHold(refresh), state = state,
                overscrollEffect = overscroll, contentPadding = contentPadding, content = content)
            if (onRefresh != null) MochiRefreshIndicator(refresh, Modifier.align(Alignment.TopCenter))
        }
    } else if (onRefresh != null) {
        val scope = rememberCoroutineScope()
        var refreshing by remember { mutableStateOf(false) }
        val pullState = rememberPullToRefreshState()
        PullToRefreshBox(refreshing, {
            if (!refreshing) {
                refreshing = true
                scope.launch {
                    try {
                        val start = android.os.SystemClock.elapsedRealtime()
                        onRefresh()
                        kotlinx.coroutines.delay((500 - (android.os.SystemClock.elapsedRealtime() - start)).coerceAtLeast(0))
                    } finally { refreshing = false }
                }
            }
        }, modifier, state = pullState, indicator = {
            PullToRefreshDefaults.Indicator(modifier = Modifier.align(Alignment.TopCenter), isRefreshing = refreshing, state = pullState,
                containerColor = WeColors.ChatBg, color = WeColors.Action)
        }) {
            LazyColumn(Modifier.fillMaxSize(), state, contentPadding, content = content)
        }
    } else LazyColumn(modifier, state, contentPadding, content = content)
}
