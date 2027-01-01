package ink.qingwu.changting.ui

import ink.qingwu.changting.util.TimeFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.*
import kotlinx.coroutines.launch

@Composable
internal fun SearchToggle(open: Boolean, toggle: () -> Unit) {
    IconButton(toggle) { Icon(if (open) Icons.Outlined.Close else Icons.Outlined.Search,
        if (open) "关闭搜索" else "搜索", tint = WeColors.TextPrimary) }
}

@Composable
internal fun SearchField(value: String, hint: String, change: (String) -> Unit) {
    OutlinedTextField(value, change, singleLine = true, placeholder = { Text(hint, fontSize = 14.sp) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
}

@Composable
internal fun HistorySearch(room: String, dismiss: () -> Unit, choose: (Message) -> Unit) {
    val repo = LocalRepo.current
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf<List<Message>?>(null) }
    LaunchedEffect(query) {
        matches = null
        if (query.isNotBlank()) {
            kotlinx.coroutines.delay(180)
            matches = repo.searchHistory(room, query.trim())
        }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("查找聊天记录") }, text = {
        Column {
            SearchField(query, "消息内容或发送者") { query = it }
            Text(when {
                query.isBlank() -> "搜索本机已保存的消息"
                matches == null -> "正在查找…"
                matches.isNullOrEmpty() -> "未找到匹配的聊天记录"
                else -> "最近 ${matches?.size} 条匹配消息"
            }, fontSize = 12.sp, color = WeColors.TextSecondary)
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(matches.orEmpty()) { m ->
                    Column(Modifier.fillMaxWidth().clickable { choose(m) }.padding(vertical = 10.dp)) {
                        Text("${m.senderName} · ${TimeFormat.chatTime(m.ts)}", color = WeColors.Action, fontSize = 12.sp)
                        Text(m.body, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    HorizontalDivider(color = WeColors.Divider)
                }
            }
        }
    }, confirmButton = { TextButton(dismiss) { Text("关闭") } })
}

@Composable
internal fun RenameButton(initial: String, room: String? = null) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val title = if (room == null) "修改显示名字" else "修改房间名称"
    IconButton({ name = initial; error = null }) { Icon(Icons.Outlined.Edit, title, tint = WeColors.Action) }
    val value = name ?: return
    AlertDialog(onDismissRequest = { if (!busy) name = null }, title = { Text(title) }, text = {
        Column {
            OutlinedTextField(value, { name = it }, singleLine = true, enabled = !busy)
            error?.let { Text(it, color = WeColors.ErrorText) }
        }
    }, confirmButton = {
        TextButton(enabled = !busy && value.isNotBlank() && value.trim() != initial, onClick = {
            busy = true
            scope.launch {
                try { repo.rename(value.trim(), room); name = null }
                catch (e: Exception) { error = e.message ?: "保存失败" }
                finally { busy = false }
            }
        }) { Text("保存") }
    }, dismissButton = { TextButton({ name = null }, enabled = !busy) { Text("取消") } })
}

@Composable
internal fun HistoryManager(close: () -> Unit, changed: (StorageUsage) -> Unit) {
    val repo = LocalRepo.current
    val rooms by repo.rooms.collectAsStateWithLifecycle()
    val counts by produceState<Map<String, Long>?>(null) { value = repo.historyCounts() }
    val ids = counts.orEmpty().keys
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("清理本机聊天记录") }, text = {
        Column {
            if (counts == null) Text("正在统计…") else if (ids.isEmpty()) Text("没有可清理的记录")
            else TextButton({ selected = if (selected == ids) emptySet() else ids.toSet() }) {
                Text(if (selected == ids) "取消全选" else "全选")
            }
            LazyColumn(Modifier.heightIn(max = 340.dp)) {
                items(ids.toList()) { id ->
                    val room = rooms.find { it.roomId == id }
                    Row(Modifier.fillMaxWidth().clickable { selected = if (id in selected) selected - id else selected + id }
                        .padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(id in selected, null)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(room?.name?.ifBlank { id } ?: id, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${counts?.get(id)} 条 · $id", fontSize = 11.sp, color = WeColors.TextSecondary, maxLines = 1)
                        }
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton({ confirm = true }, enabled = selected.isNotEmpty()) { Text("删除（${selected.size}）") }
    }, dismissButton = { TextButton(close) { Text("取消") } })
    if (confirm) AlertDialog(onDismissRequest = { if (!busy) confirm = false },
        title = { Text("删除所选 ${selected.size} 个聊天的本机记录？") },
        text = { Text(error ?: "聊天和服务器记录会保留。本机记录将被清除，可重新加载服务器仍保存的消息。") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try { repo.clearHistories(selected); changed(repo.storageUsage()); close() }
                catch (e: Exception) { error = e.message ?: "清理失败" }
                finally { busy = false }
            }
        }) { Text("确认删除", color = WeColors.ErrorText) } },
        dismissButton = { TextButton({ confirm = false }, enabled = !busy) { Text("取消") } })
}
