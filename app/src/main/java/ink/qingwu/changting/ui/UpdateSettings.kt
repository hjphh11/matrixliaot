package ink.qingwu.changting.ui

import ui.feice.mochi.basic.MochiProgressBar
import ui.feice.mochi.basic.MochiSheet
import ui.feice.mochi.basic.MochiSheetContent
import ui.feice.mochi.basic.MochiSheetHeader
import ui.feice.mochi.basic.rememberMochiSheetState
import ui.feice.mochi.list.MochiListRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.draw.clip
import android.content.Intent
import androidx.core.net.toUri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.BuildConfig
import ink.qingwu.changting.ChangtingApp
import ink.qingwu.changting.UpdateSource
import kotlinx.coroutines.launch

@Composable
fun StartupUpdateDialog() {
    val updates = (LocalContext.current.applicationContext as ChangtingApp).updates
    val visible by updates.startupPrompt.collectAsStateWithLifecycle()
    if (!visible) return
    if (useMochi) {
        val sheet = rememberMochiSheetState()
        LaunchedEffect(sheet) { sheet.show() }
        MochiSheet(sheet, onDismiss = { updates.startupPrompt.value = false }) {
            MochiSheetHeader("应用更新", actions = {
                AppTextButton({ sheet.hide() }) { Text("稍后") }
            })
            MochiSheetContent(verticalArrangement = Arrangement.Top) { UpdateSettings(checkOnOpen = false) }
        }
        return
    }
    Dialog(onDismissRequest = { updates.startupPrompt.value = false }) {
        Surface(shape = RoundedCornerShape(16.dp), color = WeColors.ListBg) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                UpdateSettings(checkOnOpen = false)
                AppTextButton(onClick = { updates.startupPrompt.value = false }, modifier = Modifier.align(Alignment.End).padding(horizontal = 12.dp)) {
                    Text("稍后再说")
                }
            }
        }
    }
}

@Composable
fun UpdateSettings(checkOnOpen: Boolean = true) {
    val context = LocalContext.current
    val updates = (context.applicationContext as ChangtingApp).updates
    val state by updates.state.collectAsStateWithLifecycle()
    val release = state.release
    val newer = release != null && release.code > BuildConfig.VERSION_CODE
    val scope = rememberCoroutineScope()
    var verifying by remember { mutableStateOf(false) }
    var message by remember(state.source, state.ready) { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (checkOnOpen) {
            updates.startupPrompt.value = false
            if (!updates.state.value.busy && updates.state.value.ready == null) updates.check()
        }
    }

    fun install() {
        if (verifying) return
        verifying = true
        message = null
        scope.launch {
            try {
                val file = updates.verifiedFile() ?: return@launch
                val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", file)
                context.startActivity(Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (_: android.content.ActivityNotFoundException) {
                message = "设备没有可用的安装程序"
            } catch (_: SecurityException) {
                message = "系统阻止了安装，请检查安装权限"
            } finally {
                verifying = false
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) install()
        else message = "请允许长亭安装应用，再点击安装"
    }
    val title = when {
        verifying -> "正在校验安装包"
        state.busy && release == null -> "正在检查更新…"
        state.busy && state.received == release?.size -> "正在校验安装包"
        state.busy -> "正在下载 ${release?.version}"
        state.ready != null -> "新版本已下载"
        newer -> "发现新版本 ${release?.version}"
        release != null -> "当前已是最新版本"
        state.error != null -> "检查更新失败"
        else -> "检查更新"
    }
    SectionGap()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).background(WeColors.ListBg, RoundedCornerShape(18.dp))
        .padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val accent = if (state.error == null) WeColors.Action else WeColors.ErrorText
        Box(Modifier.size(64.dp).background(accent.copy(alpha = .09f), RoundedCornerShape(20.dp)),
            contentAlignment = Alignment.Center) {
            if (state.busy && release == null) AppSpinner(Modifier.size(30.dp), color = accent, strokeWidth = 3.dp)
            else Icon(when {
                state.error != null -> Icons.Outlined.ErrorOutline
                state.ready != null -> Icons.Outlined.InstallMobile
                newer -> Icons.Outlined.SystemUpdate
                else -> Icons.Outlined.CheckCircle
            }, null, Modifier.size(34.dp), tint = accent)
        }
        SectionGap()
        Text(title, color = WeColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text("长亭 Android  ${BuildConfig.VERSION_NAME}", color = WeColors.TextSecondary, fontSize = 14.sp)
        if (newer && release != null) {
            Spacer(Modifier.height(16.dp))
            Column(Modifier.fillMaxWidth().background(WeColors.ChatBg, RoundedCornerShape(12.dp)).padding(14.dp)) {
                Text("更新内容", color = WeColors.TextSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Text(release.notes, fontSize = 14.sp, lineHeight = 22.sp)
            }
            Spacer(Modifier.height(12.dp))
            if (state.busy) {
                val fraction = state.received.toFloat() / release.size
                if (useMochi) MochiProgressBar(fraction, Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth())
                Text("${(fraction * 100).toInt()}%", color = WeColors.TextSecondary)
            }
        }
        (state.error ?: message)?.let { Text(it, Modifier.padding(top = 12.dp), color = WeColors.ErrorText, fontSize = 14.sp) }
        Spacer(Modifier.height(16.dp))
        AppButton(enabled = !verifying, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            onClick = {
                message = null
                when {
                    state.busy -> updates.cancel()
                    state.ready != null -> {
                        if (context.packageManager.canRequestPackageInstalls()) install()
                        else try {
                            permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, ("package:" + context.packageName).toUri()))
                        } catch (_: android.content.ActivityNotFoundException) {
                            message = "请在系统设置中允许长亭安装应用"
                        }
                    }
                    newer -> updates.download()
                    else -> updates.check()
                }
            }) {
            Text(when {
                state.busy -> if (newer) "取消下载" else "取消检查"
                state.ready != null -> "安装 ${release?.version}"
                newer -> "下载更新（%.1f MB）".format(release!!.size / 1_000_000.0)
                else -> "重新检查"
            })
        }
    }
    SectionHeader("下载源")
    SettingsGroup {
        UpdateSource.entries.forEach { source ->
            val selected = state.source == source
            if (useMochi) MochiListRow(
                title = source.title, selected = selected, checked = selected, role = Role.RadioButton,
                enabled = !state.busy && !verifying, onClick = { updates.check(source) },
                leading = { Icon(if (source == UpdateSource.GITHUB) Icons.Outlined.Code else Icons.Outlined.CloudDownload,
                    null, tint = if (selected) WeColors.Action else WeColors.TextSecondary) }
            ) else Row(Modifier.fillMaxWidth().selectable(selected, enabled = !state.busy && !verifying, role = Role.RadioButton) {
                updates.check(source)
            }.heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (source == UpdateSource.GITHUB) Icons.Outlined.Code else Icons.Outlined.CloudDownload,
                    null, tint = if (selected) WeColors.Action else WeColors.TextSecondary)
                Spacer(Modifier.width(12.dp))
                Text(source.title, Modifier.weight(1f), fontSize = 16.sp)
                RadioButton(selected, onClick = null, enabled = !state.busy && !verifying)
            }
            if (!useMochi && source == UpdateSource.GITHUB) WeDivider(16.dp)
        }
    }
    SectionGap()
}
