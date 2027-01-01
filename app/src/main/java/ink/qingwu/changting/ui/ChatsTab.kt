package ink.qingwu.changting.ui

import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.list.MochiListRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
fun ChatsTab(onOpenRoom: (String) -> Unit, onAction: (String) -> Unit, contentPadding: PaddingValues) {
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    fun toggleSearch() { query = ""; searching = !searching }
    BackHandler(searching) { toggleSearch() }
    val repo = LocalRepo.current
    val allRooms by repo.rooms.collectAsStateWithLifecycle()
    val rooms = remember(allRooms, query) { allRooms.filter {
        !it.hidden && (query.isBlank() || it.name.contains(query.trim(), true) ||
            it.roomId.contains(query.trim(), true) || it.alias?.contains(query.trim(), true) == true)
    } }
    var deleting by remember { mutableStateOf<RoomSummary?>(null) }
    deleting?.let { room ->
        AppDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除该聊天？") },
            text = { Text("将清除「${room.name}」的本机聊天记录并从列表移除。你仍在房间中，服务器上的消息会保留。") },
            confirmButton = { AppTextButton(onClick = {
                deleting = null
                repo.hideRoom(room.roomId, clearHistory = true)
            }) { Text("删除", color = WeColors.ErrorText) } },
            dismissButton = { AppTextButton(onClick = { deleting = null }) { Text("取消") } },
            containerColor = WeColors.ListBg
        )
    }
    val sync by repo.syncState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val unread = rooms.filter { it.membership == "join" }.sumOf { it.unread }
    var refreshing by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(WeColors.ListBg)) {
        WeTopBar(wideActions = true, title = if (unread > 0) "长亭（$unread）" else "长亭") {
            SearchToggle(searching, ::toggleSearch)
            RoomActionsMenu(onAction)
        }
        if (searching) SearchField(query, "搜索群聊、会话或房间 ID") { query = it }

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
                        Modifier.fillMaxWidth().background(WeColors.InputBg).padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("正在同步…", color = WeColors.TextSecondary, fontSize = 12.sp)
                    }
                }

                if (rooms.isEmpty() && query.isNotBlank()) {
                    EmptyState("未找到会话", "请更换搜索关键词", Modifier.fillMaxSize())
                } else if (rooms.isEmpty()) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        EmptyState(
                            title = "还没有聊天",
                            subtitle = if (sync.connected) "点右上角的加号创建或加入房间" else "正在从服务器同步会话…",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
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
                                    onDecline = {
                                        scope.launch {
                                            repo.declineInvite(room.roomId).onFailure {
                                                repo.actionMessage.value = "拒绝邀请失败：${it.message}"
                                            }
                                        }
                                    }
                                )
                            } else {
                                RoomRow(room, { onOpenRoom(room.roomId) }, { deleting = room })
                            }
                            WeDivider(indent = 76.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomRow(room: RoomSummary, onClick: () -> Unit, onDelete: () -> Unit) {
    var expanded by remember(room.roomId) { mutableStateOf(false) }
    Box {
        if (useMochi) {
            MochiListRow(
                title = room.name.ifBlank { "聊天" },
                subtitle = room.lastBody.ifBlank { if (room.encrypted) "[加密消息]" else "暂无消息" },
                leading = { WeAvatar(room.avatarUrl, room.name, 48.dp) }, leadingStyle = MochiListLeadingStyle.Tile, leadingSize = 48.dp,
                trailing = {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(TimeFormat.listTime(room.lastTs), fontSize = 12.sp, color = WeColors.TextHint)
                        if (room.unread > 0) UnreadBadge(room.unread) else if (room.highlight > 0) RedDot()
                    }
                },
                modifier = Modifier.fillMaxWidth()
                    .background(if (room.pinned || expanded) WeColors.InputBg else WeColors.ListBg)
                    .combinedClickable(onClick = onClick, onLongClickLabel = "聊天操作", onLongClick = { expanded = true })
            )
        } else Row(
            Modifier
                .fillMaxWidth()
                .background(if (room.pinned || expanded) WeColors.InputBg else WeColors.ListBg)
                .combinedClickable(onClick = onClick, onLongClickLabel = "聊天操作", onLongClick = { expanded = true })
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
                    Text(TimeFormat.listTime(room.lastTs), fontSize = 12.sp, color = WeColors.TextHint)
                }
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val preview = room.lastBody.ifBlank { if (room.encrypted) "[加密消息]" else "暂无消息" }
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
        ChatActionsMenu(room, expanded, { expanded = false }, onDelete)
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
            if (useMochi) {
                Row {
                    MochiButton(onDecline, style = MochiButtonStyle.Tonal) { Text("拒绝", color = WeColors.Action) }
                    Spacer(Modifier.width(8.dp))
                    MochiButton(onAccept) { Text("接受", color = Color.White) }
                }
            } else Row {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(WeColors.InputBg)
                        .clickable(onClick = onDecline)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("拒绝", fontSize = 13.sp, color = WeColors.TextSecondary)
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(WeColors.Action)
                        .clickable(onClick = onAccept)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("接受", fontSize = 13.sp, color = Color.White, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
