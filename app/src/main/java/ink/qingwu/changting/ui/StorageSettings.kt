package ink.qingwu.changting.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = WeColors.Action, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Text(title, color = WeColors.TextPrimary, fontSize = 16.sp)
        Spacer(Modifier.width(8.dp))
        Text(value, modifier = Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = WeColors.TextSecondary)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = WeColors.TextHint)
    }
}

private val photoColor = Color(0xFF486FA3)
private val avatarColor = Color(0xFFB57324)

@Composable
internal fun StorageSettings(usage: StorageUsage?, onChanged: (StorageUsage) -> Unit) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<MediaKind?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    if (usage == null) {
        Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }
    Column(Modifier.fillMaxWidth().background(Color.White).padding(20.dp)) {
        Text("本机数据占用", fontSize = 14.sp, color = WeColors.TextSecondary)
        Text(formatBytes(usage.totalBytes), fontSize = 32.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(WeColors.Divider)) {
            listOf(usage.historyBytes to WeColors.Action, usage.imageBytes to photoColor,
                usage.avatarBytes to avatarColor).forEach { (size, color) ->
                if (size > 0) Spacer(Modifier.weight(size.toFloat() / usage.totalBytes).fillMaxHeight().background(color))
            }
        }
    }
    SectionHeader("聊天记录")
    Column(Modifier.fillMaxWidth().background(Color.White)) {
        var managing by remember { mutableStateOf(false) }
        if (managing) HistoryManager({ managing = false }, onChanged)
        StorageRow("聊天数据库", usage.historyBytes, WeColors.Action, !clearing) { managing = true }
        Text("已在本机保存 ${usage.messageCount} 条消息。数据库还包含会话和成员信息。",
            Modifier.padding(start = 36.dp, end = 16.dp, bottom = 16.dp),
            fontSize = 13.sp, color = WeColors.TextSecondary)
    }
    SectionHeader("可清理的缓存")
    Column(Modifier.fillMaxWidth().background(Color.White)) {
        StorageRow("聊天图片", usage.imageBytes, photoColor, !clearing) { confirm = MediaKind.IMAGE }
        WeDivider(36.dp)
        StorageRow("头像", usage.avatarBytes, avatarColor, !clearing) { confirm = MediaKind.AVATAR }
    }
    feedback?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = WeColors.TextPrimary) }
    Text("图片最多缓存 ${MediaKind.IMAGE.maxMiB} MB，头像最多缓存 ${MediaKind.AVATAR.maxMiB} MB。空间不足时优先移除较早访问的文件。",
        Modifier.padding(16.dp), fontSize = 13.sp, color = WeColors.TextSecondary)
    Text("清理缓存会保留聊天记录。退出登录会清除本机记录，退出群聊会移除该群的本机记录。",
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 13.sp, color = WeColors.TextSecondary)
    Spacer(Modifier.height(24.dp))

    confirm?.let { kind ->
        val name = if (kind == MediaKind.IMAGE) "聊天图片" else "头像"
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("清理${name}缓存？", fontSize = 18.sp) },
            text = { Text("再次查看时需要联网下载。聊天记录和待发送的图片会保留。") },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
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
        Text(title, Modifier.weight(1f), fontSize = 15.sp)
        Text(formatBytes(bytes), fontSize = 14.sp, color = WeColors.TextSecondary)
        if (clear != null) {
            TextButton(onClick = clear, enabled = enabled && bytes > 0) { Text("清理") }
        }
    }
}
