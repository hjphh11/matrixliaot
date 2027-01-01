package ink.qingwu.changting.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.qingwu.changting.data.Message
import ink.qingwu.changting.data.Quote
import ink.qingwu.changting.data.quote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun quoteFor(room: String, id: String?, local: Message?, fallback: Quote?, revision: Long, legacy: String? = null): Quote? {
    if (id == null && (fallback == null || legacy == null)) return fallback
    if (local != null) return local.quote()
    val repo = LocalRepo.current
    return key(room, id, revision, legacy, fallback) {
        val result by produceState(fallback ?: Quote("回复", "正在读取原消息…")) {
            val target = id ?: legacy?.let { repo.restoreLegacyReply(room, it) }
            if (target != null) value = repo.resolveQuote(room, target, fallback)
        }
        result
    }
}

@Composable
private fun QuotePreview(quote: Quote, modifier: Modifier = Modifier, onImage: ((String) -> Unit)? = null) {
    Row(modifier.clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = .055f))
        .height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(3.dp).fillMaxHeight().background(WeColors.Action))
        quote.image?.let { url ->
            MatrixImage(url, Modifier.padding(start = 9.dp).size(40.dp).clip(RoundedCornerShape(4.dp))
                .clickable(enabled = onImage != null) { onImage?.invoke(url) }, thumbPx = 480)
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(quote.author, color = WeColors.Action, fontWeight = FontWeight.Medium,
                fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(quote.text, color = Color(0xFF44514B), fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun ReplyBar(quote: Quote, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(WeColors.BottomBar).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        QuotePreview(quote, Modifier.weight(1f))
        IconButton(onClick = close) { Icon(Icons.Outlined.Close, "取消引用", tint = WeColors.TextSecondary) }
    }
}

@Composable
internal fun MessageBubble(m: Message, mine: Boolean, quote: Quote?, action: (String) -> Unit, image: (String) -> Unit) {
    var menu by remember(m.eventId) { mutableStateOf(false) }
    val photo = m.kind == "image"
    val caption = photo && m.filename != null && m.body != m.filename
    val framed = !photo || quote != null || caption
    Box {
        Column(Modifier.clip(RoundedCornerShape(6.dp))
            .background(if (!framed) Color.Transparent else if (mine) WeColors.BubbleMine else Color.White)
            .combinedClickable(onLongClickLabel = "消息操作", onLongClick = { menu = true },
                onClickLabel = if (photo) "查看大图" else "消息操作",
                onClick = { if (photo) m.mediaUrl?.let(image) else menu = true })
            .padding(horizontal = if (framed) 12.dp else 0.dp, vertical = if (framed) 9.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (quote != null) QuotePreview(quote, onImage = image)
            if (photo) ImageBubble(m)
            if (!photo || caption) {
                val text = when (m.kind) {
                    "encrypted" -> "加密消息（当前版本暂不支持解密）"
                    "file", "video", "audio" -> fileCardText(m)
                    "emote" -> "${if (mine) "我" else m.senderName} ${m.body}"
                    else -> m.body.ifBlank { "[空消息]" }
                }
                Text(text, fontSize = 16.sp, lineHeight = 22.sp, color = WeColors.TextPrimary)
            }
        }
        DropdownMenu(menu, { menu = false }, modifier = Modifier.width(144.dp),
            shape = RoundedCornerShape(8.dp), containerColor = Color(0xFF2B2B2B)) {
            val sent = m.status == "sent"
            val options = buildList {
                if (sent && m.kind != "encrypted") add("引用回复")
                if (m.kind != "encrypted") add(if (photo) "复制图片" else "复制")
                if (mine && sent && m.kind in setOf("text", "notice", "emote", "image")) add("编辑")
                if (mine && sent) add("撤回")
                if (sent || m.status == "failed") add("删除")
            }
            options.forEach { label ->
                DropdownMenuItem(text = { Text(label, color = Color.White, fontSize = 16.sp) }, onClick = {
                    menu = false
                    action(label)
                })
            }
        }
    }
}

@Composable
internal fun MessageActionDialog(message: Message, action: String, close: (Boolean) -> Unit) {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val photo = message.kind == "image"
    val initial = if (photo && message.body == message.filename) "" else message.body
    var text by rememberSaveable(message.eventId) { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    if (action.startsWith("复制")) {
        LaunchedEffect(message.eventId) {
            try {
                val clip = if (photo) ClipData.newUri(context.contentResolver, "图片", repo.clipboardImage(message))
                    else ClipData.newPlainText("消息", message.body)
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
                if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, "复制失败，请重试", Toast.LENGTH_SHORT).show()
            }
            close(false)
        }
        return
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close(false) },
        title = { Text(if (action == "编辑" && photo) "编辑图片说明" else "${action}消息", fontSize = 18.sp) },
        text = {
            Column {
                when (action) {
                    "编辑" -> OutlinedTextField(text, { text = it; error = null }, enabled = !busy,
                        modifier = Modifier.fillMaxWidth(), maxLines = 6, placeholder = { Text(if (photo) "输入图片说明" else "输入消息") })
                    "撤回" -> Text("将向服务器请求撤回，其他成员可能已经看过或保存了这条消息。")
                    else -> Text("仅从本机删除这条消息，其他成员仍可查看。")
                }
                error?.let { Text(it, color = WeColors.ErrorText, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && (action != "编辑" || (text.isNotBlank() && text.trim() != initial)), onClick = {
                busy = true
                scope.launch {
                    try {
                        repo.changeMessage(message, action, text.trim())
                        close(true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: "操作失败，请重试"
                        busy = false
                    }
                }
            }) { Text(if (busy) "处理中…" else if (action == "编辑") "保存" else action,
                color = if (action == "编辑") WeColors.Action else WeColors.ErrorText) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { close(false) }) { Text("取消") } },
        containerColor = Color.White
    )
}
