package ink.qingwu.changting.ui

import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import ink.qingwu.changting.data.Message
import ink.qingwu.changting.util.TimeFormat
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

@Composable
internal fun FileTile(m: Message, tap: MutableState<() -> Unit>) {
    val context = LocalContext.current
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val name = (m.filename?.takeIf { it.isNotBlank() } ?: m.body).substringAfterLast('/').ifBlank { "附件" }
    val ext = name.substringAfterLast('.', "").uppercase().take(8)
    val url = m.mediaUrl
    var saved by rememberSaveable(m.eventId) { mutableStateOf<Uri?>(null) }
    var busy by remember(m.eventId) { mutableStateOf(false) }
    var failed by remember(m.eventId) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(m.mime ?: "application/octet-stream")) { dest ->
        if (dest != null && url != null) scope.launch {
            busy = true
            try {
                repo.saveDocument(url, dest)
                saved = dest
                failed = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    SideEffect {
        tap.value = {
            val uri = saved
            if (!busy && url != null) {
                if (uri == null) picker.launch(name)
                else try {
                    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, m.mime ?: context.contentResolver.getType(uri))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (_: Exception) {
                    Toast.makeText(context, "文件已保存，未找到可打开的应用", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    val label = when {
        busy -> "下载中"
        failed -> "重试"
        saved != null -> "打开"
        url == null -> "不可用"
        else -> "下载"
    }
    Row(Modifier.width(274.dp).background(WeColors.ListBg)
        .border(1.dp, WeColors.TextSecondary.copy(.2f), RoundedCornerShape(14.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(44.dp).background(WeColors.ActionSurface, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.InsertDriveFile, "文件", Modifier.size(28.dp), tint = WeColors.Action)
        }
        Column(Modifier.weight(1f)) {
            Text(name, color = WeColors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp)
            Text(listOf(ext, TimeFormat.fileSize(m.size).ifBlank { "大小未知" }).filter { it.isNotBlank() }.joinToString(" · "),
                color = WeColors.TextSecondary, fontSize = 12.sp)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = WeColors.Action)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (saved != null) Icons.Outlined.OpenInNew else Icons.Outlined.Download, null, tint = WeColors.Action)
            Text(label, color = WeColors.Action, fontSize = 13.sp)
        }
    }
}

private val coverSlots = Semaphore(2)
private data class Cover(val frame: android.graphics.Bitmap?, val duration: Long)

@Composable
internal fun VideoTile(m: Message) {
    val context = LocalContext.current
    val repo = LocalRepo.current
    var cover by remember(m.mediaUrl) { mutableStateOf<Cover?>(null) }
    LaunchedEffect(m.mediaUrl) {
        cover = withContext(Dispatchers.IO) {
            coverSlots.withPermit {
                var duration = repo.duration(m.eventId) ?: 0L
                var temp: File? = null
                try {
                    val bytes = repo.attachmentBytes(requireNotNull(m.mediaUrl))
                    val file = File.createTempFile("frame-", ".tmp", context.cacheDir)
                    temp = file
                    file.writeBytes(bytes)
                    val decoder = MediaMetadataRetriever()
                    try {
                        decoder.setDataSource(file.path)
                        duration = decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: duration
                        val w = decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1
                        val h = decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1
                        val scale = 640f / maxOf(w, h, 1)
                        val frame = if (android.os.Build.VERSION.SDK_INT < 27) decoder.frameAtTime
                        else decoder.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                        Cover(frame, duration)
                    } finally { decoder.release() }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { Cover(null, duration) }
                finally { temp?.delete() }
            }
        }
    }
    val frame = cover?.frame
    val ratio = when {
        frame != null -> frame.width.toFloat() / frame.height
        m.width > 0 && m.height > 0 -> m.width.toFloat() / m.height
        else -> 16f / 9f
    }.coerceIn(.5f, 2.2f)
    val seconds = ((cover?.duration ?: 0L) + 999) / 1000
    Box(Modifier.width(if (ratio < 1f) 154.dp else 242.dp).aspectRatio(ratio).background(Color(0xff29303b)),
        contentAlignment = Alignment.Center) {
        if (frame != null) Image(frame.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else Text(if (cover == null) "加载封面…" else "封面不可用", color = Color.White,
            fontSize = 12.sp, modifier = Modifier.align(Alignment.TopStart).padding(8.dp))
        Icon(Icons.Outlined.PlayArrow, "播放视频", Modifier.size(46.dp).background(Color.Black.copy(.42f), CircleShape)
            .border(1.5.dp, Color.White, CircleShape).padding(8.dp), tint = Color.White)
        Text(if (seconds > 0) "%d:%02d".format(seconds / 60, seconds % 60) else TimeFormat.fileSize(m.size),
            color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                .background(Color.Black.copy(.55f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp))
    }
}
