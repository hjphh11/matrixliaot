package ink.qingwu.changting.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import ink.qingwu.changting.data.Session
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EditableAvatar(session: Session) {
    val context = LocalContext.current
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                preview = withContext(Dispatchers.IO) { squareAvatar(context, uri) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                repo.actionMessage.value = "无法打开这张图片，请重新选择"
            } finally {
                busy = false
            }
        }
    }
    Box(Modifier.size(68.dp).clickable(enabled = !busy, role = Role.Button,
        onClickLabel = "更换头像") { picker.launch("image/*") }) {
        WeAvatar(session.avatarUrl, session.displayName ?: "我", 64.dp, corner = 8.dp)
        Box(Modifier.align(Alignment.BottomEnd).background(Color.White, CircleShape).padding(2.dp)
            .background(WeColors.Action, CircleShape).size(24.dp), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(15.dp), color = Color.White, strokeWidth = 2.dp)
            else Icon(Icons.Outlined.PhotoCamera, "更换头像", Modifier.size(16.dp), tint = Color.White)
        }
    }
    preview?.let { bitmap ->
        AlertDialog(
            onDismissRequest = { if (!busy) preview = null },
            title = { Text("更换头像", fontSize = 18.sp) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Image(bitmap.asImageBitmap(), "头像预览", Modifier.size(160.dp).clip(RoundedCornerShape(18.dp)))
                    Spacer(Modifier.height(12.dp))
                    Text("确认后将更新你的 Matrix 账号头像。", color = WeColors.TextSecondary)
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { preview = null }) { Text("取消") } },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val jpeg = withContext(Dispatchers.Default) {
                                ByteArrayOutputStream().use {
                                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it))
                                    it.toByteArray()
                                }
                            }
                            repo.updateAvatar(jpeg)
                            preview = null
                            repo.actionMessage.value = "头像已更新"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            preview = null
                            repo.actionMessage.value = "头像更新失败：${e.message ?: "请稍后重试"}"
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(if (busy) "上传中…" else "使用头像") }
            }
        )
    }
}

private fun squareAvatar(context: Context, uri: Uri): Bitmap {
    val resolver = context.contentResolver
    val source = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            decoder.setTargetSampleSize((longest / 1280).coerceAtLeast(1))
        }
    } else {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, opts) }
        opts.inJustDecodeBounds = false
        opts.inSampleSize = 1
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 2048) opts.inSampleSize *= 2
        val decoded = requireNotNull(resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, opts) })
        val transform = Matrix()
        resolver.openInputStream(uri)?.use {
            val exif = ExifInterface(it)
            if (exif.isFlipped) transform.postScale(-1f, 1f)
            transform.postRotate(exif.rotationDegrees.toFloat())
        }
        if (transform.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height,
            transform, true).also { decoded.recycle() }
    }
    val side = minOf(source.width, source.height)
    val size = minOf(side, 640)
    val left = (source.width - side) / 2
    val top = (source.height - side) / 2
    return createBitmap(size, size).also { output ->
        android.graphics.Canvas(output).apply {
            drawColor(android.graphics.Color.WHITE)
            drawBitmap(source, android.graphics.Rect(left, top, left + side, top + side),
                android.graphics.Rect(0, 0, size, size), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        source.recycle()
    }
}
