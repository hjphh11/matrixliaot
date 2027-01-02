package ink.qingwu.changting.ui

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.*
import ink.qingwu.changting.data.Message
import ink.qingwu.changting.data.RoomAccess
import ink.qingwu.changting.push.MessageReminder
import kotlinx.coroutines.*
import java.util.concurrent.TimeUnit

@Composable
internal fun InviteMembers(room: String, rights: RoomAccess?, close: () -> Unit) {
    val repo = LocalRepo.current
    val contacts by repo.contacts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var result by remember { mutableStateOf(mapOf<String, String>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val ids = (selected + input.trim().split(' ', '，', ',', '\n').filter { it.isNotBlank() }).toList()
    val failed = result.filterValues { it.startsWith("失败") }.keys.toList()
    fun submit(batch: List<String>) {
        busy = true
        error = null
        scope.launch {
            try {
                result = result + repo.inviteMembers(room, batch)
                input = ""
                selected = emptySet()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "邀请失败，请重试" }
            finally { busy = false }
        }
    }
    ToolPage({ if (!busy) close() }, "邀请成员", actions = {
        AppTextButton({ submit(ids) }, enabled = !busy && ids.isNotEmpty()) { Text("邀请 (${ids.size})") }
    }) {
        if (busy) AppSpinner() else SearchField(input, "@用户:服务器，多个 ID 用空格分隔") { input = it }
        if (result.isEmpty() && !busy) Text("输入完整 Matrix ID，或从下方选择联系人。已加入和已邀请的成员将自动跳过。",
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = WeColors.TextSecondary)
        error?.let { Text(it, Modifier.padding(16.dp), color = WeColors.ErrorText) }
        if (failed.isNotEmpty()) AppTextButton({ submit(failed) }, enabled = !busy) {
            Text("重试失败的 ${failed.size} 人")
        }
        LazyColumn(Modifier.weight(1f)) {
            items(result.entries.toList()) { (id, status) ->
                Text("$id  ·  $status", Modifier.padding(16.dp),
                    color = if (status.startsWith("失败")) WeColors.ErrorText else WeColors.TextSecondary)
            }
            items(contacts.filter { rights?.memberships?.get(it.userId) !in setOf("join", "invite", "ban") &&
                result[it.userId] != "已邀请" }, key = { it.userId }) { c ->
                val id = c.userId
                DetailRow((if (id in selected) "✓  " else "") + c.displayName.ifBlank { id }, id) {
                    if (!busy) selected = if (id in selected) selected - id else selected + id
                }
            }
        }
    }
}

@Composable
internal fun ReminderDialog(message: Message, close: () -> Unit, feedback: (String) -> Unit) {
    val context = LocalContext.current
    val repo = LocalRepo.current
    AppDialog(close, title = { Text("提醒我查看这条消息") }, text = {
        Column {
            listOf(1, 15, 60, 1440).forEach { minutes ->
                val label = when (minutes) { 60 -> "1 小时"; 1440 -> "1 天"; else -> "$minutes 分钟" }
                AppTextButton({
                    repo.refreshNotificationPermission()
                    if (!repo.pushEnabled.value || !repo.notificationsAllowed.value) feedback("请先在设置中开启消息通知")
                    else {
                        val request = OneTimeWorkRequestBuilder<MessageReminder>()
                            .setInitialDelay(minutes.toLong(), TimeUnit.MINUTES)
                            .setInputData(workDataOf("room" to message.roomId, "event" to message.eventId,
                                "account" to repo.session.value?.userId)).build()
                        WorkManager.getInstance(context).enqueueUniqueWork("remind:${message.eventId}",
                            ExistingWorkPolicy.REPLACE, request)
                        feedback("已设置约 $label 后提醒")
                    }
                    close()
                }) { Text("$label 后") }
            }
        }
    }, confirmButton = { AppTextButton(close) { Text("取消") } })
}

@Composable
internal fun ContinuousReader(lines: List<String>, stop: () -> Unit, feedback: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(lines) {
        val ready = CompletableDeferred<Int>()
        val finished = CompletableDeferred<Boolean>()
        val engine = TextToSpeech(context) { ready.complete(it) }
        try {
            check(withTimeoutOrNull(8000) { ready.await() } == TextToSpeech.SUCCESS)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onError(id: String?) { finished.complete(false) }
                override fun onDone(id: String?) { if (id == "end") finished.complete(true) }
            })
            val chunks = lines.flatMap { it.chunked(TextToSpeech.getMaxSpeechInputLength()) }
            check(chunks.isNotEmpty())
            chunks.forEachIndexed { index, text ->
                check(engine.speak(text, TextToSpeech.QUEUE_ADD, null,
                    if (index == chunks.lastIndex) "end" else index.toString()) == TextToSpeech.SUCCESS)
            }
            check(finished.await())
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { feedback("无法朗读，请检查系统语音引擎和语言包") }
        finally { engine.stop(); engine.shutdown() }
        stop()
    }
    AppTextButton(stop, Modifier.fillMaxWidth()) { Text("正在朗读 · 点击停止") }
}
