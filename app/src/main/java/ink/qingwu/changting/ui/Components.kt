package ink.qingwu.changting.ui

import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import ui.feice.mochi.list.MochiListSectionHeader
import ui.feice.mochi.basic.MochiAvatar
import ui.feice.mochi.basic.MochiHorizontalDivider
import ui.feice.mochi.basic.MochiBadge
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.navigation.MochiTitleBar
import ui.feice.mochi.navigation.MochiBackButton
import kotlinx.coroutines.flow.first
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import ink.qingwu.changting.data.ChatRepository
import ink.qingwu.changting.data.MediaKind

val LocalRepo = staticCompositionLocalOf<ChatRepository> { error("ChatRepository 未提供") }

/** 从 Matrix（带 Bearer 鉴权）或本地 file:// 加载图片；加载中/失败时显示占位。 */
@Composable
fun MatrixImage(
    url: String?,
    modifier: Modifier = Modifier,
    thumbPx: Int? = null,
    original: Boolean = thumbPx == null,
    contentScale: ContentScale = ContentScale.Crop,
    placeholder: @Composable () -> Unit = {}
) {
    var attempt by remember(url) { mutableStateOf(0) }
    key(url, attempt) {
        MediaContent(url, modifier, thumbPx, original, contentScale, placeholder) { attempt++ }
    }
}

@Composable
private fun MediaContent(url: String?, modifier: Modifier, thumbPx: Int?, original: Boolean,
                         contentScale: ContentScale, placeholder: @Composable () -> Unit, retry: () -> Unit) {
    if (original && url != null) {
        val repo = LocalRepo.current
        val bytes by produceState<Result<ByteArray>?>(null, url) {
            value = runCatching { repo.attachmentBytes(url) }
        }
        val data = bytes?.getOrNull()
        if (data != null) {
            var failed by remember { mutableStateOf(false) }
            if (failed) Box(modifier, contentAlignment = Alignment.Center) { ImageRetry(retry) }
            else coil.compose.AsyncImage(data, "聊天图片", modifier, contentScale = ContentScale.Fit,
                onError = { failed = true })
            return
        } else if (bytes == null) {
            Box(modifier, contentAlignment = Alignment.Center) { placeholder() }
            return
        }
    }
    val state = rememberMedia(url, thumbPx)
    val b = state.bitmap
    if (b != null) {
        Image(bitmap = b, contentDescription = "聊天图片", modifier = modifier, contentScale = contentScale)
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            if (state.loading) placeholder()
            else ImageRetry(retry)
        }
    }
}

@Composable
private fun ImageRetry(retry: () -> Unit) {
    Text("加载失败 · 重试", color = Color.White, fontSize = 13.sp,
        modifier = Modifier.background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
            .clickable(onClick = retry).padding(8.dp))
}

private data class MediaState(val bitmap: ImageBitmap? = null, val loading: Boolean = true)

@Composable
private fun rememberMedia(url: String?, thumbPx: Int?, kind: MediaKind = MediaKind.IMAGE): MediaState {
    val repo = LocalRepo.current
    return key(url, thumbPx, kind) {
        val initial = remember(repo, url, thumbPx, kind) { repo.cachedImage(url, thumbPx, kind) }
        val state by produceState(MediaState(initial, loading = initial == null)) {
            if (initial != null) return@produceState
            val offline = !repo.syncState.value.connected
            val bitmap = repo.loadImage(url, thumbPx, kind)
            value = MediaState(bitmap, loading = false)
            if (bitmap == null && url?.startsWith("mxc://") == true &&
                (offline || !repo.syncState.value.connected)) {
                repo.syncState.first { it.connected }
                value = MediaState(repo.loadImage(url, thumbPx, kind), loading = false)
            }
        }
        state
    }
}

private val avatarPalette = listOf(
    Color(0xFF5B8FF9), Color(0xFF61C06A), Color(0xFFF6A623), Color(0xFFE86A5C),
    Color(0xFF9B7EDE), Color(0xFF3FB6C9), Color(0xFFE489B5), Color(0xFF7A8CA8)
)

fun avatarColor(name: String): Color {
    return avatarPalette[kotlin.math.abs(name.hashCode() % avatarPalette.size)]
}

/** 微信风格的圆角方形头像：有图显示图，无图显示彩色底 + 首字。 */
@Composable
fun WeAvatar(
    url: String?,
    name: String,
    size: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = 6.dp,
    square: Boolean = false
) {
    val state = rememberMedia(url, 160, MediaKind.AVATAR)
    if (useMochi && !square) {
        val bitmap = state.bitmap
        if (bitmap == null) {
            val label = name.trim().ifBlank { "聊" }
            MochiAvatar(label.substring(0, label.offsetByCodePoints(0, 1)), modifier, size)
        } else {
            MochiAvatar(modifier, size) {
                Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        return
    }
    Box(
        modifier = modifier.size(size).clip(RoundedCornerShape(corner)).background(avatarColor(name)),
        contentAlignment = Alignment.Center
    ) {
        val b = state.bitmap
        if (b != null) {
            Image(bitmap = b, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text(
                text = name.trim().ifBlank { "聊" }.let { it.substring(0, it.offsetByCodePoints(0, 1)) },
                color = Color.White,
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
fun WeTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    wideActions: Boolean = false,
    right: (@Composable RowScope.() -> Unit)? = null
) {
    if (!useMochi) {
        OriginalTopBar(title, subtitle, onBack, wideActions, right ?: {})
        return
    }
    MochiTitleBar(
        title = title,
        subtitle = subtitle,
        navigationIcon = if (onBack == null) null else ({ MochiBackButton(onClick = onBack) }),
        actions = right
    )
}

internal fun unreadLabel(count: Int): String? = when {
    count <= 0 -> null
    count > 99 -> "99+"
    else -> count.toString()
}

@Composable
fun UnreadBadge(count: Int, modifier: Modifier = Modifier) {
    if (useMochi) MochiBadge(unreadLabel(count), modifier) else OriginalBadge(count, modifier)
}

@Composable
fun RedDot(modifier: Modifier = Modifier) {
    Box(modifier = modifier.requiredSize(8.dp).background(WeColors.Badge, CircleShape))
}

@Composable
fun WeDivider(indent: Dp = 0.dp) {
    if (useMochi) MochiHorizontalDivider(Modifier.padding(start = indent)) else OriginalDivider(indent)
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    if (useMochi) {
        MochiListSectionHeader(text, modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp))
        return
    }
    Text(
        text = text,
        color = WeColors.TextSecondary,
        fontSize = 12.sp,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)
    )
}

@Composable
fun EmptyState(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    if (useMochi) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            MochiEmptyState(title, message = subtitle)
        }
        return
    }
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(WeColors.ActionSurface),
            contentAlignment = Alignment.Center
        ) {
            Text("亭", color = WeColors.Action, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, color = WeColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(subtitle, color = WeColors.TextHint, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
    }
}

/** 顶部提示条（错误 / 警告）。 */
@Composable
fun Banner(text: String, background: Color, textColor: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(background)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(text = text, color = textColor, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}


/** 申请加入系统电池优化白名单（应用内引导用：Me 页行点击、首次进首页的弹窗）。 */
fun openBatteryWhitelistSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData("package:${context.packageName}".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
