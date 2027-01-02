package ink.qingwu.changting.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import android.speech.SpeechRecognizer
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
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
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

private class RecordingState(val localSpeech: Boolean) {
    val mode = mutableIntStateOf(0)
    val textOnly = mutableStateOf(false)
    val active = mutableStateOf<MediaRecorder?>(null)
}

private val LocalRecording = staticCompositionLocalOf<RecordingState> { error("Missing recording host") }

@Composable
internal fun WithRecordingOverlay(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val state = remember(context) {
        RecordingState(Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
    }
    CompositionLocalProvider(LocalRecording provides state) {
        Box(Modifier.fillMaxSize()) {
            content()
            state.active.value?.let { RecordingOverlay(it, state.mode.intValue, state.localSpeech && !state.textOnly.value) }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
internal fun VoiceButton(modifier: Modifier, transcript: (String) -> Unit, send: (ByteArray, Long) -> Unit, tapToType: (() -> Unit)? = null) {
    val context = LocalContext.current
    val latest by rememberUpdatedState(send)
    val scope = rememberCoroutineScope()
    var recording by remember { mutableStateOf(false) }
    val overlay = LocalRecording.current
    var mode by overlay.mode
    var active by overlay.active
    val receiveText by rememberUpdatedState(transcript)
    val localSpeech = overlay.localSpeech
    var transcribing by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    fun tip(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tip(if (it) "请再次按住说话" else "请允许使用麦克风")
    }
    val typing by rememberUpdatedState(tapToType)
    Box(modifier.height(44.dp).background(if (recording) WeColors.Action else WeColors.ListBg,
        RoundedCornerShape(if (typing != null) 14.dp else if (useMochi) 24.dp else 7.dp)).pointerInput(resumed, transcribing) {
        if (!resumed || transcribing) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            if (typing != null) {
                if (awaitLongPressOrCancellation(down.id) == null) {
                    if (currentEvent.changes.any { it.id == down.id && !it.pressed && !it.isConsumed }) typing?.invoke()
                    return@awaitEachGesture
                }
                if (!localSpeech) {
                    tip("设备不支持离线转文字，请使用键盘语音输入")
                    return@awaitEachGesture
                }
            }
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
                mic.setAudioSamplingRate(16000)
                mic.setAudioEncodingBitRate(64000)
                mic.setOutputFile(output.absolutePath)
                mic.prepare()
                mic.start()
                val start = SystemClock.elapsedRealtime()
                recording = true
                overlay.textOnly.value = typing != null
                active = mic
                mode = if (typing != null) 2 else 0
                val released = withTimeoutOrNull(60000L) {
                    var up = false
                    do {
                        val pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (pointer.isConsumed) break
                        mode = when {
                            pointer.position.y > -18.dp.toPx() -> if (typing == null) 0 else 2
                            typing != null -> 1
                            localSpeech && pointer.position.x > size.width / 2f -> 2
                            else -> 1
                        }
                        up = !pointer.pressed
                        pointer.consume()
                    } while (!up)
                    up
                } ?: true
                val duration = SystemClock.elapsedRealtime() - start
                val stopped = runCatching { mic.stop() }.isSuccess
                if (released && mode != 1) {
                    if (!stopped || duration < 500) tip("说话时间太短")
                    else {
                        val asText = mode == 2
                        scope.launch {
                            try {
                                if (asText && Build.VERSION.SDK_INT >= 33) {
                                    transcribing = true
                                    val text = kotlinx.coroutines.withTimeoutOrNull(35000) { transcribe(context, output) }
                                    if (!text.isNullOrBlank()) receiveText(text)
                                    else tip("未识别到文字，语音未发送")
                                } else latest(withContext(Dispatchers.IO) { output.readBytes() }, duration)
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { tip("录音处理失败，未发送") }
                            finally { transcribing = false; output.delete() }
                        }
                        file = null
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { tip("无法录音，请检查麦克风") }
            finally {
                active = null
                recorder?.release()
                file?.delete()
                recording = false
            }
        }
    }, contentAlignment = Alignment.Center) {
        Text(if (transcribing) "正在转文字…" else if (typing != null) {
            if (recording) "松开转文字" else "可按住 转文字"
        } else if (!recording) "按住 说话" else "松开发送",
            color = if (recording) androidx.compose.ui.graphics.Color.White else if (typing != null) WeColors.TextHint else WeColors.TextPrimary)
    }
}

@Composable
internal fun rememberVoicePlayer(onPlaying: (Boolean) -> Unit = {}): (String) -> Unit {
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
                onPlaying(true)
                while (player.isPlaying) delay(120)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, "语音播放失败", Toast.LENGTH_SHORT).show() }
            finally { onPlaying(false); player.release(); file?.delete() }
        }
    }
}

@Composable
internal fun BundleDialog(message: Message, image: (String) -> Unit, close: () -> Unit) {
    val entries = remember(message.bundle) { runCatching { JSONArray(message.bundle) }.getOrDefault(JSONArray()) }
    val play = rememberVoicePlayer()
    AppDialog(onDismissRequest = close, title = { Text("聊天记录（${entries.length()}）") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(entries.length()) { index ->
                    val item = entries.optJSONObject(index) ?: return@items
                    val url = item.optString("url").takeIf { it.startsWith("mxc://") }
                    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.optString("sender") + " · " + TimeFormat.chatTime(item.optLong("ts")),
                            fontSize = 12.sp, color = WeColors.TextSecondary)
                        when {
                            url != null && item.optString("kind") in listOf("image", "sticker") ->
                                MatrixImage(url, Modifier.size(132.dp).clickable { image(url) }, thumbPx = 480)
                            url != null && item.optString("kind") == "audio" ->
                                Text("▶  " + item.optString("body"), Modifier.clickable { play(url) }.padding(10.dp))
                            else -> RichMessage(item.optString("body"), item.optString("html").takeIf { it.isNotBlank() })
                        }
                    }
                    WeDivider()
                }
            }
        }, confirmButton = { AppTextButton(close) { Text("关闭") } })
}

@Composable
private fun RecordingOverlay(recorder: MediaRecorder?, mode: Int, localSpeech: Boolean) {
    var samples by remember { mutableStateOf(List(25) { .08f }) }
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(recorder) {
        val start = SystemClock.elapsedRealtime()
        while (isActive) {
            val peak = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
            samples = samples.drop(1) + kotlin.math.sqrt(peak / 32768f).coerceIn(.08f, 1f)
            seconds = ((SystemClock.elapsedRealtime() - start) / 1000).toInt()
            delay(75)
        }
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(.88f))) {
            val tint = when (mode) { 1 -> Color(0xFFFF6464); 2 -> Color.White; else -> Color(0xFF54CC89) }
            Column(Modifier.align(Alignment.Center).offset(y = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(188.dp, 82.dp).background(tint, RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(94.dp, 34.dp)) {
                        samples.forEachIndexed { i, value ->
                            val x = (i + .5f) * size.width / samples.size
                            drawLine(Color.Black.copy(.65f), Offset(x, center.y * (1 - value)),
                                Offset(x, center.y * (1 + value)), 2.dp.toPx(), StrokeCap.Round)
                        }
                    }
                }
                Canvas(Modifier.size(22.dp, 10.dp)) {
                    drawPath(Path().apply { lineTo(size.width, 0f); lineTo(center.x, size.height); close() }, tint)
                }
                Spacer(Modifier.height(12.dp))
                Text(when (mode) { 1 -> "松开取消"; 2 -> "松开转文字"; else -> "松开 发送语音  ${seconds}″" }, color = Color.LightGray)
            }
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 114.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly) {
                listOf(if (localSpeech) "取消" else "上滑取消", "滑到这里 转文字").take(if (localSpeech) 2 else 1).forEachIndexed { i, title ->
                    Box(Modifier.graphicsLayer { rotationZ = if (!localSpeech) 0f else if (i == 0) -9f else 9f }
                        .size(158.dp, 66.dp).background(if (mode == i + 1) tint else Color(0xFF292929), RoundedCornerShape(36.dp)),
                        contentAlignment = Alignment.Center) {
                        Text(title, color = if (mode == i + 1) Color.Black else Color.White)
                    }
                }
            }
            Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(91.dp)) {
                drawOval(Color(0xFF818181), Offset(-size.width * .25f, 0f), Size(size.width * 1.5f, size.height * 4))
            }
        }
    }
}

@Composable
internal fun AudioBubble(m: Message, mine: Boolean, playing: Boolean) {
    val repo = LocalRepo.current
    val seconds = remember(m) { repo.duration(m.eventId)?.let { (it + 999) / 1000 }
        ?: Regex("""(\d+)\s*[″"]""").find(m.body)?.groupValues?.get(1)?.toLongOrNull() }
    var frame by remember { mutableIntStateOf(3) }
    LaunchedEffect(playing) {
        if (!playing) frame = 3
        else while (isActive) { frame = frame % 3 + 1; delay(240) }
    }
    Row(Modifier.width((76 + (seconds ?: 1).coerceIn(1, 60) * 2).toInt().dp).height(26.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically) {
        val label = seconds?.let { "$it″" } ?: "音频"
        if (mine) Text(label, fontSize = 16.sp)
        val waveColor = LocalContentColor.current
        Canvas(Modifier.padding(horizontal = 5.dp).size(20.dp).graphicsLayer { scaleX = if (mine) -1f else 1f }) {
            val origin = Offset(size.width * .12f, center.y)
            for (i in 1..frame) {
                val r = size.width * i * .255f
                drawArc(waveColor, -42f, 84f, false, Offset(origin.x - r, origin.y - r), Size(2*r, 2*r),
                    style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        if (!mine) Text(label, fontSize = 16.sp)
    }
}
