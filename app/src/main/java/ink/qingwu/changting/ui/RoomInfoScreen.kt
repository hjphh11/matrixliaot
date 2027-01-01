package ink.qingwu.changting.ui

import ink.qingwu.changting.data.RoomAccess
import ink.qingwu.changting.data.Member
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun RoomInfoScreen(roomId: String, onBack: () -> Unit, onLeft: () -> Unit) {
    val repo = LocalRepo.current
    val session by repo.session.collectAsStateWithLifecycle()
    val rooms by repo.rooms.collectAsStateWithLifecycle()
    val membersMap by repo.roomMembers.collectAsStateWithLifecycle()
    val room = rooms.firstOrNull { it.roomId == roomId }
    val members = membersMap[roomId].orEmpty()
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    val isGroup = room?.isDirect == false

    var attempt by remember { mutableIntStateOf(0) }
    var rights by remember(roomId) { mutableStateOf<RoomAccess?>(null) }
    var target by remember(roomId) { mutableStateOf<Member?>(null) }
    var changing by remember { mutableStateOf(false) }
    var accessError by remember(roomId) { mutableStateOf<String?>(null) }
    val self = session?.userId.orEmpty()
    LaunchedEffect(roomId, isGroup, attempt) {
        if (isGroup) {
            accessError = null
            rights = runCatching { repo.access(roomId) }.onFailure { accessError = "无法读取房间权限" }.getOrNull()
        }
    }
    target?.let { person ->
        val enable = (rights?.level(person.userId) ?: 0) < 50
        val action = if (enable) "设为管理员" else "取消管理员"
        AlertDialog(onDismissRequest = { if (!changing) target = null }, title = { Text(action) },
            text = { Text("${person.displayName}（${person.userId}）\n" +
                if (enable) "将授予 50 级权限，具体操作由房间规则决定。" else "将恢复房间默认权限。") },
            confirmButton = { TextButton(enabled = !changing, onClick = {
                changing = true
                scope.launch {
                    try {
                        repo.setAdmin(roomId, person.userId, enable)
                        attempt++
                    } catch (e: Exception) { accessError = e.message ?: "权限修改失败" }
                    finally { target = null; changing = false }
                }
            }) { Text("确认") } },
            dismissButton = { TextButton({ target = null }, enabled = !changing) { Text("取消") } })
    }
    var loading by remember { mutableStateOf(true) }
    var memberError by remember { mutableStateOf<String?>(null) }
    var leaveError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(roomId, attempt) {
        loading = true
        memberError = null
        repo.loadRoomMembers(roomId).onFailure { memberError = "无法加载成员，请检查网络连接" }
        loading = false
    }
    var running by remember(roomId) { mutableStateOf(false) }
    var complete by remember(roomId) { mutableStateOf(false) }
    var status by remember(roomId) { mutableStateOf<String?>(null) }
    LaunchedEffect(roomId, running) {
        if (!running) {
            complete = !repo.hasOlderMessages(roomId)
            return@LaunchedEffect
        }
        try {
            status = "正在获取历史消息…"
            repo.backfillRoom(roomId) { pages -> status = "已保存 $pages 页，正在继续…" }
            complete = true
            status = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = e.message ?: "读取失败，可继续加载"
        } finally {
            running = false
        }
    }
    BackHandler { onBack() }

    Column(Modifier.fillMaxSize().background(WeColors.ChatBg)) {
        WeTopBar(title = "聊天信息", onBack = onBack)
        leaveError?.let { Banner(it, WeColors.ErrorBg, WeColors.ErrorText) }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.fillMaxWidth().background(Color.White).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (room != null && session != null && rights?.allowed(self, "m.room.avatar") == true)
                            EditableAvatar(requireNotNull(session), room)
                        else WeAvatar(url = room?.avatarUrl, name = room?.name?.ifBlank { "聊天" } ?: "聊天", size = 52.dp, corner = 8.dp)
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
                        if (room != null && rights?.allowed(self, "m.room.name") == true) RenameButton(room.name, roomId)
                    }
                    val topic = room?.topic
                    if (!topic.isNullOrBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text("群公告：$topic", fontSize = 13.sp, color = WeColors.TextSecondary, lineHeight = 19.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer {
                        Text("房间 ID：$roomId", fontSize = 12.sp, color = WeColors.TextHint)
                    }
                    if (room?.encrypted == true) {
                        Spacer(Modifier.height(6.dp))
                        Text("已开启端到端加密（当前版本暂不支持解密）", fontSize = 12.sp, color = WeColors.WarnText)
                    }
                }
            }
            item {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("聊天记录", fontSize = 15.sp, color = WeColors.TextPrimary)
                        Text(
                            when {
                                complete -> "已保存服务器可提供的全部历史消息"
                                status != null -> status.orEmpty()
                                else -> "分批保存到本机，离开此页会暂停"
                            }, fontSize = 12.sp, color = WeColors.TextSecondary
                        )
                    }
                    if (!complete) {
                        TextButton(onClick = {
                            if (running) status = "已暂停，已保存的消息会保留"
                            running = !running
                        }) { Text(if (running) "暂停" else if (status == null) "加载全部" else "继续") }
                    }
                }
            }
            if (accessError != null) item {
                TextButton({ attempt++ }) { Text("${accessError} · 重试", color = WeColors.ErrorText) }
            }
            item { SectionHeader(if (members.isEmpty()) "成员" else "成员（${members.size}）") }
            items(members, key = { it.userId }) { m ->
                Column(Modifier.fillMaxWidth().background(Color.White)) {
                    val displayName = m.displayName.ifBlank { mxidLocalpart(m.userId) }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WeAvatar(url = if (m.userId == session?.userId) session?.avatarUrl ?: m.avatarUrl else m.avatarUrl, name = displayName, size = 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(displayName, fontSize = 15.sp, color = WeColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(m.userId, fontSize = 12.sp, color = WeColors.TextHint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        rights?.let { access ->
                            if (access.manage(self, m.userId)) {
                                TextButton({ target = m }) { Text(access.role(m.userId) + " · 管理") }
                            } else Text(access.role(m.userId), fontSize = 12.sp,
                                color = if (access.role(m.userId) == "成员") WeColors.TextHint else WeColors.Action)
                        }
                    }
                    WeDivider(68.dp)
                }
            }
            if (members.isEmpty() || memberError != null) {
                item {
                    Column(Modifier.fillMaxWidth().background(Color.White).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(memberError ?: if (loading) "正在加载成员…" else "暂无成员", fontSize = 14.sp, color = WeColors.TextSecondary)
                        if (memberError != null) {
                            TextButton(onClick = { attempt++ }) { Text("重新加载") }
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
                        if (r.isSuccess) onLeft() else leaveError = "退出失败：${r.exceptionOrNull()?.message}"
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
