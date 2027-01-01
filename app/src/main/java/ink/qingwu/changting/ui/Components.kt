package ink.qingwu.changting.ui

import kotlinx.coroutines.flow.first
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
    contentScale: ContentScale = ContentScale.Crop,
    placeholder: @Composable () -> Unit = {}
) {
    val state = rememberMedia(url, thumbPx)
    val b = state.bitmap
    if (b != null) {
        Image(bitmap = b, contentDescription = "聊天图片", modifier = modifier, contentScale = contentScale)
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            if (state.loading) placeholder()
            else Text("图片加载失败", color = Color.White, fontSize = 13.sp,
                modifier = Modifier.background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(4.dp)).padding(8.dp))
        }
    }
}

private data class MediaState(val bitmap: ImageBitmap? = null, val loading: Boolean = true)

@Composable
private fun rememberMedia(url: String?, thumbPx: Int?, kind: MediaKind = MediaKind.IMAGE): MediaState {
    val repo = LocalRepo.current
    return key(url, thumbPx, kind) {
        val state by produceState(MediaState()) {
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
    corner: Dp = 6.dp
) {
    val state = rememberMedia(url, 160, MediaKind.AVATAR)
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

/** 仿微信顶部栏：返回箭头 + 居中标题（可带副标题）+ 右侧操作区。 */
@Composable
fun WeTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    wideActions: Boolean = false,
    right: @Composable RowScope.() -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(WeColors.BarBg)
            .statusBarsPadding()
    ) {
        Box(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            if (onBack != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(48.dp)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = WeColors.TextPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Column(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = if (wideActions) 100.dp else 56.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = title,
                    color = WeColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        color = WeColors.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = right
            )
        }
    }
}

@Composable
fun UnreadBadge(count: Int, modifier: Modifier = Modifier) {
    if (count <= 0) return
    val diameter = when {
        count < 10 -> 18.dp
        count < 100 -> 20.dp
        else -> 22.dp
    }
    // Keep the label inside the circle even with a large system font scale.
    val labelSize = with(LocalDensity.current) { (if (count > 99) 10.dp else 11.dp).toSp() }
    Box(
        modifier = modifier.requiredSize(diameter).background(WeColors.Badge, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            color = Color.White,
            fontSize = labelSize,
            lineHeight = labelSize,
            softWrap = false,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
fun RedDot(modifier: Modifier = Modifier) {
    Box(modifier = modifier.requiredSize(8.dp).background(WeColors.Badge, CircleShape))
}

@Composable
fun WeDivider(indent: Dp = 0.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = indent),
        thickness = 0.6.dp,
        color = WeColors.Divider
    )
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = WeColors.TextSecondary,
        fontSize = 12.sp,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)
    )
}

@Composable
fun EmptyState(title: String, subtitle: String?, modifier: Modifier = Modifier) {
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
