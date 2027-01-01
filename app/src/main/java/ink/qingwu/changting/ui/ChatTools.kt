package ink.qingwu.changting.ui

import ui.feice.mochi.basic.MochiTextField
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.list.MochiListRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import java.time.LocalDate
import java.time.ZoneId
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.*
import kotlinx.coroutines.launch

@Composable
internal fun SearchToggle(open: Boolean, toggle: () -> Unit) {
    AppIconButton(toggle) { Icon(if (open) Icons.Outlined.Close else Icons.Outlined.Search,
        if (open) "关闭搜索" else "搜索", tint = WeColors.TextPrimary) }
}

@Composable
internal fun SearchField(value: String, hint: String, change: (String) -> Unit) {
    if (useMochi) {
        MochiSearchBar(value, change, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            placeholder = hint, onCancel = { change("") })
        return
    }
    OutlinedTextField(value, change, singleLine = true, placeholder = { Text(hint, fontSize = 14.sp) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
}

@Composable
internal fun HistorySearch(room: String, dismiss: () -> Unit, choose: (Message) -> Unit) {
    val repo = LocalRepo.current
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var date by remember { mutableStateOf<LocalDate?>(null) }
    var matches by remember { mutableStateOf<List<Message>?>(null) }
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    val zone = ZoneId.systemDefault()
    val filtering = query.isNotBlank() || category.isNotEmpty() || date != null
    LaunchedEffect(query, category, date) {
        matches = null
        if (filtering) {
            kotlinx.coroutines.delay(180)
            matches = repo.searchHistory(room, query.trim(), category,
                date?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: 0,
                date?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MAX_VALUE)
        }
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(WeColors.ListBg).imePadding()) {
            Row(Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (useMochi) {
                    MochiTextField(query, { query = it }, Modifier.weight(1f).focusRequester(focus),
                        placeholder = "搜索", clearButton = false,
                        leading = { Icon(Icons.Outlined.Search, null, tint = WeColors.TextHint) },
                        trailing = if (!filtering) null else ({
                            AppIconButton({ query = ""; category = ""; date = null }) {
                                Icon(Icons.Outlined.Close, "清空")
                            }
                        }))
                } else Row(Modifier.weight(1f).background(WeColors.ChatBg, RoundedCornerShape(10.dp)).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = WeColors.TextHint)
                    Spacer(Modifier.width(6.dp))
                    BasicTextField(query, { query = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
                        textStyle = TextStyle(fontSize = 16.sp, color = WeColors.TextPrimary),
                        decorationBox = { inner -> if (query.isEmpty()) Text("搜索", color = WeColors.TextHint); inner() })
                    if (filtering) Icon(Icons.Outlined.Close, "清空", Modifier.size(20.dp).clickable {
                        query = ""; category = ""; date = null
                    })
                }
                AppTextButton(dismiss) { Text("取消", color = WeColors.Link) }
            }
            LaunchedEffect(Unit) { focus.requestFocus() }
            if (!filtering) {
                Text("搜索指定内容", Modifier.fillMaxWidth().padding(top = 46.dp, bottom = 18.dp),
                    textAlign = TextAlign.Center, color = WeColors.TextHint, fontSize = 14.sp)
                listOf("日期", "图片与视频", "文件", "链接", "音乐与音频", "合并记录", "引用").chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        row.forEachIndexed { index, label ->
                            if (index > 0) VerticalDivider(Modifier.height(16.dp))
                            AppTextButton(modifier = Modifier.weight(1f), onClick = {
                                if (label == "日期") {
                                    val today = LocalDate.now()
                                    android.app.DatePickerDialog(context, { _, y, m, d -> date = LocalDate.of(y, m + 1, d) },
                                        today.year, today.monthValue - 1, today.dayOfMonth).show()
                                } else category = label
                            }) { Text(label, color = WeColors.Link, fontSize = 15.sp) }
                        }
                        if (row.size < 3) Spacer(Modifier.weight((3 - row.size).toFloat()))
                    }
                }
            } else {
                Text((date?.toString() ?: category.ifBlank { "本机记录" }) + " · " +
                    (matches?.let { if (it.isEmpty()) "没有匹配的消息" else "最近 ${it.size} 条" } ?: "正在查找…"),
                    Modifier.padding(16.dp), color = WeColors.TextHint, fontSize = 13.sp)
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(matches.orEmpty(), key = { it.eventId }) { m ->
                        Row(Modifier.fillMaxWidth().clickable { choose(m) }.padding(14.dp)) {
                            if (m.kind == "image") MatrixImage(m.mediaUrl, Modifier.size(48.dp), thumbPx = 240)
                            else WeAvatar(repo.memberAvatar(room, m.sender), m.senderName, 42.dp)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text("${m.senderName} · ${TimeFormat.chatTime(m.ts)}", color = WeColors.Action, fontSize = 12.sp)
                                Text(m.body, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        WeDivider(68.dp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun DetailRow(label: String, value: String, click: (() -> Unit)? = null) {
    if (!useMochi) return OriginalDetailRow(label, value, click)
    MochiListRow(
        title = label,
        subtitle = value.takeIf { it.length > 14 },
        value = value.takeIf { it.length <= 14 },
        onClick = click,
        chevron = click != null,
        modifier = Modifier.background(WeColors.ListBg)
    )
}

@Composable
internal fun EditDetail(title: String, initial: String, multiline: Boolean = false, save: suspend (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    DetailRow(title, initial.ifBlank { "未设置" }) { editing = true }
    if (!editing) return
    var value by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = { if (!busy) editing = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(WeColors.ChatBg).imePadding()) {
            WeTopBar("修改$title", onBack = { if (!busy) editing = false }) {
                AppTextButton(enabled = !busy && value.trim() != initial && (multiline || value.isNotBlank()), onClick = {
                    busy = true
                    scope.launch {
                        try { save(value.trim()); editing = false }
                        catch (e: Exception) { error = e.message ?: "保存失败" }
                        finally { busy = false }
                    }
                }) { Text(if (busy) "保存中" else "完成") }
            }
            if (useMochi) MochiTextField(value, { value = it }, Modifier.fillMaxWidth().padding(16.dp),
                singleLine = !multiline, enabled = !busy, maxLines = if (multiline) 12 else 1)
            else OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth().padding(16.dp),
                singleLine = !multiline, enabled = !busy, minLines = if (multiline) 4 else 1)
            error?.let { Text(it, color = WeColors.ErrorText, modifier = Modifier.padding(16.dp)) }
        }
    }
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
    AppDialog(onDismissRequest = { if (!busy) close() }, title = { Text("清理本机聊天记录") }, text = {
        Column {
            if (counts == null) Text("正在统计…") else if (ids.isEmpty()) Text("没有可清理的记录")
            else AppTextButton({ selected = if (selected == ids) emptySet() else ids.toSet() }) {
                Text(if (selected == ids) "取消全选" else "全选")
            }
            LazyColumn(Modifier.heightIn(max = 340.dp)) {
                items(ids.toList()) { id ->
                    val room = rooms.find { it.roomId == id }
                    Row(Modifier.fillMaxWidth().clickable { selected = if (id in selected) selected - id else selected + id }
                        .padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppCheckbox(id in selected, null)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(room?.name?.ifBlank { id } ?: id, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${counts?.get(id)} 条消息", fontSize = 13.sp, color = WeColors.TextSecondary)
                        }
                    }
                }
            }
        }
    }, confirmButton = {
        AppTextButton({ confirm = true }, enabled = selected.isNotEmpty()) { Text("删除（${selected.size}）") }
    }, dismissButton = { AppTextButton(close) { Text("取消") } })
    if (confirm) AppDialog(onDismissRequest = { if (!busy) confirm = false },
        title = { Text("删除所选 ${selected.size} 个聊天的本机记录？") },
        text = { Text(error ?: "聊天和服务器记录会保留。本机记录将被清除，可重新加载服务器仍保存的消息。") },
        confirmButton = { AppTextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try { repo.clearHistories(selected); changed(repo.storageUsage()); close() }
                catch (e: Exception) { error = e.message ?: "清理失败" }
                finally { busy = false }
            }
        }) { Text("确认删除", color = WeColors.ErrorText) } },
        dismissButton = { AppTextButton({ confirm = false }, enabled = !busy) { Text("取消") } })
}

@Composable
internal fun PinStrip(room: String, ids: List<String>, messages: Map<String, Message>, revision: Long, jump: (String) -> Unit) {
    var expanded by remember(room) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(WeColors.ListBg).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.PushPin, "群置顶", tint = WeColors.Action, modifier = Modifier.size(18.dp))
        LazyColumn(Modifier.weight(1f).heightIn(max = 220.dp)) {
            items(if (expanded) ids.reversed() else ids.takeLast(1), key = { it }) { id ->
                val quote = quoteFor(room, id, messages[id], null, revision)
                Text("${quote?.author.orEmpty()}：${quote?.text.orEmpty()}", Modifier.fillMaxWidth()
                    .clickable { expanded = false; jump(id) }.padding(10.dp), fontSize = 14.sp,
                    maxLines = if (expanded) 5 else 1, overflow = TextOverflow.Ellipsis)
            }
        }
        AppTextButton({ expanded = !expanded }) { Text(if (expanded) "收起" else "展开 ${ids.size}") }
    }
}
