package ink.qingwu.changting.ui

import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import ink.qingwu.changting.data.*
import kotlinx.coroutines.*
import ui.feice.mochi.basic.MochiTextField

@Composable
internal fun SensitiveWindow() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: (view.context as? android.app.Activity)?.window
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val previous = window?.attributes?.flags?.and(flag) != 0
        window?.addFlags(flag)
        onDispose { if (!previous) window?.clearFlags(flag) }
    }
}

@Composable
internal fun SecurityHint(text: String) {
    Text(text, Modifier.padding(horizontal = if (useMochi) 32.dp else 16.dp).padding(top = 6.dp),
        fontSize = 13.sp, lineHeight = 18.sp, color = WeColors.TextSecondary)
}

@Composable
internal fun CloudSettings(repo: ChatRepository) {
    val user = repo.session.value?.userId ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<BackupStatus?>(null) }
    var identity by remember { mutableStateOf("查询中") }
    var mode by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun close() { secret = ""; mode = ""; error = null }
    fun execute(action: String) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                when (action) {
                    "generate", "view" -> { secret = repo.recoveryKey(action == "generate"); mode = action }
                    "identity" -> { identity = repo.identity(user, secret); close() }
                    else -> {
                        val result = repo.cloud(action, secret.ifBlank { null })
                        status = result
                        if (action == "restore") Toast.makeText(context,
                            "已恢复 ${result.restored} 条密钥，跳过 ${result.skipped} 条", Toast.LENGTH_LONG).show()
                        close()
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = if (e is IllegalStateException || e is MatrixException) e.message else "操作失败，请核对密钥与网络"
            } finally { busy = false }
        }
    }
    LaunchedEffect(user, status?.enabled) {
        while (status?.enabled == true) {
            delay(15000)
            if (!busy && mode.isEmpty()) {
                val refreshed = runCatching { repo.cloud("status", null) }.getOrNull()
                if (isActive && !busy && mode.isEmpty() && refreshed != null) status = refreshed
            }
        }
    }
    LaunchedEffect(user) {
        execute("status")
        identity = runCatching { repo.identity(user) }.getOrDefault("查询失败")
    }
    SectionHeader("跨设备身份")
    SettingsGroup {
        DetailRow("我的身份", identity) {
            if (busy) return@DetailRow
            if (identity == "未设置") mode = "identity"
            else scope.launch { identity = runCatching { repo.identity(user) }.getOrDefault("查询失败") }
        }
    }
    if (identity == "未验证") SecurityHint("请在已验证的设备上打开「登录设备」，选择本机进行验证。")
    SectionHeader("房间密钥云备份")
    SettingsGroup {
        val state = status
        DetailRow("自动备份", when {
            busy -> "处理中"
            state == null -> "重新加载"
            state.enabled -> "已开启"
            state.remote && !state.localKey -> "恢复并开启"
            else -> "未开启"
        }) {
            when {
                busy -> Unit
                state == null -> execute("status")
                state.enabled -> execute("pause")
                state.localKey -> execute("resume")
                state.remote -> mode = "restore"
                else -> execute("generate")
            }
        }
        if (state?.localKey == true) {
            DetailRow("已备份", "${state.backedUp} / ${state.total}") { execute("status") }
            if (state.enabled) DetailRow("立即备份", "") { execute("manual") }
            DetailRow("查看恢复密钥", "") { execute("view") }
        }
        if (state?.remote == true) DetailRow("从云端恢复", "") { if (!busy) mode = "restore" }
    }
    SecurityHint(if (status?.enabled == true) "同步时自动备份房间密钥。换机恢复需要恢复密钥，点按已开启可暂停。"
        else "仅备份加密后的房间密钥。恢复密钥请离线保存，丢失后无法通过登录密码找回。")
    if (mode.isEmpty()) error?.let { Text(it, Modifier.padding(16.dp), color = WeColors.ErrorText) }
    if (mode.isEmpty()) return
    val title = when (mode) {
        "identity" -> "设置跨设备身份"
        "generate" -> "保存恢复密钥"
        "view" -> "恢复密钥"
        else -> "恢复并开启自动备份"
    }
    AppDialog({ if (!busy) close() }, title = { Text(title) }, text = {
        SensitiveWindow()
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (mode == "generate" || mode == "view") {
                Text("请离线保存。持有此密钥的人可能读取你的加密聊天记录。")
                SelectionContainer { Text(secret) }
            } else {
                if (mode == "identity") Text("使用登录密码为当前账号创建签名密钥。")
                MochiTextField(secret, { secret = it }, Modifier.fillMaxWidth(), secure = true,
                    placeholder = if (mode == "identity") "登录密码" else "恢复密钥")
            }
            error?.let { Text(it, color = WeColors.ErrorText) }
        }
    }, dismissButton = { if (mode != "view") AppTextButton({ if (!busy) close() }) { Text("取消") } },
        confirmButton = { AppTextButton(enabled = !busy && secret.isNotBlank(), onClick = {
            when (mode) {
                "view" -> close()
                "generate" -> execute("create")
                else -> execute(mode)
            }
        }) { Text(when (mode) { "generate" -> "已保存，开启备份"; "view" -> "关闭"; else -> "确定" }) } })
}
