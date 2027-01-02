package ink.qingwu.changting.ui

import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.window.*
import androidx.compose.ui.unit.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.vector.ImageVector
import kotlin.math.roundToInt
import ui.feice.mochi.basic.MochiComposerReplyBanner
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ink.qingwu.changting.util.TimeFormat
import ui.feice.mochi.basic.MochiTextField
import ui.feice.mochi.basic.MochiMessageBubble
import ui.feice.mochi.basic.MochiMessageBubbleDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.PaddingValues
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.Forward
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.canForward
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
private fun quoteText(body: String): String {
    val preview by produceState(body, body) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            styledMessage(body, null).text
        }
    }
    return preview
}

@Composable
private fun QuotePreview(quote: Quote, modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = .055f))
        .height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(3.dp).fillMaxHeight().background(WeColors.Action))
        quote.image?.let { url ->
            MatrixImage(url, Modifier.padding(start = 9.dp).size(40.dp).clip(RoundedCornerShape(4.dp)), thumbPx = 480)
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(quote.author, color = WeColors.Action, fontWeight = FontWeight.Medium,
                fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(quoteText(quote.text), color = WeColors.TextPrimary, fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun ReplyBar(quote: Quote, close: () -> Unit) {
    if (useMochi && quote.image == null) {
        MochiComposerReplyBanner(quote.author, quoteText(quote.text), close,
            Modifier.background(WeColors.BottomBar).padding(horizontal = 16.dp, vertical = 8.dp))
        return
    }
    Row(Modifier.fillMaxWidth().background(WeColors.BottomBar).padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        QuotePreview(quote, Modifier.weight(1f))
        AppIconButton(onClick = close) { Icon(Icons.Outlined.Close, "取消引用", tint = WeColors.TextSecondary) }
    }
}

@Composable
internal fun MessageBubble(m: Message, mine: Boolean, quote: Quote?, pinLabel: String?, selecting: Boolean, jump: () -> Unit, action: (String) -> Unit, image: (String) -> Unit) {
    var menu by remember(m.eventId) { mutableStateOf(false) }
    var recovering by remember(m.eventId) { mutableStateOf(false) }
    var checking by remember(m.eventId) { mutableStateOf(false) }
    if (m.kind == "encrypted") {
        val repo = LocalRepo.current
        LaunchedEffect(m.eventId) {
            checking = true
            try { repo.recoverMessage(m) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Keep manual recovery available when offline. */ }
            finally { checking = false }
        }
    }
    if (recovering) EncryptionPage(recovery = true) { recovering = false }
    var showSecurity by remember(m.eventId) { mutableStateOf(false) }
    if (showSecurity) AppDialog({ showSecurity = false }, title = { Text("端到端加密") },
        text = { Text("解密时的身份检查结果\n${m.shield}") },
        confirmButton = { AppTextButton({ showSecurity = false }) { Text("关闭") } })
    fun selectAction(label: String) {
        when (label) {
            "加密详情" -> showSecurity = true
            "保存视频" -> action("保存文件")
            else -> action(label)
        }
    }
    val photo = m.kind in setOf("image", "sticker")
    val caption = photo && m.filename != null && m.body != m.filename
    val anchor = remember(m.eventId) { mutableStateOf(Rect.Zero) }
    val hold = { if (!selecting) menu = true }
    val framed = !photo || caption
    var video by remember(m.eventId) { mutableStateOf(false) }
    if (video) VideoPreview(m, { action("保存文件") }, { video = false })
    var detail by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    val play = if (m.kind == "audio") rememberVoicePlayer { playing = it } else null
    if (detail) BundleDialog(m, image) { detail = false }
    Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        val gestures = Modifier
            .onGloballyPositioned { anchor.value = it.boundsInWindow() }
            .combinedClickable(onLongClickLabel = "消息操作", onLongClick = hold,
                onClickLabel = if (photo) "查看大图" else if (m.kind == "encrypted") "恢复聊天记录" else null,
                onClick = {
                    when {
                        selecting -> action("多选")
                        m.kind == "encrypted" -> recovering = true
                        photo -> m.mediaUrl?.let(image)
                        m.kind == "video" -> video = true
                        m.kind == "file" -> action("保存文件")
                        m.bundle != null -> detail = true
                        m.kind == "audio" -> m.mediaUrl?.let { play?.invoke(it) }
                    }
                })
        BubbleFrame(mine, framed, gestures) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (photo) ImageBubble(m)
                if (m.kind == "audio") AudioBubble(m, mine, playing)
                else if (m.bundle != null) {
                    Text("聊天记录", fontWeight = FontWeight.Medium, fontSize = 16.sp)
                    Text(m.body.substringAfter('\n'), fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                } else if (!photo || caption) {
                    val text = when (m.kind) {
                        "encrypted" -> if (checking) "正在查找密钥…" else "🔒 暂时无法解密 · 点此恢复"
                        "file", "video" -> fileCardText(m)
                        "emote" -> "${if (mine) "我" else m.senderName} ${m.body}"
                        else -> m.body.ifBlank { "[空消息]" }
                    }
                    if (m.kind == "video" || m.kind == "file") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val movie = m.kind == "video"
                            Icon(if (movie) Icons.Outlined.PlayCircle else Icons.Outlined.InsertDriveFile,
                                if (movie) "播放视频" else "保存文件", Modifier.size(36.dp))
                            Column(Modifier.weight(1f, fill = false)) {
                                Text(m.filename ?: m.body, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    fontSize = 16.sp, lineHeight = 21.sp)
                                val size = TimeFormat.fileSize(m.size)
                                Text(listOf(if (movie) "视频" else "文件", size).filter { it.isNotBlank() }.joinToString(" · "),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 18.sp)
                            }
                        }
                    } else if (m.kind in setOf("text", "notice", "emote") || caption) {
                        RichMessage(text, m.html, m.roomId,
                            linkColor = if (mine && useMochi) LocalContentColor.current else Color.Unspecified)
                    } else Text(text, fontSize = 16.sp, lineHeight = 22.sp)
                }
            }
        }
        if (quote != null) {
            Spacer(Modifier.height(4.dp))
            Row(Modifier.clip(RoundedCornerShape(12.dp)).background(WeColors.ActionSurface)
                .combinedClickable(onLongClick = hold, onClickLabel = "跳转到原消息",
                    onClick = { if (selecting) action("多选") else jump() })
                .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                quote.image?.let { MatrixImage(it, Modifier.size(32.dp).padding(end = 4.dp), thumbPx = 240) }
                Text("${quote.author}：${quoteText(quote.text)}", fontSize = 13.sp, lineHeight = 19.sp,
                    color = WeColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (menu && (m.kind != "encrypted" || m.status in setOf("sent", "failed"))) {
            val sent = m.status == "sent"
            val options = buildList {
                if (sent && !m.redacted && m.kind != "encrypted" && (m.canForward() || m.mediaUrl != null)) {
                    add("收藏" to Icons.Outlined.StarOutline)
                    if (m.kind == "video") add("保存视频" to Icons.Outlined.Download)
                    if (photo) add("添加表情" to Icons.Outlined.Mood)
                }
                if (m.canForward()) add("转发" to Icons.AutoMirrored.Outlined.Forward)
                if (m.kind != "encrypted") add("复制" to Icons.Outlined.ContentCopy)
                if (mine && sent && m.bundle == null && m.kind in setOf("text", "notice", "emote", "image")) add("编辑" to Icons.Outlined.Edit)
                if (sent || m.status == "failed") add("删除" to Icons.Outlined.Delete)
                if (m.canForward()) add("多选" to Icons.Outlined.Checklist)
                if (sent && m.kind != "encrypted") add("引用" to Icons.Outlined.FormatQuote)
                if (sent && !m.redacted && m.kind != "encrypted") {
                    add("提醒" to Icons.Outlined.Notifications)
                    if (m.kind in setOf("text", "notice", "emote") && m.body.isNotBlank()) {
                        add("连续朗读" to Icons.Outlined.VolumeUp)
                        add("搜一搜" to Icons.Outlined.Search)
                    }
                }
                if (sent && pinLabel != null) add(pinLabel to Icons.Outlined.PushPin)
                if (m.shield != null) add("加密详情" to Icons.Outlined.Lock)
                if (mine && sent) add("撤回" to Icons.AutoMirrored.Outlined.Undo)
            }
            val order = listOf("复制", "转发", "收藏", "删除", "多选", "引用", "提醒", "连续朗读", "搜一搜")
            if (options.isNotEmpty()) BubbleMenu(anchor.value, options.sortedBy {
                order.indexOf(it.first).takeIf { i -> i >= 0 } ?: order.size
            }, { menu = false }) { menu = false; selectAction(it) }
        }
    }
}

@Composable
private fun BubbleMenu(anchor: Rect, options: List<Pair<String, ImageVector>>, dismiss: () -> Unit, choose: (String) -> Unit) {
    var extra by remember { mutableStateOf(false) }
    val visible = when {
        options.size <= 10 -> options
        extra -> options.drop(9) + ("返回" to Icons.AutoMirrored.Outlined.Undo)
        else -> options.take(9) + ("更多" to Icons.Outlined.MoreHoriz)
    }
    val gap = with(LocalDensity.current) { 10.dp.roundToPx() }
    val screen = LocalConfiguration.current
    var above by remember { mutableStateOf(true) }
    var tip by remember { mutableFloatStateOf(0f) }
    val position = remember(anchor, gap) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                popupContentSize: IntSize): IntOffset {
                val (w, h) = popupContentSize
                val x = (anchor.center.x - w / 2).roundToInt().coerceIn(gap, maxOf(gap, windowSize.width - w - gap))
                tip = (anchor.center.x - x).coerceIn(2f * gap, maxOf(2f * gap, w - 2f * gap))
                above = anchor.top >= h + 3 * gap || anchor.top > windowSize.height - anchor.bottom
                val y = if (above) anchor.top.roundToInt() - h else anchor.bottom.roundToInt()
                return IntOffset(x, y.coerceIn(3 * gap, maxOf(3 * gap, windowSize.height - h - 3 * gap)))
            }
        }
    }
    Popup(position, dismiss, PopupProperties(focusable = true)) {
        val bg = if (LocalDark.current) Color(0xFF393B3E) else WeColors.ListBg
        val fg = WeColors.TextPrimary
        val columns = minOf(5, visible.size)
        Box(Modifier.width(minOf((columns * 66).dp, screen.screenWidthDp.dp - 24.dp))) {
            Canvas(Modifier.matchParentSize()) {
                val y = if (above) size.height else 0f
                val base = y + (if (above) -1 else 1) * 10.dp.toPx()
                drawPath(Path().apply {
                    moveTo(tip, y); lineTo(tip - 9.dp.toPx(), base); lineTo(tip + 9.dp.toPx(), base); close()
                }, bg)
            }
            Surface(Modifier.padding(vertical = 8.dp), shape = RoundedCornerShape(14.dp), color = bg, shadowElevation = 5.dp) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    visible.chunked(columns).forEachIndexed { index, row ->
                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = fg.copy(.12f))
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { (label, icon) ->
                                Column(Modifier.weight(1f).clickable {
                                    when (label) {
                                        "更多" -> extra = true
                                        "返回" -> extra = false
                                        else -> choose(label)
                                    }
                                }.padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(icon, null, tint = fg, modifier = Modifier.size(23.dp))
                                    Spacer(Modifier.height(4.dp))
                                    Text(label, color = fg, fontSize = if (label.length > 3) 11.sp else 13.sp,
                                        lineHeight = 17.sp, maxLines = 1)
                                }
                            }
                            if (row.size < columns) Spacer(Modifier.weight((columns - row.size).toFloat()))
                        }
                    }
                }
            }
        }
    }
}

private data class Recipient(val name: String, val id: String, val avatar: String?, val contact: Boolean)

@Composable
internal fun ForwardDialog(messages: List<Message>, merged: Boolean, saved: ink.qingwu.changting.data.SavedItem? = null, close: (Boolean) -> Unit) {
    val repo = LocalRepo.current
    val rooms by repo.rooms.collectAsStateWithLifecycle()
    val contacts by repo.contacts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var people by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<Recipient?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sent by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val choices = remember(rooms, contacts, people, query) {
        val list = if (people) contacts.map { Recipient(it.displayName.ifBlank { it.userId }, it.userId, it.avatarUrl, true) }
        else rooms.filter { it.membership == "join" && !it.isSpace && !it.isDirect }
            .map { Recipient(it.name.ifBlank { it.roomId }, it.roomId, it.avatarUrl, false) }
        list.filter { it.name.contains(query.trim(), true) || it.id.contains(query.trim(), true) }
    }
    val recipient = target
    fun dismiss() {
        if (!busy) {
            if (recipient != null && sent == 0) { target = null; error = null }
            else close(sent > 0)
        }
    }
    if (recipient == null) {
        ToolPage(::dismiss, "选择转发对象") {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                if (useMochi) ui.feice.mochi.basic.MochiSegmentedControl(
                    selectedIndex = if (people) 0 else 1, onSelect = { people = it == 0 },
                    items = kotlinx.collections.immutable.persistentListOf("联系人", "聊天室"),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                ) else Row {
                    listOf("联系人", "聊天室").forEachIndexed { i, label ->
                        AppTextButton(onClick = { people = i == 0 }, modifier = Modifier.weight(1f)) {
                            Text(label, color = if (people == (i == 0)) WeColors.Action else WeColors.TextSecondary)
                        }
                    }
                }
                if (useMochi) ui.feice.mochi.basic.MochiSearchBar(query, { query = it },
                    Modifier.fillMaxWidth().padding(vertical = 8.dp), placeholder = "搜索名称或 ID",
                    onCancel = { query = "" })
                else OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("搜索名称或 ID") })
                if (choices.isEmpty()) Text("暂无匹配对象", Modifier.padding(16.dp))
                LazyColumn(Modifier.weight(1f)) {
                    items(choices) { item ->
                        if (useMochi) MochiListRow(
                            title = item.name, subtitle = item.id, onClick = { target = item },
                            leading = { WeAvatar(item.avatar, item.name, 40.dp) },
                            leadingSize = 40.dp, leadingStyle = MochiListLeadingStyle.Tile
                        ) else Row(Modifier.fillMaxWidth().clickable { target = item }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            WeAvatar(url = item.avatar, name = item.name, size = 38.dp)
                            Column(Modifier.padding(start = 10.dp)) {
                                Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.id, fontSize = 11.sp, color = WeColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        return
    }
    AppDialog(onDismissRequest = ::dismiss, title = {
        Text("发送给 ${recipient.name}", fontSize = 18.sp)
    }, text = {
        Column {
                Text(recipient.id, fontSize = 12.sp)
                Text("${if (merged) "合并" else "逐条"}转发 ${messages.size} 条消息", Modifier.padding(vertical = 12.dp))
                if (busy || sent > 0) Text("已发送 $sent / ${messages.size}")
                error?.let { Text(it, color = WeColors.ErrorText) }
        }
    }, confirmButton = {
        AppTextButton(enabled = !busy, onClick = {
            busy = true
            error = null
            scope.launch {
                try {
                    val room = if (recipient.contact) repo.openDirect(recipient.id).getOrThrow() else recipient.id
                    if (saved != null) {
                        repo.sendSaved(room, saved)
                        sent = 1
                    } else if (merged) {
                        repo.forwardTogether(room, messages)
                        sent = messages.size
                    } else while (sent < messages.size) {
                        repo.forward(room, messages[sent])
                        sent++
                    }
                    Toast.makeText(context, "已转发", Toast.LENGTH_SHORT).show()
                    close(true)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "转发失败" }
                finally { busy = false }
            }
        }) { Text(if (error == null) "发送" else "重试") }
    }, dismissButton = {
        AppTextButton(enabled = !busy, onClick = { dismiss() }) { Text(if (sent == 0) "返回" else "取消") }
    })
}

@Composable
internal fun MessageActionDialog(message: Message, action: String, close: (Boolean) -> Unit) {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val photo = message.kind in setOf("image", "sticker")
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
    AppDialog(
        onDismissRequest = { if (!busy) close(false) },
        title = { Text(if (action == "编辑" && photo) "编辑图片说明" else "${action}消息", fontSize = 18.sp) },
        text = {
            Column {
                when (action) {
                    "编辑" -> if (useMochi) MochiTextField(text, { text = it; error = null }, Modifier.fillMaxWidth(),
                        placeholder = if (photo) "输入图片说明" else "输入消息", enabled = !busy, singleLine = false)
                    else OutlinedTextField(text, { text = it; error = null }, enabled = !busy,
                        modifier = Modifier.fillMaxWidth(), maxLines = 6, placeholder = { Text(if (photo) "输入图片说明" else "输入消息") })
                    "撤回" -> Text("将向服务器请求撤回，其他成员可能已经看过或保存了这条消息。")
                    else -> Text("仅从本机删除这条消息，其他成员仍可查看。")
                }
                error?.let { Text(it, color = WeColors.ErrorText, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            AppTextButton(enabled = !busy && (action != "编辑" || (text.isNotBlank() && text.trim() != initial)), onClick = {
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
        dismissButton = { AppTextButton(enabled = !busy, onClick = { close(false) }) { Text("取消") } },
        containerColor = WeColors.ListBg
    )
}

@Composable
private fun BubbleFrame(mine: Boolean, framed: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    if (useMochi) {
        val colors = MochiMessageBubbleDefaults.colors(mine)
        MochiMessageBubble(
            outgoing = mine, colors = colors,
            // Mochi clips its content after the caller's modifiers. Clip the press ripple too.
            modifier = Modifier.clip(MochiMessageBubbleDefaults.shape(mine)).then(modifier),
            contentPadding = if (framed) MochiMessageBubbleDefaults.ContentPadding else PaddingValues(0.dp)
        ) {
            CompositionLocalProvider(LocalContentColor provides colors.content, content = content)
        }
    } else {
        val background = if (!framed) Color.Transparent else if (mine) WeColors.OriginalOutgoing else WeColors.ListBg
        Box(Modifier.clip(RoundedCornerShape(6.dp)).background(background).then(modifier)
            .padding(if (framed) PaddingValues(horizontal = 12.dp, vertical = 9.dp) else PaddingValues(0.dp))) {
            content()
        }
    }
}
