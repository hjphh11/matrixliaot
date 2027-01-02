package ink.qingwu.changting.ui

import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.list.MochiListButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListLeadingStyle
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.mxidLocalpart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun RoomInfoScreen(roomId: String, onBack: () -> Unit, onLeft: () -> Unit, locate: (String) -> Unit) {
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
        if (room != null) {
            accessError = null
            rights = runCatching { repo.access(roomId) }.onFailure { accessError = "无法读取房间权限" }.getOrNull()
        }
    }
    target?.let { person ->
        val enable = (rights?.level(person.userId) ?: 0) < 50
        val action = if (enable) "设为管理员" else "取消管理员"
        AppDialog(onDismissRequest = { if (!changing) target = null }, title = { Text(action) },
            text = { Text("${person.displayName}（${person.userId}）\n" +
                if (enable) "将授予 50 级权限，具体操作由房间规则决定。" else "将恢复房间默认权限。") },
            confirmButton = { AppTextButton(enabled = !changing, onClick = {
                changing = true
                scope.launch {
                    try {
                        repo.setAdmin(roomId, person.userId, enable)
                        attempt++
                    } catch (e: Exception) { accessError = e.message ?: "权限修改失败" }
                    finally { target = null; changing = false }
                }
            }) { Text("确认") } },
            dismissButton = { AppTextButton({ target = null }, enabled = !changing) { Text("取消") } })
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
    var inviting by remember(roomId) { mutableStateOf(false) }
    if (inviting) InviteMembers(roomId, rights) { inviting = false; attempt++ }
    var searchMembers by remember { mutableStateOf(false) }
    var allMembers by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var searchHistory by remember { mutableStateOf(false) }
    var security by remember { mutableStateOf(false) }
    if (security) EncryptionPage { security = false }
    var encrypt by remember { mutableStateOf(false) }
    var person by remember { mutableStateOf<Member?>(null) }
    fun closeMembers() { searchMembers = false; allMembers = false; query = "" }
    val gesture = backGesture(!allMembers, onBack)
    BackHandler(allMembers, ::closeMembers)
    if (searchHistory) HistorySearch(roomId, { searchHistory = false }) { locate(it.eventId) }
    if (encrypt) AppDialog(onDismissRequest = { if (!changing) encrypt = false },
        title = { Text("启用端到端加密？") },
        text = { Text("普通聊天无需开启。开启后整个房间无法关闭加密，仅保护以后的消息。换机或退出前请备份密钥。") },
        confirmButton = { AppTextButton(enabled = !changing, onClick = {
            changing = true
            scope.launch {
                try { repo.enableEncryption(roomId); security = true }
                catch (e: Exception) { accessError = e.message ?: "开启失败" }
                finally { encrypt = false; changing = false }
            }
        }) { Text("确认开启") } },
        dismissButton = { AppTextButton({ encrypt = false }, enabled = !changing) { Text("取消") } })
    person?.let { m ->
        AppDialog(onDismissRequest = { person = null }, title = { Text(m.displayName.ifBlank { m.userId }) },
            text = { SelectionContainer { Text(m.userId + "\n" + rights?.role(m.userId).orEmpty()) } },
            confirmButton = {
                if (rights?.manage(self, m.userId) == true) AppTextButton({ person = null; target = m }) {
                    Text(if ((rights?.level(m.userId) ?: 0) >= 50) "取消管理员" else "设为管理员")
                }
            }, dismissButton = { AppTextButton({ person = null }) { Text("关闭") } })
    }
    val visible = remember(members, query, rights, allMembers) {
        val filtered = members.filter { it.displayName.contains(query.trim(), true) || it.userId.contains(query.trim(), true) }
            .sortedByDescending { rights?.level(it.userId) ?: 0 }
        if (allMembers) filtered else filtered.take(15)
    }

    Column(Modifier.fillMaxSize().then(gesture).background(WeColors.ChatBg)) {
        WeTopBar(title = (if (allMembers) "群成员" else "聊天信息") + "（${members.size.coerceAtLeast(room?.memberCount ?: 0)}）",
            onBack = { if (allMembers) closeMembers() else onBack() }) {
            SearchToggle(searchMembers) {
                if (searchMembers) closeMembers() else { allMembers = true; searchMembers = true }
            }
        }
        if (searchMembers) SearchField(query, "搜索成员昵称或 Matrix ID") { query = it }
        leaveError?.let { Banner(it, WeColors.ErrorBg, WeColors.ErrorText) }
        val available = LocalConfiguration.current.screenWidthDp - if (useMochi) 48 else 16
        val columns = (available / 54).coerceIn(2, 5)
        val tile = (available / columns - 12).coerceIn(42, 56).dp
        val showInvite = !allMembers && isGroup && room?.membership == "join" &&
            rights?.canInvite(self) == true && (!loading || visible.isNotEmpty())
        val mochi = useMochi
        LazyColumn(Modifier.fillMaxSize().navigationBarsPadding().imePadding(), contentPadding = PaddingValues(vertical = 12.dp),
            state = androidx.compose.runtime.key(allMembers) { androidx.compose.foundation.lazy.rememberLazyListState() }) {
            if (accessError != null) item {
                AppTextButton({ attempt++ }) { Text("${accessError} · 重试", color = WeColors.ErrorText) }
            }
            if (loading && members.isEmpty()) item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { AppSpinner() }
            }
            if (memberError != null) item { AppTextButton({ attempt++ }) { Text("成员加载失败，点击重试") } }
            if (visible.isEmpty() && query.isNotBlank()) item {
                EmptyState("未找到成员", null, Modifier.fillParentMaxHeight())
            }
            if (mochi && allMembers) {
                items(visible, key = { it.userId }) { m ->
                    val name = m.displayName.ifBlank { mxidLocalpart(m.userId) }
                    MochiListRow(name, subtitle = m.userId, onClick = { person = m },
                        value = rights?.role(m.userId)?.takeUnless { it == "成员" },
                        leading = {
                            WeAvatar(if (m.userId == self) session?.avatarUrl ?: m.avatarUrl else m.avatarUrl, name, 44.dp)
                        }, leadingStyle = MochiListLeadingStyle.Tile, leadingSize = 44.dp,
                        modifier = Modifier.background(WeColors.ListBg))
                    WeDivider(72.dp)
                }
                return@LazyColumn
            }
            val cellCount = visible.size + if (showInvite) 1 else 0
            items((cellCount + columns - 1) / columns) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = if (mochi) 16.dp else 0.dp)
                    .then(if (mochi && row == 0)
                        Modifier.clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    else Modifier)
                    .background(WeColors.ListBg).padding(horizontal = 8.dp)
                    .padding(top = if (row == 0) 16.dp else 8.dp, bottom = 8.dp)) {
                    repeat(columns) { column ->
                        val index = row * columns + column
                        val m = visible.getOrNull(index)
                        when {
                            m != null -> {
                                val name = m.displayName.ifBlank { mxidLocalpart(m.userId) }
                                Column(Modifier.weight(1f).clickable { person = m }.padding(horizontal = 3.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally) {
                                    WeAvatar(if (m.userId == self) session?.avatarUrl ?: m.avatarUrl else m.avatarUrl,
                                        name, tile, corner = 10.dp, square = true)
                                    Spacer(Modifier.height(5.dp))
                                    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                                        color = WeColors.TextSecondary, textAlign = TextAlign.Center)
                                    if (allMembers) rights?.role(m.userId)?.takeUnless { it == "成员" }?.let {
                                        Text(it, color = WeColors.Action, fontSize = 11.sp)
                                    }
                                }
                            }
                            index == visible.size && showInvite -> Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                                val color = WeColors.TextSecondary
                                Canvas(Modifier.size(tile).clip(RoundedCornerShape(10.dp))
                                    .clickable(role = Role.Button, onClickLabel = "邀请成员") { inviting = true }) {
                                    val stroke = 1.4.dp.toPx()
                                    val half = size.width * .20f
                                    drawRoundRect(color, Offset(stroke / 2, stroke / 2),
                                        Size(size.width - stroke, size.height - stroke), CornerRadius(10.dp.toPx()),
                                        style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
                                    for (delta in listOf(Offset(half, 0f), Offset(0f, half)))
                                        drawLine(color, center - delta, center + delta, 2.dp.toPx(), StrokeCap.Round)
                                }
                            }
                            else -> Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            if (allMembers) return@LazyColumn
            item {
                if (useMochi) MochiListRow(
                    title = "查看全部成员与搜索", chevron = true,
                    onClick = { allMembers = true; searchMembers = true },
                    modifier = Modifier.padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)).background(WeColors.ListBg)
                ) else AppTextButton({ allMembers = true; searchMembers = true }, Modifier.fillMaxWidth().background(WeColors.ListBg)) {
                    Text("查看全部成员与搜索  ›", color = WeColors.TextSecondary)
                }
                SectionGap()
                SettingsGroup {
                    if (room != null && isGroup) {
                        if (rights?.allowed(self, "m.room.name") == true)
                            EditDetail("群聊名称", room.name) { repo.rename(it, roomId) }
                        else DetailRow("群聊名称", room.name)
                        if (session != null && rights?.allowed(self, "m.room.avatar") == true) EditableAvatar(requireNotNull(session), room)
                        else if (useMochi) MochiListRow("群头像", trailing = { WeAvatar(room.avatarUrl, room.name, 44.dp) })
                        else Row(Modifier.fillMaxWidth().background(WeColors.ListBg).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("群头像", Modifier.weight(1f)); WeAvatar(room.avatarUrl, room.name, 44.dp)
                        }
                        if (rights?.allowed(self, "m.room.topic") == true)
                            EditDetail("群公告", room.topic.orEmpty(), true) { repo.changeTopic(roomId, it) }
                        else DetailRow("群公告", room.topic.orEmpty().ifBlank { "暂无公告" })
                    }
                    SelectionContainer { DetailRow("房间 ID", roomId) }
                }
                SectionGap()
                SettingsGroup {
                    BackgroundRow(roomId, isGroup)
                    DetailRow("查找聊天记录", "") { searchHistory = true }
                    if (room != null) {
                        if (useMochi) MochiListRow("置顶聊天",
                            trailing = { AppSwitch(room.pinned) { repo.setPinned(roomId, it) } })
                        else Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).background(WeColors.ListBg).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("置顶聊天", Modifier.weight(1f))
                            AppSwitch(room.pinned, { repo.setPinned(roomId, it) })
                        }
                        if (room.encrypted) DetailRow("端到端加密", "已开启") { security = true }
                        else if (rights?.allowed(self, "m.room.encryption") == true)
                            DetailRow("端到端加密", "未开启") { encrypt = true }
                        else DetailRow("端到端加密", "未开启")
                    }
                }
            }
            item {
                SectionGap()
                SettingsGroup {
                    if (useMochi) MochiListRow(
                        title = "聊天记录", subtitle = if (complete) "已保存全部可用记录" else status,
                        trailing = if (complete) null else ({
                            AppTextButton({
                                if (running) status = "已暂停"
                                running = !running
                            }) { Text(if (running) "暂停" else if (status == null) "加载全部" else "继续") }
                        })
                    ) else Row(Modifier.fillMaxWidth().background(WeColors.ListBg).padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("聊天记录", fontSize = 15.sp, color = WeColors.TextPrimary)
                            if (complete || status != null) Text(
                                when {
                                    complete -> "已保存服务器可提供的全部历史消息"
                                    else -> status.orEmpty()
                                }, fontSize = 12.sp, color = WeColors.TextSecondary
                            )
                        }
                        if (!complete) {
                            AppTextButton(onClick = {
                                if (running) status = "已暂停，已保存的消息会保留"
                                running = !running
                            }) { Text(if (running) "暂停" else if (status == null) "加载全部" else "继续") }
                        }
                    }
                }
            }
            if (isGroup && room?.membership == "join") {
                item {
                    SectionGap()
                    if (useMochi && !leaving) {
                        MochiListSection(Modifier.padding(horizontal = 16.dp)) {
                            MochiListButton("退出群聊", { confirmLeave = true }, destructive = true, centered = true)
                        }
                    } else Box(
                        Modifier.fillMaxWidth().background(WeColors.ListBg)
                            .clickable(enabled = !leaving) { confirmLeave = true }
                            .padding(vertical = 15.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (leaving) {
                            AppSpinner(Modifier.size(18.dp), color = WeColors.ErrorText, strokeWidth = 2.dp)
                        } else {
                            Text("退出群聊", fontSize = 16.sp, color = WeColors.ErrorText)
                        }
                    }
                }
            }
        }
    }

    if (confirmLeave) {
        AppDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("退出群聊", fontSize = 17.sp, fontWeight = FontWeight.Medium) },
            text = { Text("退出后将不再接收此群聊的消息，本地缓存也会被清除。", fontSize = 14.sp, color = WeColors.TextSecondary) },
            confirmButton = {
                AppTextButton(enabled = !leaving, onClick = {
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
                AppTextButton(onClick = { confirmLeave = false }) { Text("取消", color = WeColors.TextSecondary) }
            },
            containerColor = WeColors.ListBg
        )
    }
}
