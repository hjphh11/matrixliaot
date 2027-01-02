package ink.qingwu.changting.ui

import ui.feice.mochi.basic.MochiTextField
import ui.feice.mochi.basic.MochiSearchBar
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListLeadingStyle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import java.time.LocalDate
import java.time.ZoneId
import ink.qingwu.changting.util.TimeFormat
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
        MochiSearchBar(value, change, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = hint, onCancel = { change("") })
        return
    }
    OutlinedTextField(value, change, singleLine = true, placeholder = { Text(hint, fontSize = 14.sp) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
}

@Composable
internal fun HistorySearch(room: String, dismiss: () -> Unit, initial: String = "", choose: (Message) -> Unit) {
    val repo = LocalRepo.current
    var query by remember { mutableStateOf(initial) }
    var category by remember { mutableStateOf("") }
    var date by remember { mutableStateOf<LocalDate?>(null) }
    var matches by remember { mutableStateOf<List<Message>?>(null) }
    var picking by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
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
    ToolPage(dismiss, "查找聊天记录") {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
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
                    if (filtering) Icon(Icons.Outlined.Close, "清空", Modifier.size(48.dp).clickable {
                        query = ""; category = ""; date = null
                    })
                }
            }
            LaunchedEffect(Unit) { focus.requestFocus() }
            if (!filtering) {
                if (picking) AppDatePicker(LocalDate.now(), { picking = false }) { date = it; picking = false }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SectionHeader("按类型查找")
                    SettingsGroup {
                        listOf(
                            "日期" to Icons.Outlined.DateRange,
                            "图片与视频" to Icons.Outlined.Collections,
                            "文件" to Icons.Outlined.InsertDriveFile,
                            "链接" to Icons.Outlined.Link,
                            "音乐与音频" to Icons.Outlined.Headphones,
                            "合并记录" to Icons.Outlined.Forum,
                            "引用" to Icons.Outlined.FormatQuote
                        ).forEach { (label, icon) ->
                            SettingsLink(icon, label, "") {
                                manager.clearFocus()
                                if (label == "日期") picking = true else category = label
                            }
                        }
                    }
                    SectionGap()
                }
            } else {
                Text((date?.toString() ?: category.ifBlank { "本机记录" }) + " · " +
                    (matches?.let { if (it.isEmpty()) "没有匹配的消息" else "最近 ${it.size} 条" } ?: "正在查找…"),
                    Modifier.padding(16.dp), color = WeColors.TextHint, fontSize = 13.sp)
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    items(matches.orEmpty(), key = { it.eventId }) { m ->
                        if (useMochi) MochiListRow(
                            title = m.senderName, value = TimeFormat.chatTime(m.ts),
                            subtitle = m.body, onClick = { choose(m) },
                            leading = {
                                if (m.kind in setOf("image", "sticker")) MatrixImage(m.mediaUrl, Modifier.size(44.dp), thumbPx = 240)
                                else WeAvatar(repo.memberAvatar(room, m.sender), m.senderName, 44.dp)
                            },
                            leadingSize = 44.dp, leadingStyle = MochiListLeadingStyle.Tile,
                            modifier = Modifier.background(WeColors.ListBg)
                        ) else Row(Modifier.fillMaxWidth().clickable { choose(m) }.padding(16.dp)) {
                            if (m.kind in setOf("image", "sticker")) MatrixImage(m.mediaUrl, Modifier.size(48.dp), thumbPx = 240)
                            else WeAvatar(repo.memberAvatar(room, m.sender), m.senderName, 42.dp)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text("${m.senderName} · ${TimeFormat.chatTime(m.ts)}", color = WeColors.Action, fontSize = 12.sp)
                                Text(m.body, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        WeDivider(72.dp)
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
    ToolPage({ if (!busy) editing = false }, "修改$title", actions = {
        AppTextButton(enabled = !busy && value.trim() != initial && (multiline || value.isNotBlank()), onClick = {
            busy = true
            scope.launch {
                try { save(value.trim()); editing = false }
                catch (e: Exception) { error = e.message ?: "保存失败" }
                finally { busy = false }
            }
        }) { Text(if (busy) "保存中" else "完成") }
    }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            if (useMochi) MochiTextField(value, { value = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                singleLine = !multiline, enabled = !busy, maxLines = if (multiline) 12 else 1)
            else OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                singleLine = !multiline, enabled = !busy, minLines = if (multiline) 4 else 1)
            error?.let { Text(it, color = WeColors.ErrorText, modifier = Modifier.padding(16.dp)) }
        }
    }
}

@Composable
internal fun HistoryManager(close: () -> Unit, padding: PaddingValues, changed: (StorageUsage) -> Unit) {
    val repo = LocalRepo.current
    val rooms by repo.rooms.collectAsStateWithLifecycle()
    val counts by produceState<Map<String, Long>?>(null) { value = repo.historyCounts() }
    val ids = counts.orEmpty().keys
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val total = selected.sumOf { counts?.get(it) ?: 0L }
    Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("已选 ${selected.size} 个聊天 · $total 条消息", Modifier.weight(1f), color = WeColors.TextSecondary)
            if (counts == null) Text("正在统计…") else if (ids.isEmpty()) Text("没有可清理的记录")
            else AppTextButton({ selected = if (selected == ids) emptySet() else ids.toSet() }) {
                Text(if (selected == ids) "取消全选" else "全选")
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().background(WeColors.ListBg, RoundedCornerShape(18.dp))) {
                items(ids.toList()) { id ->
                    val room = rooms.find { it.roomId == id }
                    val toggle = { selected = if (id in selected) selected - id else selected + id }
                    if (useMochi) MochiListRow(
                        title = room?.name?.ifBlank { id } ?: id, subtitle = counts?.get(id).toString() + " 条消息",
                        onClick = toggle, trailing = { AppCheckbox(id in selected, null) }
                    ) else Row(Modifier.fillMaxWidth().clickable(onClick = toggle)
                        .padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppCheckbox(id in selected, null)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(room?.name?.ifBlank { id } ?: id, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${counts?.get(id)} 条消息", fontSize = 13.sp, color = WeColors.TextSecondary)
                        }
                    }
                }
            }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            AppTextButton(close, enabled = !busy) { Text("取消") }
            AppTextButton({ confirm = true }, enabled = !busy && selected.isNotEmpty()) {
                Text("删除所选记录", color = if (selected.isEmpty()) WeColors.TextSecondary else WeColors.ErrorText)
            }
        }
    }
    if (confirm) AppDialog(onDismissRequest = { if (!busy) confirm = false },
        title = { Text("删除所选 ${selected.size} 个聊天的本机记录？") },
        text = { Text(error ?: "将删除本机 $total 条消息。服务器记录、收藏和加密密钥均会保留。") },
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
    Row(Modifier.fillMaxWidth().background(WeColors.ListBg).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.PushPin, "群置顶", tint = WeColors.Action, modifier = Modifier.size(18.dp))
        LazyColumn(Modifier.weight(1f).heightIn(max = 220.dp)) {
            items(if (expanded) ids.reversed() else ids.takeLast(1), key = { it }) { id ->
                val quote = quoteFor(room, id, messages[id], null, revision)
                Text("${quote?.author.orEmpty()}：${quote?.text.orEmpty()}", Modifier.fillMaxWidth()
                    .clickable { expanded = false; jump(id) }.heightIn(min = 44.dp).padding(12.dp), fontSize = 14.sp,
                    maxLines = if (expanded) 5 else 1, overflow = TextOverflow.Ellipsis)
            }
        }
        AppTextButton({ expanded = !expanded }) { Text(if (expanded) "收起" else "展开 ${ids.size}") }
    }
}
