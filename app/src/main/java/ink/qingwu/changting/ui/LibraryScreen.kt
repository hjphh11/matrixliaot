package ink.qingwu.changting.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.rememberAsyncImagePainter
import ink.qingwu.changting.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun savedItems(stickers: Boolean): List<SavedItem> {
    val library = LocalRepo.current.library
    val revision by library.revision.collectAsState()
    val items by produceState(emptyList<SavedItem>(), revision, stickers) {
        value = library.list().filter { it.sticker == stickers }
    }
    return items
}

@Composable
internal fun FavoritesPage(padding: PaddingValues = PaddingValues(0.dp), send: ((SavedItem) -> Unit)? = null) {
    val library = LocalRepo.current.library
    val items = savedItems(false)
    var selected by remember { mutableStateOf<SavedItem?>(null) }
    var removing by remember { mutableStateOf<SavedItem?>(null) }
    var playing by remember { mutableStateOf<SavedItem?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val saveVideo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/*")) { dest ->
        val item = playing
        if (dest != null && item != null) scope.launch {
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    library.attachment(item).inputStream().use { input ->
                        checkNotNull(context.contentResolver.openOutputStream(dest)).use { output -> input.copyTo(output) }
                    }
                }
                Toast.makeText(context, "视频已保存", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, "视频保存失败", Toast.LENGTH_SHORT).show() }
        }
    }
    playing?.let { item ->
        VideoPreview(item.message, { saveVideo.launch(item.message.filename ?: "视频.mp4") },
            { playing = null }, library.attachment(item))
    }
    var expanded by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize().background(WeColors.ChatBg),
        contentPadding = PaddingValues(top = 12.dp, bottom = padding.calculateBottomPadding() + 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (items.isEmpty()) item { EmptyState("暂无收藏", null, Modifier.fillParentMaxHeight()) }
        items(items, key = { it.id }) { item ->
            val m = item.message
            SettingsGroup {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(m.senderName, color = WeColors.TextSecondary, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    if (m.kind in setOf("image", "sticker")) {
                        AsyncImage(library.attachment(item), "收藏的图片", Modifier.fillMaxWidth().heightIn(max = 260.dp),
                            contentScale = ContentScale.Fit)
                    }
                    if (m.kind == "video") {
                        AppTextButton({ playing = item }) { Text("▶  ${m.filename ?: m.body}") }
                    } else if (m.kind != "image" || m.body != m.filename) {
                        if (m.kind in setOf("text", "notice", "emote")) RichMessage(m.body, m.html, m.roomId)
                        else Text(m.body, Modifier.clickable { expanded = if (expanded == item.id) null else item.id },
                            maxLines = if (expanded == item.id) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis)
                    }
                    FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        AppTextButton({ removing = item }) { Text("移除", color = WeColors.ErrorText) }
                        AppTextButton({ if (send == null) selected = item else send(item) }) { Text("发送") }
                    }
                }
            }
        }
    }
    selected?.let { item ->
        ForwardDialog(listOf(item.message), false, saved = item) { selected = null }
    }
    removing?.let { item ->
        AppDialog({ removing = null }, title = { Text("移除这条收藏？") },
            confirmButton = { AppTextButton({ library.remove(item); removing = null }) { Text("移除") } },
            dismissButton = { AppTextButton({ removing = null }) { Text("取消") } })
    }
}

@Composable
internal fun StickerPanel(send: (SavedItem) -> Unit, items: List<SavedItem>, height: androidx.compose.ui.unit.Dp) {
    val library = LocalRepo.current.library
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var removing by remember { mutableStateOf<SavedItem?>(null) }
    var importing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            importing = true
            var added = 0
            try {
                for (uri in uris.distinct()) {
                    try { library.importImage(uri); added++ }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { continue }
                }
                val failed = uris.distinct().size - added
                Toast.makeText(context, if (failed == 0) "已添加 $added 个表情包"
                    else "已添加 $added 个，$failed 个无法读取，请检查图片格式和大小", Toast.LENGTH_LONG).show()
            } finally { importing = false }
        }
    }
    LazyVerticalGrid(GridCells.Adaptive(76.dp), Modifier.fillMaxWidth().height(height),
        contentPadding = PaddingValues(8.dp)) {
        item {
            Box(Modifier.padding(5.dp).aspectRatio(1f).background(WeColors.ActionSurface, androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).clickable(enabled = !importing) { picker.launch("image/*") }, contentAlignment = Alignment.Center) {
                Text(if (importing) "添加中…" else "＋ 添加", color = WeColors.Action)
            }
        }
        items(items, key = { it.id }) { item ->
            var failed by remember(item.added) { mutableStateOf(false) }
            var attempt by remember { mutableIntStateOf(0) }
            Box(Modifier.aspectRatio(1f).padding(4.dp).clip(RoundedCornerShape(12.dp))
                .combinedClickable(onClick = {
                    if (failed) { failed = false; attempt++ } else send(item)
                }, onLongClick = { removing = item }), contentAlignment = Alignment.Center) {
                if (failed) Text("点按重试", color = WeColors.Action, fontSize = 13.sp)
                else key(attempt, item.added) {
                    AsyncImage(library.attachment(item), "点按发送，长按移除", Modifier.fillMaxSize(),
                        onError = { failed = true }, contentScale = ContentScale.Fit)
                }
            }
        }
    }
    removing?.let { item ->
        AppDialog({ removing = null }, title = { Text("移除这个表情包？") },
            confirmButton = { AppTextButton({ library.remove(item); removing = null }) { Text("移除") } },
            dismissButton = { AppTextButton({ removing = null }) { Text("取消") } })
    }
}

@Composable
internal fun chatBackground(room: String, group: Boolean): String? {
    val library = LocalRepo.current.library
    val revision by library.revision.collectAsState()
    return remember(revision, room, group) {
        library.background(room) ?: if (group) library.background(GROUP_BACKGROUND) else null
    }
}

internal const val WHITE_BACKGROUND = "#FFFFFF"
internal const val GROUP_BACKGROUND = "groups"

@Composable
internal fun backdrop(bg: String?): Modifier {
    if (bg == null) return Modifier
    if (bg.startsWith("#")) return Modifier.background(Color(android.graphics.Color.parseColor(bg)))
    val model = if (bg.startsWith("content:")) android.net.Uri.parse(bg) else LocalRepo.current.library.backgroundFile(bg)
    val painter = rememberAsyncImagePainter(model, contentScale = ContentScale.Crop)
    return Modifier.clip(RoundedCornerShape(0.dp)).paint(painter, sizeToIntrinsics = false, contentScale = ContentScale.Crop)
}

@Composable
internal fun BackgroundRow(room: String, group: Boolean) {
    val library = LocalRepo.current.library
    val revision by library.revision.collectAsState()
    val bg = remember(revision, room) { library.background(room) }
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    DetailRow("聊天背景", when {
        bg == null -> if (group) "跟随群聊默认" else "默认"
        bg == WHITE_BACKGROUND -> "纯白色"
        bg.startsWith("#") -> "纯色"
        else -> "图片"
    }) { open = true }
    if (open) BackgroundPage(room, group) { open = false }
}

@Composable
internal fun BackgroundPage(room: String, group: Boolean, close: () -> Unit) {
    val library = LocalRepo.current.library
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var choice by androidx.compose.runtime.saveable.rememberSaveable(room) { mutableStateOf(library.background(room)) }
    var saving by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) choice = uri.toString()
    }
    ToolPage(close, if (room == GROUP_BACKGROUND) "所有群聊默认背景" else "聊天背景", actions = {
        AppTextButton({
            val value = choice
            if (!saving) scope.launch {
                saving = true
                try {
                    if (value != null && value.startsWith("content:")) library.importImage(android.net.Uri.parse(value), room)
                    else library.setBackground(room, value)
                    close()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { Toast.makeText(context, e.message ?: "设置失败", Toast.LENGTH_SHORT).show() }
                finally { saving = false }
            }
        }) { Text(if (saving) "保存中…" else "保存") }
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                val preview = choice ?: if (group) library.background(GROUP_BACKGROUND) else null
                Column(Modifier.fillMaxWidth().height(236.dp).clip(RoundedCornerShape(20.dp))
                    .background(WeColors.ChatBg).then(backdrop(preview)).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                    Text("聊天背景预览", color = WeColors.TextPrimary, modifier = Modifier
                        .background(WeColors.ListBg, RoundedCornerShape(14.dp)).padding(12.dp))
                    Text("看起来不错！", color = Color.White, modifier = Modifier.align(Alignment.End)
                        .background(Color(0xFF2879E8), RoundedCornerShape(14.dp)).padding(12.dp))
                }
                listOf("#ECE8DF", "#D4E7DC", "#D2E4FC", "#F4DBE6", "#242733", "#1F3836", "#223852", "#443344")
                    .chunked(4).forEach { colors ->
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            colors.forEach { color ->
                                Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(14.dp))
                                    .background(Color(android.graphics.Color.parseColor(color))).clickable { choice = color },
                                    contentAlignment = Alignment.Center) {
                                    if (choice == color) Text("✓", color = if (color[1] in 'A'..'F') Color.Black else Color.White)
                                }
                            }
                        }
                    }
            }
            Spacer(Modifier.height(16.dp))
            SettingsGroup {
                DetailRow("纯白色", if (choice == WHITE_BACKGROUND) "✓" else "") { choice = WHITE_BACKGROUND }
                DetailRow("从相册选择", if (choice?.startsWith("content:") == true) "✓" else "") { picker.launch("image/*") }
                DetailRow(if (group) "恢复跟随群聊默认" else "恢复默认", if (choice == null) "✓" else "") { choice = null }
            }
        }
    }
}
