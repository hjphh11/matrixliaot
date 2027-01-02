package ink.qingwu.changting.ui

import ui.feice.mochi.list.MochiListRow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.qingwu.changting.data.MediaKind
import ink.qingwu.changting.data.StorageUsage
import kotlinx.coroutines.launch
import java.util.Locale

internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val unit = when {
        bytes >= 1L shl 30 -> 3
        bytes >= 1L shl 20 -> 2
        else -> 1
    }
    val amount = bytes.toDouble() / (1L shl (10 * unit))
    return String.format(Locale.ROOT, "%.1f %s", amount, listOf("B", "KB", "MB", "GB")[unit])
}

@Composable
internal fun SettingsLink(icon: ImageVector, title: String, value: String, onClick: () -> Unit) {
    if (!useMochi) return OriginalSettingsLink(icon, title, value, onClick)
    MochiListRow(
        title = title,
        value = value,
        leading = { Icon(icon, null, tint = WeColors.Action) },
        chevron = true,
        onClick = onClick
    )
}

private val photoColor = Color(0xFF486FA3)
private val avatarColor = Color(0xFFB57324)

@Composable
internal fun StorageSettings(usage: StorageUsage?, onChanged: (StorageUsage) -> Unit, manage: () -> Unit) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<MediaKind?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    if (usage == null) {
        Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
            AppSpinner()
        }
        return
    }
    SectionGap()
    SettingsGroup {
        Column(Modifier.fillMaxWidth().background(WeColors.ListBg).padding(16.dp)) {
            val other = (usage.capacity - usage.available - usage.totalBytes).coerceAtLeast(0L)
            Text("设备可用 ${formatBytes(usage.available)} / ${formatBytes(usage.capacity)}", color = WeColors.TextSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(WeColors.Divider)) {
                listOf(usage.totalBytes to WeColors.Action, other to avatarColor, usage.available to WeColors.Divider)
                    .forEach { (size, color) ->
                        if (size > 0) Spacer(Modifier.weight(size.toFloat() / usage.capacity).fillMaxHeight().background(color))
                    }
            }
            Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                listOf("长亭" to WeColors.Action, "其他" to avatarColor, "可用" to WeColors.Divider).forEach { (label, color) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.size(9.dp).background(color, CircleShape))
                        Text(label, Modifier.padding(start = 5.dp), color = WeColors.TextSecondary, fontSize = 13.sp)
                    }
                }
            }
            Text("长亭已用空间", color = WeColors.TextSecondary, fontSize = 14.sp)
            Text(formatBytes(usage.totalBytes), color = WeColors.TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    SectionHeader("聊天记录")
    SettingsGroup {
        Row(Modifier.fillMaxWidth().clickable(enabled = !clearing, onClick = manage).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(9.dp).background(WeColors.Action, CircleShape))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("聊天数据库", color = WeColors.TextPrimary, fontSize = 16.sp)
                Text("${usage.messageCount} 条消息", color = WeColors.TextSecondary, fontSize = 13.sp)
            }
            Text(formatBytes(usage.historyBytes), color = WeColors.TextSecondary, fontSize = 14.sp)
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.padding(start = 6.dp).size(19.dp), tint = WeColors.TextSecondary)
        }
    }
    SectionHeader("可清理的缓存 · ${formatBytes(usage.cacheBytes)}")
    SettingsGroup {
        StorageRow("聊天媒体与表情", usage.imageBytes, photoColor, !clearing) { confirm = MediaKind.IMAGE }
        if (!useMochi) WeDivider(36.dp)
        StorageRow("头像", usage.avatarBytes, avatarColor, !clearing) { confirm = MediaKind.AVATAR }
    }
    SectionHeader("本地资源与应用")
    SettingsGroup {
        StorageRow("收藏、表情原件与壁纸", usage.resourceBytes, WeColors.Action)
        StorageRow("应用与其他数据", usage.totalBytes - usage.cacheBytes - usage.historyBytes - usage.resourceBytes, WeColors.TextSecondary)
    }
    Text("清理缓存不会删除收藏、壁纸、待发送内容或密钥。", Modifier.padding(16.dp), color = WeColors.TextSecondary, fontSize = 13.sp)
    feedback?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = WeColors.TextPrimary) }
    Spacer(Modifier.height(24.dp))

    confirm?.let { kind ->
        val name = if (kind == MediaKind.IMAGE) "聊天媒体与表情" else "头像"
        AppDialog(
            onDismissRequest = { confirm = null },
            title = { Text("清理${name}缓存？", fontSize = 18.sp) },
            text = { Text("再次查看时需要联网下载。聊天记录和待发送的图片会保留。") },
            dismissButton = { AppTextButton(onClick = { confirm = null }) { Text("取消") } },
            confirmButton = {
                AppTextButton(onClick = {
                    confirm = null
                    clearing = true
                    scope.launch {
                        try {
                            val success = repo.clearMedia(kind)
                            onChanged(repo.storageUsage())
                            feedback = if (success) "已清理${name}缓存" else "部分文件未能清理，请重试"
                        } finally {
                            clearing = false
                        }
                    }
                }) { Text("清理", color = WeColors.ErrorText) }
            }
        )
    }
}

@Composable
private fun StorageRow(title: String, bytes: Long, color: Color, enabled: Boolean = true, clear: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(9.dp).background(color, CircleShape))
        Spacer(Modifier.width(11.dp))
        Text(title, Modifier.weight(1f), fontSize = 15.sp, color = WeColors.TextPrimary)
        Text(formatBytes(bytes), fontSize = 14.sp, color = WeColors.TextSecondary)
        if (clear != null) {
            AppTextButton(onClick = clear, enabled = enabled && bytes > 0) { Text("清理") }
        }
    }
}
