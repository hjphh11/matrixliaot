package ink.qingwu.changting.ui

import android.view.WindowManager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
internal fun EncryptionPage(recovery: Boolean = false, close: () -> Unit) {
    val repo = LocalRepo.current
    ToolPage(close, if (recovery) "恢复聊天记录" else "聊天安全") {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            SecurityDevices(repo, recovery)
        }
    }
}

@Composable
internal fun CloudSettings(repo: ChatRepository, recovery: Boolean, other: LoginDevice?, verify: (LoginDevice) -> Unit) {
    val user = repo.session.value?.userId ?: return SecurityHint("登录会话尚未就绪，请稍后重新打开聊天安全。")
    val scope = rememberCoroutineScope()
    val flow by repo.verification.collectAsStateWithLifecycle()
    var status by remember(user) { mutableStateOf<BackupStatus?>(null) }
    var identity by remember(user) { mutableStateOf("查询中") }
    var identityError by remember(user) { mutableStateOf<String?>(null) }
    var checking by remember(user) { mutableStateOf(false) }
    fun checkIdentity() {
        if (checking) return
        checking = true
        identity = "查询中"
        identityError = null
        scope.launch {
            try { identity = repo.identity(user) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { identity = "点按重试"; identityError = securityIssue(e) }
            finally { checking = false }
        }
    }
    var mode by remember(user) { mutableStateOf("") }
    var secret by remember(user) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    fun close() { secret = ""; mode = ""; error = null }
    fun open(next: String) {
        if (busy) return
        close()
        mode = next
    }
    fun execute(action: String) {
        if (busy) return
        busy = true
        error = null
        notice = null
        scope.launch {
            try {
                when (action) {
                    "status" -> {
                        status = repo.cloud("status")
                    }
                    "generate", "view" -> {
                        secret = repo.recoveryKey(action == "generate")
                        mode = action
                    }
                    "identity" -> {
                        identity = repo.identity(user, secret)
                        close()
                        notice = "已设置身份，可以验证其他设备和联系人。"
                    }
                    else -> {
                        val input = when (action) {
                            "create" -> secret
                            "restore" -> secret.filterNot { it.isWhitespace() }.ifEmpty { null }
                            else -> null
                        }
                        val result = repo.cloud(action, input)
                        status = result
                        notice = when (action) {
                            "restore" -> if (result.restored == 0L && result.skipped == 0)
                                "没有可新增的密钥。若仍看不到消息，请在原设备上立即备份后重试。"
                            else "已导入 ${result.restored} 条密钥，跳过 ${result.skipped} 条。已重试解密本机消息。"
                            "pause" -> "已暂停本机备份，云端已有密钥仍保留。"
                            "create" -> "已开启自动备份，请保管好恢复密钥。"
                            else -> "备份进度已更新。"
                        }
                        close()
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = when {
                    e is IllegalStateException && e.message?.any { it.code in 0x4e00..0x9fff } == true -> e.message
                    action == "restore" && e is IllegalArgumentException -> "恢复密钥无效，请检查是否完整。"
                    action == "identity" && e is MatrixException && e.httpStatus in listOf(401, 403) -> "未能设置身份，请检查登录密码和服务器认证方式。"
                    else -> securityIssue(e)
                }
            } finally { busy = false }
        }
    }
    LaunchedEffect(user, flow?.id) {
        if (flow == null) { execute("status"); checkIdentity() }
    }
    LaunchedEffect(user, status?.enabled, status?.localKey, flow?.id) {
        var checks = 0
        while (flow == null && (status?.enabled == true ||
                    (status?.remote == true && status?.localKey == false && checks++ < 6))) {
            // The verified device may send backup secrets a few sync rounds after verification.
            delay(if (status?.localKey == false) 4000 else 15000)
            if (!busy && mode.isEmpty()) {
                val before = status
                val refreshed = runCatching { repo.cloud("status") }.getOrNull()
                if (isActive && !busy && status === before && refreshed != null) {
                    status = refreshed
                    if (before?.localKey == false && refreshed.localKey) {
                        notice = "已收到另一台设备的恢复密钥，可直接恢复历史消息。"
                    }
                }
            }
        }
    }
    val state = status
    val needsKey = state?.remote == true && !state.localKey
    val heading = when {
        state == null -> if (busy) "正在检查备份…" else "无法读取备份状态"
        needsKey -> "恢复这台设备的聊天记录"
        state.localKey && !state.enabled && state.total == 0L -> "已收到恢复密钥"
        state.enabled && state.backedUp < state.total -> "正在备份房间密钥"
        state.enabled -> "自动备份已开启"
        state.localKey -> "自动备份已暂停"
        else -> "尚未备份房间密钥"
    }
    val summary = when {
        state == null -> "检查这台设备能否恢复已加密的聊天记录。"
        needsKey -> "输入原设备保存的长亭恢复密钥，或先验证另一台设备。请勿输入登录密码。"
        state.localKey && !state.enabled && state.total == 0L -> "可以直接恢复云端密钥，无需重新输入。恢复后将开启自动备份。"
        state.localKey -> "已备份 ${state.backedUp} / ${state.total} 条密钥。换机时需要恢复密钥。"
        recovery -> "云端暂无备份。请先在能读到消息的原设备上开启备份，或导入密钥文件。"
        else -> "使用加密聊天时，备份密钥可帮助换机后读取历史消息。普通聊天无需设置。"
    }
    SectionGap()
    SettingsGroup {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(heading, fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold, color = WeColors.TextPrimary)
            Text(summary, color = WeColors.TextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
            if (mode.isEmpty()) error?.let { Text(it, color = WeColors.ErrorText) }
            notice?.let { Text(it, color = WeColors.TextPrimary, fontSize = 14.sp) }
            val primary = when {
                state == null || recovery && !state.remote -> "重新检查" to "status"
                needsKey -> "输入恢复密钥" to "input"
                recovery || (state.localKey && !state.enabled && state.total == 0L) -> "恢复并开启自动备份" to "restore"
                state.enabled -> "立即备份" to "manual"
                state.localKey -> "继续自动备份" to "resume"
                else -> "设置自动备份" to "generate"
            }
            AppButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                when (primary.second) { "input" -> open("restore"); "restore" -> open("local"); else -> execute(primary.second) }
            }) { Text(if (busy) "处理中…" else primary.first) }
            if (state != null && !busy) AppTextButton({ execute("status") }, Modifier.fillMaxWidth()) { Text("重新检查备份") }
            if (other != null && (needsKey || recovery || identity == "未验证")) {
                AppTextButton({ verify(other) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("用另一台设备验证") }
            }
        }
    }
    if (state?.localKey == true) {
        SectionGap()
        SettingsGroup {
            DetailRow("查看恢复密钥", "") { execute("view") }
            if (!recovery) DetailRow("恢复历史消息", "") { open("local") }
            if (state.enabled) DetailRow("暂停自动备份", "") { open("pause") }
        }
    }
    SectionHeader("身份验证")
    SettingsGroup {
        DetailRow("我的身份", if (identity == "未设置") "设置身份" else identity) {
            when {
                identity == "未设置" -> open("identity")
                identity == "未验证" && other != null -> verify(other)
                else -> checkIdentity()
            }
        }
    }
    identityError?.let { SecurityHint(it) }
    if (identity == "暂无设备密钥") SecurityHint("服务器尚未返回本账号的设备密钥。请等待同步后点按我的身份重试，无需重置密钥。")
    if (identity == "未验证") SecurityHint("请用已登录的设备完成验证。恢复房间密钥不会自动验证身份。")
    if (mode.isEmpty()) return
    val title = when (mode) {
        "identity" -> "设置跨设备身份"
        "generate" -> "保存恢复密钥"
        "view" -> "恢复密钥"
        "pause" -> "暂停自动备份？"
        "local" -> "使用本机密钥恢复？"
        else -> "输入恢复密钥"
    }
    AppDialog({ if (!busy) close() }, title = { Text(title) }, text = {
        SensitiveWindow()
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (mode) {
                "generate", "view" -> {
                    Text("将密钥保存在安全的位置。任何持有它并能访问备份的人都可能读取你的加密消息。")
                    SelectionContainer { Text(secret, fontFamily = FontFamily.Monospace, lineHeight = 22.sp) }
                }
                "pause" -> Text("新密钥将不再上传，云端已有备份仍保留。")
                "local" -> Text("将使用此设备保存的密钥恢复历史记录，并开启自动备份。")
                else -> {
                    val password = mode == "identity"
                    Text(if (password) "输入登录密码以创建签名密钥。此操作不会开启房间加密。"
                        else "粘贴长亭备份时保存的恢复密钥。成功后会自动备份新密钥。")
                    MochiTextField(secret, { secret = it; error = null }, Modifier.fillMaxWidth(), secure = true,
                        enabled = !busy, placeholder = if (password) "登录密码" else "恢复密钥")
                }
            }
            error?.let { Text(it, color = WeColors.ErrorText) }
        }
    }, dismissButton = { if (mode != "view") AppTextButton({ if (!busy) close() }) { Text("取消") } },
        confirmButton = { AppTextButton(enabled = !busy && (mode in listOf("pause", "local") || secret.isNotBlank()), onClick = {
            when (mode) {
                "view" -> close()
                "generate" -> execute("create")
                "local" -> execute("restore")
                else -> execute(mode)
            }
        }) { Text(if (busy && mode in listOf("local", "restore")) "正在恢复密钥…" else if (busy) "处理中…" else when (mode) {
            "generate" -> "已保存，开启备份"
            "view" -> "关闭"
            "pause" -> "暂停"
            "restore", "local" -> "恢复"
            else -> "设置"
        }) } })
}
