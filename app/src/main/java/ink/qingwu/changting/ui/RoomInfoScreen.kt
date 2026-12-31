package ink.qingwu.changting.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.mxidLocalpart
import kotlinx.coroutines.launch

@Composable
fun RoomInfoScreen(roomId: String, onBack: () -> Unit, onLeft: () -> Unit) {
    val repo = LocalRepo.current
    val rooms by repo.rooms.collectAsStateWithLifecycle()
    val membersMap by repo.roomMembers.collectAsStateWithLifecycle()
    val room = rooms.firstOrNull { it.roomId == roomId }
    val members = membersMap[roomId].orEmpty()
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    val isGroup = (room?.memberCount ?: members.size) > 2 && room?.isDirect != true

    LaunchedEffect(roomId) { repo.loadRoomMembers(roomId) }
    BackHandler { onBack() }

    Column(Modifier.fillMaxSize().background(WeColors.ChatBg)) {
        WeTopBar(title = "聊天信息", onBack = onBack)
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.fillMaxWidth().background(Color.White).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WeAvatar(url = room?.avatarUrl, name = room?.name?.ifBlank { "聊天" } ?: "聊天", size = 52.dp, corner = 8.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = room?.name?.ifBlank { "聊天" } ?: "聊天",
                                fontSize = 18.sp, fontWeight = FontWeight.Medium, color = WeColors.TextPrimary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${members.size.coerceAtLeast(room?.memberCount ?: 0)} 位成员" + (room?.alias?.let { " · $it" } ?: ""),
                                fontSize = 12.sp, color = WeColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    val topic = room?.topic
                    if (!topic.isNullOrBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text("群公告：$topic", fontSize = 13.sp, color = WeColors.TextSecondary, lineHeight = 19.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("房间 ID：$roomId", fontSize = 11.sp, color = WeColors.TextHint)
                    if (room?.encrypted == true) {
                        Spacer(Modifier.height(6.dp))
                        Text("已开启端到端加密（当前版本暂不支持解密）", fontSize = 12.sp, color = WeColors.WarnText)
                    }
                }
            }
            item { SectionHeader("成员（${members.size}）") }
            item {
                Column(Modifier.fillMaxWidth().background(Color.White)) {
                    members.forEach { m ->
                        val displayName = m.displayName.ifBlank { mxidLocalpart(m.userId) }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            WeAvatar(url = m.avatarUrl, name = displayName, size = 40.dp, thumbPx = 96)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(displayName, fontSize = 15.sp, color = WeColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(m.userId, fontSize = 11.sp, color = WeColors.TextHint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        WeDivider(68.dp)
                    }
                    if (members.isEmpty()) {
                        Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                            Text("正在加载成员…", fontSize = 13.sp, color = WeColors.TextHint)
                        }
                    }
                }
            }
            if (isGroup && room?.membership == "join") {
                item {
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier.fillMaxWidth().background(Color.White)
                            .clickable(enabled = !leaving) { confirmLeave = true }
                            .padding(vertical = 15.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (leaving) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = WeColors.ErrorText, strokeWidth = 2.dp)
                        } else {
                            Text("退出群聊", fontSize = 16.sp, color = WeColors.ErrorText)
                        }
                    }
                }
            }
            item { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("退出群聊", fontSize = 17.sp, fontWeight = FontWeight.Medium) },
            text = { Text("退出后将不再接收此群聊的消息，本地缓存也会被清除。", fontSize = 14.sp, color = WeColors.TextSecondary) },
            confirmButton = {
                TextButton(enabled = !leaving, onClick = {
                    confirmLeave = false
                    leaving = true
                    scope.launch {
                        val r = repo.leaveRoom(roomId)
                        leaving = false
                        if (r.isSuccess) onLeft() else repo.actionMessage.value = "退出失败：${r.exceptionOrNull()?.message}"
                    }
                }) { Text("退出", color = WeColors.ErrorText, fontWeight = FontWeight.Medium) }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) { Text("取消", color = WeColors.TextSecondary) }
            },
            containerColor = Color.White
        )
    }
}
