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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import coil.compose.rememberAsyncImagePainter
import ink.qingwu.changting.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
private fun savedItems(stickers: Boolean): List<SavedItem> {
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
    var expanded by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize().background(WeColors.ChatBg).padding(horizontal = 14.dp),
        contentPadding = padding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("收藏仅保存在本机，退出登录会清除。", Modifier.padding(top = 14.dp), color = WeColors.TextHint, fontSize = 13.sp)
        }
        if (items.isEmpty()) item { Text("长按聊天消息，选择「收藏」即可添加。", Modifier.padding(vertical = 30.dp)) }
        items(items, key = { it.id }) { item ->
            val m = item.message
            Column(Modifier.fillMaxWidth().background(WeColors.ListBg, RoundedCornerShape(18.dp)).padding(14.dp)) {
                Text(m.senderName, color = WeColors.TextSecondary, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                if (m.kind == "image") {
                    AsyncImage(library.attachment(item), "收藏的图片", Modifier.fillMaxWidth().heightIn(max = 260.dp),
                        contentScale = ContentScale.Fit)
                }
                if (m.kind != "image" || m.body != m.filename) {
                    Text(m.body, Modifier.clickable { expanded = if (expanded == item.id) null else item.id },
                        maxLines = if (expanded == item.id) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    AppTextButton({ removing = item }) { Text("移除", color = WeColors.ErrorText) }
                    AppTextButton({ if (send == null) selected = item else send(item) }) { Text("发送") }
                }
            }
        }
        item { Spacer(Modifier.height(14.dp)) }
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
internal fun StickerPanel(send: (SavedItem) -> Unit) {
    val library = LocalRepo.current.library
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val items = savedItems(true)
    var removing by remember { mutableStateOf<SavedItem?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try { library.importImage(uri) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Toast.makeText(context, e.message ?: "添加失败", Toast.LENGTH_SHORT).show() }
        }
    }
    LazyVerticalGrid(GridCells.Adaptive(76.dp), Modifier.fillMaxWidth().height(258.dp),
        contentPadding = PaddingValues(8.dp)) {
        item {
            Box(Modifier.aspectRatio(1f).clickable { picker.launch("image/*") }, contentAlignment = Alignment.Center) {
                Text("＋ 添加", color = WeColors.Action)
            }
        }
        items(items, key = { it.id }) { item ->
            AsyncImage(library.attachment(item), "点按发送，长按移除", Modifier.aspectRatio(1f).padding(5.dp)
                .combinedClickable(onClick = { send(item) }, onLongClick = { removing = item }), contentScale = ContentScale.Fit)
        }
    }
    removing?.let { item ->
        AppDialog({ removing = null }, title = { Text("移除这个表情包？") },
            confirmButton = { AppTextButton({ library.remove(item); removing = null }) { Text("移除") } },
            dismissButton = { AppTextButton({ removing = null }) { Text("取消") } })
    }
}

@Composable
internal fun chatBackground(room: String): Modifier {
    val library = LocalRepo.current.library
    val revision by library.revision.collectAsState()
    val bg = remember(revision, room) { library.background(room) } ?: return Modifier
    if (bg.startsWith("#")) return Modifier.background(Color(android.graphics.Color.parseColor(bg)))
    val painter = rememberAsyncImagePainter(library.backgroundFile(bg), contentScale = ContentScale.Crop)
    return Modifier.clip(RoundedCornerShape(0.dp)).paint(painter, sizeToIntrinsics = false, contentScale = ContentScale.Crop)
}

@Composable
internal fun BackgroundRow(room: String) {
    val library = LocalRepo.current.library
    val revision by library.revision.collectAsState()
    val bg = remember(revision, room) { library.background(room) }
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try { library.importImage(uri, room); open = false }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Toast.makeText(context, e.message ?: "设置失败", Toast.LENGTH_SHORT).show() }
        }
    }
    DetailRow("聊天背景", if (bg == null) "默认" else if (bg.startsWith("#")) "纯色" else "图片") { open = true }
    if (open) Dialog(onDismissRequest = { open = false }) {
        Column(Modifier.fillMaxWidth().background(WeColors.ListBg, RoundedCornerShape(24.dp)).padding(20.dp)) {
            Text("聊天背景", fontSize = 19.sp)
            Text("仅在本机的这个聊天中生效", color = WeColors.TextHint, fontSize = 13.sp)
            listOf(listOf("#ECE8DF", "#D4E7DC", "#D2E4FC", "#F4DBE6"),
                listOf("#242733", "#1F3836", "#223852", "#443344")).forEach { colors ->
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    colors.forEach { color ->
                        Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(14.dp))
                            .background(Color(android.graphics.Color.parseColor(color)))
                            .clickable { library.setBackground(room, color); open = false },
                            contentAlignment = Alignment.Center) {
                            if (bg == color) Text("✓", color = if (color[1] in 'A'..'F') Color.Black else Color.White)
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            AppButton({ picker.launch("image/*") }, Modifier.fillMaxWidth()) { Text("从相册选择") }
            AppTextButton({ library.setBackground(room, null); open = false }, Modifier.fillMaxWidth()) { Text("恢复默认") }
        }
    }
}
