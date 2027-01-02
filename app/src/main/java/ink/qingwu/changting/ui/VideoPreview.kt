package ink.qingwu.changting.ui

import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import ink.qingwu.changting.data.Message
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun VideoPreview(message: Message, save: () -> Unit, close: () -> Unit, savedFile: File? = null) {
    val context = LocalContext.current
    val repo = LocalRepo.current
    var file by remember(message.eventId) { mutableStateOf<File?>(null) }
    var error by remember(message.eventId) { mutableStateOf<String?>(null) }
    LaunchedEffect(message.eventId) {
        if (savedFile != null) {
            file = savedFile
            return@LaunchedEffect
        }
        var temp: File? = null
        try {
            val bytes = repo.attachmentBytes(requireNotNull(message.mediaUrl))
            withContext(Dispatchers.IO) {
                val local = File.createTempFile("video-", ".tmp", context.cacheDir)
                temp = local
                local.writeBytes(bytes)
            }
            file = temp
            awaitCancellation()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "视频下载失败" }
        finally { temp?.delete() }
    }
    ToolPage(close, "视频", actions = { AppTextButton(save) { Text("保存") } }) {
        Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black), contentAlignment = Alignment.Center) {
            val local = file
            when {
                error != null -> Text(error.orEmpty(), color = Color.White)
                local == null -> AppSpinner(color = Color.White)
                else -> AndroidView(factory = { ctx ->
                    VideoView(ctx).apply {
                        setMediaController(MediaController(ctx).also { it.setAnchorView(this) })
                        setOnErrorListener { _, _, _ -> error = "无法播放此格式，可保存到本机查看"; true }
                        setVideoPath(local.path)
                        start()
                    }
                }, onRelease = { it.stopPlayback() }, modifier = Modifier.fillMaxWidth().wrapContentHeight())
            }
        }
    }
}
