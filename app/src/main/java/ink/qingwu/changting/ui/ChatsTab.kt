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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.compositeOver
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

    Column(Modifier.fillMaxSize().background(WeColors.ListBg)) {
        WeTopBar(wideActions = true, title = if (unread > 0) "长亭（$unread）" else "长亭") {
            SearchToggle(searching, ::toggleSearch)
            RoomActionsMenu(onAction)
        }
        if (searching) SearchField(query, "搜索群聊、会话或房间 ID") { query = it }

        if (sync.error != null) {
            Banner("连接已断开，正在重试", WeColors.WarnBg, WeColors.WarnText)
        } else if (!sync.connected) {
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                AppSpinner()
            }
        }
        AppRefreshList(Modifier.fillMaxWidth().weight(1f), contentPadding, pullFromTop = true, onRefresh = {
            repo.actionMessage.value = if (repo.refreshNow()) "消息已更新" else "刷新失败，请检查网络后下拉重试"
        }) {
            if (rooms.isEmpty()) item {
                EmptyState(if (query.isBlank()) "还没有聊天" else "未找到会话", null, Modifier.fillParentMaxHeight())
            }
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

@Composable
private fun RoomRow(room: RoomSummary, onClick: () -> Unit, onDelete: () -> Unit) {
    var expanded by remember(room.roomId) { mutableStateOf(false) }
    val pinColor = if (useMochi) {
        if (LocalDark.current) Color(0xFF76B9FF) else Color(0xFF1962AF)
    } else WeColors.Action
    val background = when {
        expanded -> WeColors.InputBg
        room.pinned -> WeColors.Action.copy(alpha = if (LocalDark.current) .16f else .075f)
            .compositeOver(WeColors.ListBg)
        else -> WeColors.ListBg
    }
    Box {
        if (useMochi && !room.pinned) {
            MochiListRow(
                title = room.name.ifBlank { "聊天" },
                subtitle = (if (room.mentioned) "[有人@我] " else "") + room.lastBody.ifBlank { if (room.encrypted) "[加密消息]" else "暂无消息" },
                leading = { WeAvatar(room.avatarUrl, room.name, 48.dp) }, leadingStyle = MochiListLeadingStyle.Tile, leadingSize = 48.dp,
                trailing = {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(TimeFormat.listTime(room.lastTs), fontSize = 12.sp, color = WeColors.TextHint, maxLines = 1)
                        Box(Modifier.height(20.dp), contentAlignment = Alignment.CenterEnd) {
                            if (room.unread > 0) UnreadBadge(room.unread) else if (room.highlight > 0) RedDot()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
                    .background(background)
                    .combinedClickable(onClick = onClick, onLongClickLabel = "聊天操作", onLongClick = { expanded = true })
            )
        } else Row(
            Modifier
                .fillMaxWidth()
                .background(background)
                .combinedClickable(onClick = onClick, onLongClickLabel = "聊天操作", onLongClick = { expanded = true })
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            WeAvatar(url = room.avatarUrl, name = room.name.ifBlank { "聊天" }, size = 48.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = room.name.ifBlank { "聊天" },
                            fontSize = if (useMochi) 17.sp else 16.sp,
                            fontWeight = if (room.pinned) FontWeight.SemiBold else FontWeight.Normal,
                            color = WeColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (room.pinned) {
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Filled.PushPin, "已置顶", Modifier.size(16.dp).rotate(30f), tint = pinColor)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(TimeFormat.listTime(room.lastTs), fontSize = 12.sp, color = WeColors.TextHint, maxLines = 1)
                }
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val preview = (if (room.mentioned) "[有人@我] " else "") + room.lastBody.ifBlank { if (room.encrypted) "[加密消息]" else "暂无消息" }
                    Text(
                        text = preview,
                        fontSize = if (room.pinned) 14.sp else 13.sp,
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
