package ink.qingwu.changting.ui

import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.nativeCanvas
import ink.qingwu.changting.data.RoomSummary
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
internal fun EditableAvatar(session: Session, room: RoomSummary? = null) {
    val context = LocalContext.current
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                preview = withContext(Dispatchers.IO) { decodeAvatar(context, uri) }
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
        WeAvatar(if (room == null) session.avatarUrl else room.avatarUrl, room?.name ?: session.displayName ?: "我", 64.dp, corner = 8.dp)
        Box(Modifier.align(Alignment.BottomEnd).background(Color.White, CircleShape).padding(2.dp)
            .background(WeColors.Action, CircleShape).size(24.dp), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(15.dp), color = Color.White, strokeWidth = 2.dp)
            else Icon(Icons.Outlined.PhotoCamera, "更换头像", Modifier.size(16.dp), tint = Color.White)
        }
    }
    preview?.let { bitmap ->
        var zoom by remember(bitmap) { mutableFloatStateOf(1f) }
        var center by remember(bitmap) { mutableStateOf(Offset(bitmap.width / 2f, bitmap.height / 2f)) }
        val side = (minOf(bitmap.width, bitmap.height) / zoom).toInt().coerceAtLeast(1)
        val x = (center.x - side / 2f).toInt().coerceIn(0, bitmap.width - side)
        val y = (center.y - side / 2f).toInt().coerceIn(0, bitmap.height - side)
        val crop = android.graphics.Rect(x, y, x + side, y + side)
        AlertDialog(
            onDismissRequest = { if (!busy) preview = null },
            title = { Text("更换头像", fontSize = 18.sp) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    androidx.compose.foundation.Canvas(Modifier.size(224.dp).clip(RoundedCornerShape(12.dp))
                        .pointerInput(bitmap, busy) {
                            if (!busy) detectTransformGestures { point, pan, scale, _ ->
                                val old = minOf(bitmap.width, bitmap.height) / zoom
                                zoom = (zoom * scale).coerceIn(1f, 6f)
                                val next = minOf(bitmap.width, bitmap.height) / zoom
                                val moved = center - pan * (old / size.width) +
                                    (point / size.width.toFloat() - Offset(.5f, .5f)) * (old - next)
                                center = Offset(moved.x.coerceIn(next / 2, bitmap.width - next / 2),
                                    moved.y.coerceIn(next / 2, bitmap.height - next / 2))
                            }
                        }) {
                        drawContext.canvas.nativeCanvas.drawBitmap(bitmap, crop, android.graphics.RectF(0f, 0f, size.width, size.height),
                            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("双指缩放，拖动调整头像位置", color = WeColors.TextSecondary)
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
                                    check(cropAvatar(bitmap, crop).compress(Bitmap.CompressFormat.JPEG, 90, it))
                                    it.toByteArray()
                                }
                            }
                            repo.updateAvatar(jpeg, room?.roomId)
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

private fun decodeAvatar(context: Context, uri: Uri): Bitmap {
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
    return source
}

private fun cropAvatar(source: Bitmap, rect: android.graphics.Rect): Bitmap {
    val size = minOf(rect.width(), 640)
    return createBitmap(size, size).also { output ->
        android.graphics.Canvas(output).apply {
            drawColor(android.graphics.Color.WHITE)
            drawBitmap(source, rect, android.graphics.Rect(0, 0, size, size),
                android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
    }
}
