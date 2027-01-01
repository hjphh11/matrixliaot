package ink.qingwu.changting.ui

import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.*
import ui.feice.mochi.basic.MochiTextField
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.Contact
import ink.qingwu.changting.data.RoomSummary
import kotlinx.coroutines.launch

@Composable
private fun MenuAction(label: String, icon: ImageVector? = null, action: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, color = Color.White, fontSize = 16.sp) },
        leadingIcon = icon?.let { { Icon(it, null, tint = Color.White, modifier = Modifier.size(21.dp)) } },
        onClick = action
    )
}

@Composable
fun RoomActionsMenu(onAction: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val rooms by LocalRepo.current.rooms.collectAsStateWithLifecycle()
    fun open(target: String) {
        expanded = false
        onAction(target)
    }
    if (useMochi) {
        val options = buildList {
            add(Triple("创建房间", Icons.Outlined.GroupAdd, "create"))
            add(Triple("加入聊天", Icons.Outlined.AddComment, "join"))
            add(Triple("公开房间", Icons.Outlined.Explore, "directory"))
            if (rooms.any { it.hidden }) add(Triple("隐藏的聊天", Icons.Outlined.VisibilityOff, "hidden"))
        }
        MochiBarIconDropdown(
            expanded = expanded, onExpandedChange = { expanded = it },
            items = options.map { (label, icon, _) ->
                MochiItem(label, icon = { tint -> Icon(icon, null, tint = tint) })
            }.toImmutableList(), onItemClick = { open(options[it].third) }
        ) { Icon(Icons.Outlined.Add, "更多操作", tint = WeColors.TextPrimary) }
        return
    }
    Box {
        AppIconButton(onClick = { expanded = true }) {
            Icon(Icons.Outlined.Add, "更多操作", Modifier.size(28.dp), tint = WeColors.TextPrimary)
        }
        DropdownMenu(expanded, { expanded = false }, modifier = Modifier.width(172.dp),
            shape = RoundedCornerShape(8.dp), containerColor = Color(0xFF2B2B2B)) {
            MenuAction("创建房间", Icons.Outlined.GroupAdd) { open("create") }
            MenuAction("加入聊天", Icons.Outlined.AddComment) { open("join") }
            MenuAction("公开房间", Icons.Outlined.Explore) { open("directory") }
            if (rooms.any { it.hidden }) {
                MenuAction("隐藏的聊天", Icons.Outlined.VisibilityOff) { open("hidden") }
            }
        }
    }
}

@Composable
fun ChatActionsMenu(room: RoomSummary, expanded: Boolean, dismiss: () -> Unit, onDelete: () -> Unit) {
    val repo = LocalRepo.current
    val unread = room.unread > 0 || room.highlight > 0
    val id = room.roomId
    if (useMochi) {
        if (expanded) MochiConfirmationDialog(
            visible = true, onDismissRequest = dismiss, title = room.name,
            actions = persistentListOf(
                MochiDialogAction(if (unread) "标为已读" else "标为未读") {
                    if (unread) repo.markRoomRead(id) else repo.markRoomUnread(id)
                },
                MochiDialogAction(if (room.pinned) "取消置顶" else "置顶该聊天") { repo.setPinned(id, !room.pinned) },
                MochiDialogAction("不显示该聊天") {
                    repo.hideRoom(id)
                    repo.actionMessage.value = "已隐藏，可从右上角加号找回"
                },
                MochiDialogAction("删除该聊天", MochiDialogActionRole.Destructive, onClick = onDelete),
                MochiDialogAction("取消", MochiDialogActionRole.Cancel)
            )
        )
        return
    }
    DropdownMenu(expanded, dismiss, modifier = Modifier.width(158.dp),
        offset = DpOffset(68.dp, (-12).dp), shape = RoundedCornerShape(6.dp),
        containerColor = Color(0xFF2B2B2B)) {
        MenuAction(if (unread) "标为已读" else "标为未读") {
            dismiss()
            if (unread) repo.markRoomRead(id) else repo.markRoomUnread(id)
        }
        MenuAction(if (room.pinned) "取消置顶" else "置顶该聊天") {
            dismiss()
            repo.setPinned(id, !room.pinned)
        }
        MenuAction("不显示该聊天") {
            dismiss()
            repo.hideRoom(id)
            repo.actionMessage.value = "已隐藏，可从右上角加号找回"
        }
        MenuAction("删除该聊天") {
            dismiss()
            onDelete()
        }
    }
}

@Composable
fun RoomActionScreen(target: String, back: () -> Unit, open: (String) -> Unit) {
    BackHandler(onBack = back)
    when (target) {
        "create" -> CreateRoomScreen(back, open)
        "hidden" -> {
            val rooms by LocalRepo.current.rooms.collectAsStateWithLifecycle()
            Column(Modifier.fillMaxSize().background(WeColors.ChatBg).navigationBarsPadding()) {
                WeTopBar("隐藏的聊天", onBack = back)
                Text("打开聊天或收到新消息后，聊天会重新显示在消息列表。", Modifier.padding(16.dp),
                    color = WeColors.TextSecondary, fontSize = 13.sp)
                LazyColumn {
                    items(rooms.filter { it.hidden }, key = { it.roomId }) { room ->
                        Row(Modifier.fillMaxWidth().background(WeColors.ListBg).clickable { open(room.roomId) }.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            WeAvatar(room.avatarUrl, room.name, 40.dp)
                            Text(room.name, Modifier.padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        WeDivider(68.dp)
                    }
                }
            }
        }
        else -> DiscoverTab(target == "directory", back, open)
    }
}

@Composable
private fun CreateRoomScreen(back: () -> Unit, open: (String) -> Unit) {
    val repo = LocalRepo.current
    val contacts by repo.contacts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val session by repo.session.collectAsStateWithLifecycle()
    val self = session?.userId
    val search = query.trim()
    val candidates = remember(contacts, search, selected, self) {
        val known = contacts.map { it.userId }.toSet()
        val extra = (selected + search).distinct().filter {
            it !in known && it != self && it.matches(Regex("@[^\\s:]+:[^\\s]+"))
        }.map { Contact(it, it.substringBefore(':').drop(1)) }
        (contacts + extra).filter {
            it.userId != self && (it.displayName.contains(search, true) || it.userId.contains(search, true))
        }
    }
    BackHandler(enabled = busy) {}
    Column(Modifier.fillMaxSize().background(WeColors.ChatBg).navigationBarsPadding().imePadding()) {
        WeTopBar("创建房间", onBack = { if (!busy) back() }) {
            AppTextButton(enabled = name.isNotBlank() && !busy, onClick = {
                busy = true
                error = null
                scope.launch {
                    repo.createGroup(name, selected).onSuccess {
                        name = ""
                        query = ""
                        selected = emptyList()
                        open(it)
                    }.onFailure {
                        error = it.message ?: "创建失败，请稍后重试"
                        busy = false
                    }
                }
            }) { Text(if (busy) "创建中" else "创建", fontWeight = FontWeight.Medium) }
        }
        Column(Modifier.background(WeColors.ListBg).padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (useMochi) MochiTextField(name, { name = it; error = null }, Modifier.fillMaxWidth(),
                placeholder = "房间名称", enabled = !busy)
            else OutlinedTextField(name, { name = it; error = null }, singleLine = true, enabled = !busy,
                modifier = Modifier.fillMaxWidth(), label = { Text("房间名称") })
            Text("仅受邀成员可加入，也可以暂不邀请。", Modifier.padding(top = 8.dp),
                fontSize = 13.sp, color = WeColors.TextSecondary)
            error?.let { Text(it, color = WeColors.ErrorText, fontSize = 14.sp) }
        }
        Text("邀请成员（已选 ${selected.size} 人）", Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            fontSize = 14.sp, color = WeColors.TextSecondary)
        if (useMochi) MochiTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = "搜索联系人或输入完整 Matrix ID", enabled = !busy, leading = { Icon(Icons.Outlined.Search, null) })
        else OutlinedTextField(query, { query = it }, singleLine = true, enabled = !busy,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp),
            placeholder = { Text("搜索联系人或输入完整 Matrix ID", fontSize = 14.sp) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) AppIconButton({ query = "" }) { Icon(Icons.Outlined.Close, "清空搜索") } },
            colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = WeColors.ListBg,
                focusedContainerColor = WeColors.ListBg, unfocusedBorderColor = Color.Transparent))
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (candidates.isEmpty()) item {
                EmptyState("没有匹配的联系人", "可输入 @用户名:服务器 再勾选邀请", Modifier.fillMaxWidth().padding(20.dp))
            }
            items(candidates, key = { it.userId }) { person ->
                val checked = person.userId in selected
                Row(Modifier.fillMaxWidth().background(WeColors.ListBg)
                    .toggleable(checked, enabled = !busy, role = Role.Checkbox) { add ->
                        selected = if (add) selected + person.userId else selected - person.userId
                        error = null
                    }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    WeAvatar(person.avatarUrl, person.displayName, 40.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(person.displayName, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(person.userId, color = WeColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    AppCheckbox(checked, onCheckedChange = null)
                }
                WeDivider(68.dp)
            }
        }
    }
}
