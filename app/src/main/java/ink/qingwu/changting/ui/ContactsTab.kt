package ink.qingwu.changting.ui

import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import androidx.compose.runtime.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.Contact
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsTab(onOpenRoom: (String) -> Unit, onAction: (String) -> Unit, contentPadding: PaddingValues) {
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    fun toggleSearch() { query = ""; searching = !searching }
    BackHandler(searching) { toggleSearch() }
    val repo = LocalRepo.current
    val all by repo.contacts.collectAsStateWithLifecycle()
    val contacts = remember(all, query) { all.filter {
        it.displayName.contains(query.trim(), true) || it.userId.contains(query.trim(), true)
    } }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Contact?>(null) }
    var showSetup by remember { mutableStateOf(false) }
    if (showSetup) EncryptionPage { showSetup = false }
    selected?.takeUnless { showSetup }?.let { person ->
        var state by remember(person.userId) { mutableStateOf("查询中") }
        var problem by remember(person.userId) { mutableStateOf<String?>(null) }
        var own by remember(person.userId) { mutableStateOf("查询中") }
        LaunchedEffect(person.userId) {
            own = runCatching { repo.identity(checkNotNull(repo.session.value).userId) }.getOrDefault("查询失败")
            state = runCatching { repo.identity(person.userId) }.getOrDefault("查询失败")
        }
        AppDialog({ selected = null }, title = { Text(person.displayName) }, text = {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                Text(person.userId)
                Text("对方身份 · $state", color = WeColors.TextSecondary)
                if (own in listOf("未设置", "未验证") || problem != null) {
                    Text(if (own == "未设置") "首次验证联系人前，请先设置自己的身份。" else "请先确认本机身份并同步签名密钥。")
                    AppTextButton({ showSetup = true }) { Text("打开聊天安全") }
                }
                if (state == "未设置") Text("请对方先在「安全与隐私」中设置跨设备身份。")
                if (state == "查询失败") Text("请检查网络后重新打开。")
                problem?.let { Text(it, color = WeColors.ErrorText) }
            }
        }, dismissButton = { AppTextButton({ selected = null }) { Text("关闭") } },
            confirmButton = { AppTextButton(enabled = busy == null && own == "已验证" && state in listOf("未验证", "已验证"), onClick = {
                busy = person.userId
                scope.launch {
                    try { repo.verifyContact(person.userId); selected = null }
                    catch (e: Exception) { problem = if (e is IllegalStateException) e.message else "暂时无法发起验证" }
                    finally { busy = null }
                }
            }) { Text("验证身份") } })
    }
    var refreshing by remember { mutableStateOf(false) }

    var adding by remember { mutableStateOf(false) }
    var groups by remember { mutableStateOf(false) }
    val rooms by repo.rooms.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val sections by produceState<Map<String, List<Contact>>>(emptyMap(), contacts) {
        value = withContext(Dispatchers.Default) {
            val translit = android.icu.text.Transliterator.getInstance("Han-Latin; Latin-ASCII; Upper")
            contacts.map { translit.transliterate(it.displayName.trim()) to it }
                .sortedBy { it.first }.groupBy({ it.first.firstOrNull()?.takeIf { c -> c in 'A'..'Z' }?.toString() ?: "#" },
                    { it.second }).toSortedMap(compareBy { if (it == "#") "~" else it })
        }
    }
    LaunchedEffect(query, groups) { list.scrollToItem(0) }
    BackHandler(groups) { groups = false }
    if (adding) {
        var id by remember { mutableStateOf("") }
        var issue by remember { mutableStateOf<String?>(null) }
        AppDialog({ adding = false }, title = { Text("添加联系人") }, text = {
            Column {
                OutlinedTextField(id, { id = it }, singleLine = true, label = { Text("@用户名:服务器") })
                Text(issue ?: "通过 Matrix ID 发起私聊", color = WeColors.TextSecondary)
            }
        }, dismissButton = { AppTextButton({ adding = false }) { Text("取消") } },
            confirmButton = { AppTextButton({
                busy = id.trim()
                scope.launch {
                    repo.openDirect(id.trim()).onSuccess { adding = false; onOpenRoom(it) }
                        .onFailure { issue = it.message ?: "发起私聊失败" }
                    busy = null
                }
            }, enabled = busy == null && Regex("@[^: ]+:[^ ]+").matches(id.trim())) { Text("发起私聊") } })
    }
    Column(Modifier.fillMaxSize().background(WeColors.ListBg)) {
        WeTopBar(title = if (groups) "群聊" else "通讯录", onBack = if (groups) ({ groups = false }) else null) {
            SearchToggle(searching, ::toggleSearch)
            AppIconButton({ adding = true }) { Icon(Icons.Outlined.PersonAdd, "添加联系人") }
        }
        if (searching) SearchField(query, "搜索姓名或 Matrix ID") { query = it }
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
        val offsets = remember(sections, searching) {
            var offset = if (searching) 0 else 1
            sections.mapValues { (_, entries) -> offset.also { offset += entries.size + 1 } }
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = contentPadding) {
            if (groups) {
                val joined = rooms.filter { !it.isDirect && !it.hidden && it.membership == "join" &&
                    it.name.contains(query.trim(), true) }
                items(joined, key = { it.roomId }) { room ->
                    SettingsLink(Icons.Outlined.Group, room.name, "") { onOpenRoom(room.roomId) }
                }
                if (joined.isEmpty()) item { SectionHeader("暂无匹配的群聊") }
                item { SettingsLink(Icons.Outlined.GroupAdd, "创建房间", "") { onAction("create") } }
                return@LazyColumn
            }
            if (!searching) item {
                Column(Modifier.padding(end = 26.dp)) {
                    SettingsLink(Icons.Outlined.Group, "群聊", "") { groups = true }
                    SettingsLink(Icons.Outlined.GroupAdd, "创建房间", "") { onAction("create") }
                    SettingsLink(Icons.Outlined.Explore, "公开房间", "") { onAction("directory") }
                }
            }
            if (contacts.isEmpty()) {
                item {
                    EmptyState(if (query.isBlank()) "暂无联系人" else "没有匹配的联系人", null, Modifier.fillParentMaxHeight(0.8f))
                }
            }
            sections.forEach { (letter, entries) ->
            item { SectionHeader(letter) }
            items(entries, key = { it.userId }) { c ->
                ContactRow(
                    c = c,
                    verify = { selected = c },
                    busy = busy == c.userId,
                    enabled = busy == null,
                    onClick = {
                        busy = c.userId
                        scope.launch {
                            val res = repo.openDirect(c.userId)
                            busy = null
                            res.onSuccess { onOpenRoom(it) }.onFailure {
                                repo.actionMessage.value = "无法发起私聊：${it.message}"
                            }
                        }
                    }
                )
                WeDivider(indent = 72.dp)
            }
            }
            item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("${contacts.size} 位联系人", color = WeColors.TextSecondary)
            } }
        }
        if (!groups && offsets.isNotEmpty()) {
            val alphabet = listOf("↑") + ('A'..'Z').map { it.toString() } + "#"
            var active by remember { mutableStateOf<String?>(null) }
            active?.let { Text(it, Modifier.align(Alignment.Center).background(WeColors.ActionSurface,
                RoundedCornerShape(18.dp)).padding(22.dp), color = WeColors.Action, fontSize = 32.sp) }
            Column(Modifier.align(Alignment.CenterEnd).padding(contentPadding).fillMaxHeight(.94f).width(28.dp)
                .pointerInput(offsets) {
                    awaitEachGesture {
                        var point = awaitFirstDown(requireUnconsumed = false)
                        do {
                            point.consume()
                            val index = (point.position.y * alphabet.size / size.height).toInt().coerceIn(alphabet.indices)
                            val letter = alphabet[index]
                            if (active != letter) {
                                active = letter
                                val target = if (index == 0) 0 else alphabet.drop(index).firstNotNullOfOrNull { offsets[it] }
                                    ?: offsets.values.last()
                                scope.launch { list.scrollToItem(target) }
                            }
                            point = awaitPointerEvent().changes.first()
                        } while (point.pressed)
                        active = null
                    }
                }, horizontalAlignment = Alignment.CenterHorizontally) {
                alphabet.forEach { label ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(label, fontSize = 10.sp, lineHeight = 11.sp,
                            color = if (label in offsets || label == "↑") WeColors.Action else WeColors.TextSecondary)
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun ContactRow(c: Contact, verify: () -> Unit, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 26.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
    if (useMochi) {
        MochiListRow(
            title = c.displayName, subtitle = c.userId, enabled = enabled, loading = busy,
            chevron = false,
            leading = { WeAvatar(c.avatarUrl, c.displayName, 44.dp) }, leadingStyle = MochiListLeadingStyle.Tile, leadingSize = 44.dp, onClick = onClick
        )
    } else Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WeAvatar(url = c.avatarUrl, name = c.displayName, size = 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(c.displayName, fontSize = 16.sp, color = WeColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(
                text = c.userId,
                fontSize = 12.sp, color = WeColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (busy) {
            AppSpinner(Modifier.size(18.dp), color = WeColors.Green, strokeWidth = 2.dp)
        } else {
            Text(
                text = if (c.directRoomId != null) "继续聊" else "发消息",
                fontSize = 12.sp,
                color = WeColors.Action,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(WeColors.ActionSurface)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    }
    }
    AppTextButton(verify, enabled = enabled) { Text("验证") }
    }
}
