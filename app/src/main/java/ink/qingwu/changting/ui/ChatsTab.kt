package ink.qingwu.changting.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.RoomSummary
import ink.qingwu.changting.util.TimeFormat
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatsTab(onOpenRoom: (String) -> Unit) {
    val repo = LocalRepo.current
    val rooms by repo.rooms.collectAsStateWithLifecycle()
    val sync by repo.syncState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val unread = rooms.filter { it.membership == "join" }.sumOf { it.unread }
    var refreshing by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(WeColors.ListBg)) {
        WeTopBar(title = if (unread > 0) "长亭($unread)" else "长亭")

        // 下拉刷新：取消挂着的长轮询，立即向服务器拉一轮增量同步
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                if (refreshing) return@PullToRefreshBox
                scope.launch {
                    refreshing = true
                    val ok = repo.refreshNow()
                    refreshing = false
                    if (!ok) repo.actionMessage.value = "刷新失败：无法连接服务器"
                }
            },
            modifier = Modifier.fillMaxSize().weight(1f)
        ) {
            Column(Modifier.fillMaxSize()) {
                if (sync.error != null) {
                    Banner("连接已断开：${sync.error}（正在自动重试）", WeColors.WarnBg, WeColors.WarnText)
                } else if (!sync.connected) {
                    Box(
                        Modifier.fillMaxWidth().background(Color(0xFFF7F7F7)).padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("正在同步…", color = WeColors.TextSecondary, fontSize = 11.sp)
                    }
                }

                if (rooms.isEmpty()) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        EmptyState(
                            title = "还没有聊天",
                            subtitle = if (sync.connected) "下拉可刷新；去「发现」加入一个公开房间，或让朋友邀请你" else "正在从服务器同步会话…",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(rooms, key = { it.roomId }) { room ->
                            if (room.membership == "invite") {
                                InviteRow(
                                    room = room,
                                    onAccept = {
                                        scope.launch {
                                            repo.acceptInvite(room.roomId).onFailure {
                                                repo.actionMessage.value = "加入失败：${it.message}"
                                            }
                                        }
                                    },
                                    onDecline = { scope.launch { repo.declineInvite(room.roomId) } }
                                )
                            } else {
                                RoomRow(room = room, onClick = { onOpenRoom(room.roomId) })
                            }
                            WeDivider(indent = 80.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomRow(room: RoomSummary, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(WeColors.ListBg)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WeAvatar(url = room.avatarUrl, name = room.name.ifBlank { "聊天" }, size = 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = room.name.ifBlank { "聊天" },
                    fontSize = 16.sp,
                    color = WeColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(TimeFormat.listTime(room.lastTs), fontSize = 11.sp, color = WeColors.TextHint)
            }
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val preview = room.lastBody.ifBlank { if (room.encrypted) "[加密消息]" else " " }
                Text(
                    text = preview,
                    fontSize = 13.sp,
                    color = WeColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (room.unread > 0) {
                    Spacer(Modifier.width(8.dp))
                    UnreadBadge(room.unread)
                } else if (room.highlight > 0) {
                    Spacer(Modifier.width(8.dp))
                    RedDot()
                }
            }
        }
    }
}

@Composable
private fun InviteRow(room: RoomSummary, onAccept: () -> Unit, onDecline: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(WeColors.ListBg)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WeAvatar(url = room.avatarUrl, name = room.name.ifBlank { "新聊天" }, size = 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = room.name.ifBlank { "新聊天" },
                fontSize = 16.sp,
                color = WeColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Text("邀请你加入群聊", fontSize = 12.sp, color = WeColors.TextSecondary)
            Spacer(Modifier.height(8.dp))
            Row {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xFFF2F3F5))
                        .clickable(onClick = onDecline)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("拒绝", fontSize = 13.sp, color = WeColors.TextSecondary)
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(WeColors.Green)
                        .clickable(onClick = onAccept)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("接受", fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
