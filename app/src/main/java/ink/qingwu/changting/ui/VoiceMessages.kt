package ink.qingwu.changting.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import ink.qingwu.changting.data.Message
import ink.qingwu.changting.util.TimeFormat
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONArray

@Suppress("DEPRECATION")
@Composable
internal fun VoiceButton(modifier: Modifier, send: (ByteArray, Long) -> Unit) {
    val context = LocalContext.current
    val latest by rememberUpdatedState(send)
    val scope = rememberCoroutineScope()
    var recording by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    fun tip(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tip(if (it) "请再次按住说话" else "请允许使用麦克风")
    }
    Box(modifier.height(48.dp).background(if (recording) WeColors.Action else androidx.compose.ui.graphics.Color.White,
        RoundedCornerShape(7.dp)).pointerInput(resumed) {
        if (!resumed) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                permission.launch(Manifest.permission.RECORD_AUDIO)
                return@awaitEachGesture
            }
            var file: File? = null
            var recorder: MediaRecorder? = null
            try {
                val output = File.createTempFile("voice-", ".m4a", context.cacheDir)
                file = output
                val mic = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
                recorder = mic
                mic.setAudioSource(MediaRecorder.AudioSource.MIC)
                mic.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                mic.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                mic.setAudioSamplingRate(44100)
                mic.setAudioEncodingBitRate(64000)
                mic.setOutputFile(output.absolutePath)
                mic.prepare()
                mic.start()
                val start = SystemClock.elapsedRealtime()
                recording = true
                cancel = false
                val released = withTimeoutOrNull(60000L) {
                    var up = false
                    do {
                        val pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (pointer.isConsumed) break
                        cancel = pointer.position.y < -24.dp.toPx()
                        up = !pointer.pressed
                        pointer.consume()
                    } while (!up)
                    up
                } ?: true
                val duration = SystemClock.elapsedRealtime() - start
                val stopped = runCatching { mic.stop() }.isSuccess
                if (released && !cancel) {
                    if (!stopped || duration < 500) tip("说话时间太短")
                    else {
                        scope.launch {
                            try { latest(withContext(Dispatchers.IO) { output.readBytes() }, duration) }
                            finally { output.delete() }
                        }
                        file = null
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { tip("无法录音，请检查麦克风") }
            finally {
                recorder?.release()
                file?.delete()
                recording = false
            }
        }
    }, contentAlignment = Alignment.Center) {
        Text(if (!recording) "按住 说话" else if (cancel) "松开取消" else "松开发送 · 上滑取消",
            color = if (recording) androidx.compose.ui.graphics.Color.White else WeColors.TextPrimary)
    }
}

@Composable
internal fun rememberVoicePlayer(): (String) -> Unit {
    val context = LocalContext.current
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    LifecycleResumeEffect(Unit) { onPauseOrDispose { job?.cancel() } }
    return { url ->
        if (job?.isActive == true) job?.cancel()
        else job = scope.launch {
            val player = MediaPlayer()
            var file: File? = null
            try {
                val bytes = repo.voiceBytes(url)
                val audio = File.createTempFile("play-", ".audio", context.cacheDir)
                file = audio
                withContext(Dispatchers.IO) {
                    audio.writeBytes(bytes)
                    player.setDataSource(audio.absolutePath)
                    player.prepare()
                }
                player.start()
                while (player.isPlaying) delay(120)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, "语音播放失败", Toast.LENGTH_SHORT).show() }
            finally { player.release(); file?.delete() }
        }
    }
}

@Composable
internal fun BundleDialog(message: Message, image: (String) -> Unit, close: () -> Unit) {
    val entries = remember(message.bundle) { runCatching { JSONArray(message.bundle) }.getOrDefault(JSONArray()) }
    val play = rememberVoicePlayer()
    AlertDialog(onDismissRequest = close, title = { Text("聊天记录（${entries.length()}）") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(entries.length()) { index ->
                    val item = entries.optJSONObject(index) ?: return@items
                    val url = item.optString("url").takeIf { it.startsWith("mxc://") }
                    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                        Text(item.optString("sender") + " · " + TimeFormat.chatTime(item.optLong("ts")),
                            fontSize = 12.sp, color = WeColors.TextSecondary)
                        when {
                            url != null && item.optString("kind") in listOf("image", "sticker") ->
                                MatrixImage(url, Modifier.size(132.dp).clickable { image(url) }, thumbPx = 480)
                            url != null && item.optString("kind") == "audio" ->
                                Text("▶  " + item.optString("body"), Modifier.clickable { play(url) }.padding(10.dp))
                            else -> Text(item.optString("body"))
                        }
                    }
                    HorizontalDivider(color = WeColors.Divider)
                }
            }
        }, confirmButton = { TextButton(close) { Text("关闭") } })
}
