package ink.qingwu.changting.ui

import android.net.Uri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.qingwu.changting.data.*
import kotlinx.coroutines.*
import ui.feice.mochi.basic.MochiTextField
import java.text.DateFormat
import java.util.Date

private val sasEmoji = ("🐶 🐱 🦁 🐎 🦄 🐷 🐘 🐰 🐼 🐓 🐧 🐢 🐟 🐙 🦋 🌷 " +
    "🌳 🌵 🍄 🌏 🌙 ☁️ 🔥 🍌 🍎 🍓 🌽 🍕 🎂 ❤️ 😀 🤖 " +
    "🎩 👓 🔧 🎅 👍 ☂️ ⌛ ⏰ 🎁 💡 📕 ✏️ 📎 ✂️ 🔒 🔑 " +
    "🔨 ☎️ 🏁 🚂 🚲 ✈️ 🚀 🏆 ⚽ 🎸 🎺 🔔 ⚓ 🎧 📁 📌").split(" ")

@Composable
internal fun SecurityDevices(repo: ChatRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<LoginDevice>?>(null) }
    var strict by remember { mutableStateOf<Boolean?>(null) }
    var detail by remember { mutableStateOf<LoginDevice?>(null) }
    val flow by repo.verification.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun notice(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    fun runTask(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { task() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "操作失败，请检查网络、文件或密码后重试" }
            finally { busy = false }
        }
    }
    LaunchedEffect(repo, flow?.id) {
        if (flow == null) runTask { strict = repo.trustedOnly(); devices = repo.devices() }
    }
    SectionHeader("登录设备")
    SettingsGroup {
        devices?.forEach { device ->
            DetailRow(device.name, "${device.id} · ${device.trust}") { detail = device }
        }
        DetailRow("刷新设备", if (busy) "处理中" else "") { runTask { strict = repo.trustedOnly(); devices = repo.devices() } }
    }
    error?.let { Text(it, Modifier.padding(16.dp), color = WeColors.ErrorText) }
    detail?.let { d ->
        AppDialog({ detail = null }, title = { Text(d.name) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("设备 ID  ${d.id}")
                Text("信任状态  ${d.trust}")
                Text("IP  ${d.ip ?: "未知"}")
                Text("最近活动  ${d.seen?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "未知"}")
            }
        }, dismissButton = { AppTextButton({ detail = null }) { Text("关闭") } },
            confirmButton = { if (d.trust in listOf("未验证", "已验证") && flow == null) {
                AppTextButton({ detail = null; runTask { repo.verify("requestQr", d.id) } }) { Text("扫码验证") }
                AppTextButton({
                detail = null
                runTask { repo.verify("request", d.id) }
            }) { Text("表情验证") } } })
    }
    CloudSettings(repo)
    SectionHeader("端到端加密")
    strict?.let { enabled ->
        SettingsGroup {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("仅向可信设备发送密钥", Modifier.weight(1f), color = WeColors.TextPrimary)
                AppSwitch(enabled) { next -> runTask { strict = repo.trustedOnly(next) } }
            }
        }
    }
    if (strict == true) SecurityHint("未验证的设备可能无法读取新消息。")
    SectionHeader("本地密钥文件")
    var destination by remember { mutableStateOf<Uri?>(null) }
    var export by remember { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { export = true; destination = it }
    val open = rememberLauncherForActivityResult(OpenDocument()) { export = false; destination = it }
    SettingsGroup {
        DetailRow("加密导出密钥", "") { create.launch("changting-keys.txt") }
        DetailRow("导入历史密钥", "") { open.launch(arrayOf("*/*")) }
    }
    destination?.let { uri ->
        var password by remember { mutableStateOf("") }
        var repeat by remember { mutableStateOf("") }
        AppDialog({ destination = null }, title = { Text(if (export) "设置备份密码" else "输入备份密码") },
            text = {
                SensitiveWindow()
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MochiTextField(password, { password = it }, secure = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        placeholder = if (export) "至少 12 个字符" else "密码")
                    if (export) MochiTextField(repeat, { repeat = it }, secure = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), placeholder = "确认密码")
                }
            }, dismissButton = { AppTextButton({ destination = null }) { Text("取消") } },
            confirmButton = { AppTextButton(enabled = !busy && password.isNotEmpty() &&
                (!export || password.length >= 12 && password == repeat), onClick = {
                destination = null
                runTask { notice(repo.transferKeys(uri, password, export)) }
            }) { Text(if (export) "导出" else "导入") } })
    }
    SectionGap()
}

@Composable
internal fun VerificationPrompt(repo: ChatRepository) {
    val flow by repo.verification.collectAsStateWithLifecycle()
    val current = flow ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember(current.id) { mutableStateOf<String?>(null) }
    var busy by remember(current.id) { mutableStateOf(false) }
    fun step(action: String, code: String? = null) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                repo.verify(action, current.id, code)
                error = null
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = if (e is IllegalStateException) e.message else "验证中断，请检查网络后重试" }
            finally { busy = false }
        }
    }
    if (current.state in listOf("完成", "已取消", "已超时", "身份已验证", "身份未确认")) {
        LaunchedEffect(current) {
            val message = if (current.state == "完成") "核对结束，请在安全与隐私中查看设备信任状态" else current.state
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            repo.verification.compareAndSet(current, null)
        }
        return
    }
    LaunchedEffect(current.id) {
        while (isActive) {
            delay(1500)
            if (!busy && error == null) step("poll")
        }
    }
    current.let { f ->
        val compare = f.symbols.isNotEmpty()
        AppDialog({ step("cancel") }, title = { Text(f.state) }, text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                SensitiveWindow()
                Text(f.peer, color = WeColors.TextPrimary)
                if (f.device.isNotBlank()) Text("设备  ${f.device}")
                f.qr?.let { VerificationQr(it) }
                if (f.state == "选择验证方式") {
                    if (f.canShow) AppTextButton({ step("show") }) { Text("显示二维码") }
                    if (f.canScan) ScanVerification { step("scan", it) }
                    AppTextButton({ step("sas") }) { Text("核对表情") }
                }
                if (f.state == "确认扫码") Text("确认是对方当面扫描了这台设备的二维码。")
                if (compare) {
                    Text("请确认两台设备的七个表情顺序完全一致")
                    f.symbols.chunked(4).forEach { row ->
                        Text(row.joinToString("  ") { sasEmoji[it] }, fontSize = 26.sp, lineHeight = 38.sp)
                    }
                }
                error?.let { Text(it, color = WeColors.ErrorText) }
            }
        }, dismissButton = { AppTextButton({ step(if (compare) "mismatch" else "cancel") }) {
            Text(if (compare) "不一致" else "取消", color = WeColors.ErrorText)
        } }, confirmButton = {
            if (compare) AppTextButton({ step("confirm") }) { Text("完全一致") }
            else if (f.state == "确认扫码") AppTextButton({ step("confirmQr") }) { Text("确认") }
            else if (f.state == "请求验证") AppTextButton({ step("accept") }) { Text("接受") }
        })
    }
}
