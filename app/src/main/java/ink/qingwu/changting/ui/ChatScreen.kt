package ink.qingwu.changting.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import ink.qingwu.changting.data.Quote
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.Message
import ink.qingwu.changting.util.TimeFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

sealed interface ChatItem {
    data class TimeMark(val ts: Long) : ChatItem
    data class System(val key: String, val text: String) : ChatItem
    data class Msg(val m: Message) : ChatItem
}

private fun buildChatItems(msgs: List<Message>, selfId: String): List<ChatItem> {
    val out = ArrayList<ChatItem>()
    var lastTs = 0L
    var first = true
    for (m in msgs) {
        if (m.kind == "reaction") continue
        if (first || m.ts - lastTs > 5 * 60 * 1000L) {
            out.add(ChatItem.TimeMark(m.ts))
            first = false
        }
        if (m.ts > lastTs) lastTs = m.ts
        when {
            m.kind == "system" -> out.add(ChatItem.System("s:${m.eventId}", m.body))
            m.redacted -> out.add(
                ChatItem.System("r:${m.eventId}", if (m.sender == selfId) "你撤回了一条消息" else "${m.senderName} 撤回了一条消息")
            )
            else -> out.add(ChatItem.Msg(m))
        }
    }
    return out
}

@Composable
fun ChatScreen(roomId: String, onBack: () -> Unit, onOpenInfo: (String) -> Unit) {
    val repo = LocalRepo.current
    val rooms by repo.rooms.collectAsStateWithLifecycle()
    val messagesMap by repo.messages.collectAsStateWithLifecycle()
    val typingMap by repo.typing.collectAsStateWithLifecycle()
    val session by repo.session.collectAsStateWithLifecycle()

    val room = rooms.firstOrNull { it.roomId == roomId }
    val revision by repo.messageRevision.collectAsStateWithLifecycle()
    val recent = messagesMap[roomId].orEmpty()
    var historyLimit by rememberSaveable(roomId) { mutableIntStateOf(300) }
    var history by remember(roomId) { mutableStateOf<List<Message>>(emptyList()) }
    val historyScope = rememberCoroutineScope()
    var fetching by remember(roomId) { mutableStateOf(false) }
    var more by remember(roomId) { mutableStateOf(true) }
    var historyError by remember(roomId) { mutableStateOf<String?>(null) }
    var loadingHistory by remember(roomId) { mutableStateOf(false) }
    LaunchedEffect(roomId, recent, historyLimit, revision) {
        more = repo.hasOlderMessages(roomId)
        if (recent.size < 300) {
            history = emptyList()
        } else {
            loadingHistory = true
            try {
                history = repo.localHistory(roomId, historyLimit + 1)
            } finally {
                loadingHistory = false
            }
        }
    }
    val msgs = remember(recent, history, historyLimit) {
        // Preserve the visible history while a new live message refreshes the local page.
        val overlap = history.indexOfFirst { it.eventId == recent.firstOrNull()?.eventId }
        if (overlap > 0 && recent.size >= 300) (history.take(overlap) + recent).takeLast(historyLimit) else recent
    }
    val byId = remember(msgs) { msgs.associateBy { it.eventId } }
    val selfId = session?.userId ?: ""
    val typingUsers = (typingMap[roomId] ?: emptyList()).filter { it != selfId }
    val isGroup = room?.isDirect == false
    val roomName = room?.name?.takeIf { it.isNotBlank() } ?: "聊天"
    val title = if (isGroup && (room?.memberCount ?: 0) > 0) "$roomName（${room?.memberCount}）" else roomName
    val subtitle = when {
        typingUsers.isEmpty() -> null
        !isGroup -> "对方正在输入…"
        typingUsers.size == 1 -> "${repo.memberName(roomId, typingUsers[0])} 正在输入…"
        else -> "${typingUsers.size} 人正在输入…"
    }

    val items = remember(msgs, selfId) { buildChatItems(msgs, selfId).asReversed() }
    val reactions = remember(msgs) {
        msgs.filter { it.kind == "reaction" && !it.redacted && !it.relatesTo.isNullOrBlank() }
            .groupBy { it.relatesTo!! }
            .mapValues { (_, list) ->
                list.groupingBy { it.reactionKey?.takeIf { k -> k.isNotBlank() } ?: "👍" }
                    .eachCount().toList().sortedByDescending { it.second }.take(4)
            }
    }
    val listState = rememberLazyListState()
    var draft by rememberSaveable(roomId) { mutableStateOf("") }
    var panel by rememberSaveable(roomId) { mutableIntStateOf(0) } // 0 无 / 1 表情 / 2 更多
    var previewUrl by remember { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    var reply by rememberSaveable(roomId) { mutableStateOf<String?>(null) }
    val inputFocus = remember { FocusRequester() }
    var pending by remember(roomId) { mutableStateOf<Pair<Message, String>?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            repo.sendImage(roomId, uri, reply)
            reply = null
        }
    }

    // 退到后台（或跳去别的页面）就不算「正在看这个会话」：新消息要正常弹通知、保留未读
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(roomId, lifecycleOwner) {
        repo.openRoom(roomId)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> repo.openRoom(roomId)
                Lifecycle.Event.ON_STOP -> repo.closeRoom(roomId)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            repo.closeRoom(roomId)
        }
    }
    var lastSeen by rememberSaveable(roomId) { mutableStateOf<String?>(null) }
    val latest = msgs.lastOrNull { it.kind != "reaction" }
    LaunchedEffect(latest?.eventId) {
        if (latest != null && latest.eventId != lastSeen) {
            if (lastSeen == null || latest.sender == selfId || listState.firstVisibleItemIndex <= 1) {
                listState.scrollToItem(0)
            }
            lastSeen = latest.eventId
        }
    }
    BackHandler { if (panel != 0) panel = 0 else onBack() }

    Column(Modifier.fillMaxSize().background(WeColors.ChatBg).imePadding()) {
        WeTopBar(
            title = title,
            subtitle = subtitle,
            onBack = onBack,
            right = {
                Box(
                    Modifier.size(48.dp).clickable { onOpenInfo(roomId) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreHoriz,
                        contentDescription = "聊天信息",
                        tint = WeColors.TextPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        )

        if (room == null) {
            EmptyState("聊天不存在", "可能已被退出或删除", Modifier.weight(1f))
        } else {
            if (room.encrypted) {
                Banner(
                    "此聊天已开启端到端加密，当前版本无法解密消息。",
                    WeColors.WarnBg, WeColors.WarnText
                )
            }
            LazyColumn(
                // Anchor the newest row above the composer as the keyboard or panels resize it.
                reverseLayout = true,
                verticalArrangement = Arrangement.Top,
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                if (items.isEmpty() && roomId in messagesMap && !room.encrypted) {
                    item {
                        Box(Modifier.fillParentMaxHeight(0.65f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(
                                if (room.isDirect) "发条消息，和对方打个招呼吧" else "暂时没有消息",
                                color = WeColors.TextSecondary, fontSize = 14.sp
                            )
                        }
                    }
                }
                items(
                    items = items,
                    key = { item ->
                        when (item) {
                            is ChatItem.TimeMark -> "t:${item.ts}"
                            is ChatItem.System -> item.key
                            is ChatItem.Msg -> item.m.eventId
                        }
                    }
                ) { item ->
                    when (item) {
                        is ChatItem.TimeMark -> TimeSeparator(item.ts)
                        is ChatItem.System -> SystemLine(item.text)
                        is ChatItem.Msg -> {
                            val m = item.m
                            val mine = m.sender == selfId
                            MessageRow(
                                m = m,
                                mine = mine,
                                showName = !mine && isGroup,
                                avatarUrl = if (mine) session?.avatarUrl else repo.memberAvatar(roomId, m.sender),
                                reactions = reactions[m.eventId],
                                quote = quoteFor(roomId, m.relatesTo, byId[m.relatesTo], m.fallback, revision, m.eventId),
                                onAction = { action ->
                                    if (action == "引用回复") {
                                        reply = m.eventId
                                        panel = 0
                                        inputFocus.requestFocus()
                                    } else pending = m to action
                                },
                                onRetry = { repo.retryMessage(roomId, m.eventId) },
                                onImageClick = { previewUrl = it }
                            )
                        }
                    }
                }
                if (roomId in messagesMap) item(key = "history-control") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val local = history.size > historyLimit
                        when {
                            loadingHistory || fetching -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            !local && !more -> Text("已到最早的消息", fontSize = 12.sp, color = WeColors.TextHint)
                            else -> {
                                historyError?.let { Text(it, fontSize = 12.sp, color = WeColors.ErrorText) }
                                TextButton(onClick = {
                                    if (fetching) return@TextButton
                                    historyError = null
                                    if (local) {
                                        historyLimit += 300
                                    } else {
                                        fetching = true
                                        historyScope.launch {
                                            try {
                                                more = repo.loadOlderMessages(roomId)
                                                historyLimit += 100
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                historyError = e.message ?: "无法读取历史消息"
                                            } finally {
                                                fetching = false
                                            }
                                        }
                                    }
                                }) {
                                    Text(when {
                                        local -> "查看更早的本机消息"
                                        historyError != null -> "重试"
                                        else -> "加载更早的消息"
                                    })
                                }
                            }
                        }
                    }
                }
            }

            when (panel) {
                1 -> EmojiPanel(onPick = { draft += it })
                2 -> PlusPanel(onPickImage = {
                    panel = 0
                    picker.launch("image/*")
                })
            }

            reply?.let { id ->
                val target = quoteFor(roomId, id, byId[id], null, revision)
                ReplyBar(target ?: Quote("回复", "正在读取原消息…")) { reply = null }
            }
            InputBar(
                inputFocus = inputFocus,
                draft = draft,
                onDraft = { v ->
                    draft = v
                    if (v.isNotEmpty()) repo.notifyTyping(roomId)
                },
                panel = panel,
                onTogglePanel = { which ->
                    focus.clearFocus()
                    panel = if (panel == which) 0 else which
                },
                onFocus = { if (panel != 0) panel = 0 },
                onSend = {
                    val text = draft.trim()
                    if (text.isNotEmpty()) {
                        repo.sendText(roomId, text, reply)
                        reply = null
                        draft = ""
                    }
                }
            )
        }
    }

    pending?.let { (message, action) ->
        MessageActionDialog(message, action) {
            if (it && action in setOf("撤回", "删除") && reply == message.eventId) reply = null
            pending = null
        }
    }
    val pv = previewUrl
    if (pv != null) {
        ImagePreviewDialog(pv) { previewUrl = null }
    }
}

@Composable
private fun TimeSeparator(ts: Long) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(TimeFormat.chatTime(ts), fontSize = 12.sp, color = WeColors.TextHint)
    }
}

@Composable
private fun SystemLine(text: String) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 12.sp, color = WeColors.TextHint, textAlign = TextAlign.Center, lineHeight = 16.sp)
    }
}

@Composable
private fun MessageRow(
    m: Message,
    mine: Boolean,
    showName: Boolean,
    avatarUrl: String?,
    reactions: List<Pair<String, Int>>?,
    quote: Quote?,
    onAction: (String) -> Unit,
    onRetry: () -> Unit,
    onImageClick: (String) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top
    ) {
        if (!mine) {
            WeAvatar(url = avatarUrl, name = m.senderName, size = 40.dp)
            Spacer(Modifier.width(8.dp))
        }
        Column(
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
            modifier = Modifier.weight(1f, fill = false).widthIn(max = 320.dp)
        ) {
            if (showName) {
                Text(
                    text = m.senderName,
                    fontSize = 12.sp,
                    color = WeColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 2.dp, bottom = 3.dp)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (mine && (m.status == "sending" || m.status == "uploading")) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = WeColors.TextHint, strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                }
                if (mine && m.status == "failed") {
                    Box(
                        Modifier.size(48.dp).clickable(onClickLabel = "重新发送", onClick = onRetry),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("重试", color = WeColors.ErrorText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.width(6.dp))
                }
                MessageBubble(m, mine, quote, onAction, onImageClick)
            }
            if (m.edited) Text("已编辑", color = WeColors.TextHint, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
            if (!reactions.isNullOrEmpty()) {
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    reactions.forEach { (key, count) ->
                        Box(
                            Modifier.padding(end = 4.dp).clip(RoundedCornerShape(4.dp))
                                .background(Color.White).padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(if (count > 1) "$key $count" else key, fontSize = 12.sp, color = WeColors.TextSecondary)
                        }
                    }
                }
            }
        }
        if (mine) {
            Spacer(Modifier.width(8.dp))
            WeAvatar(url = avatarUrl, name = "我", size = 40.dp)
        }
    }
}

internal fun fileCardText(m: Message): String {
    val size = TimeFormat.fileSize(m.size)
    val name = m.filename ?: m.body
    return when (m.kind) {
        "video" -> "[视频] $name $size".trim()
        "audio" -> "[语音] $name $size".trim()
        else -> "[文件] $name $size".trim()
    }
}

@Composable
internal fun ImageBubble(m: Message) {
    val url = m.mediaUrl
    if (url.isNullOrBlank()) {
        Text("图片不可用", color = WeColors.TextSecondary, fontSize = 14.sp)
        return
    }
    val ratio = if (m.width > 0 && m.height > 0) (m.width.toFloat() / m.height.toFloat()).coerceIn(0.45f, 2.2f) else 4f / 3f
    val wDp = 168.dp
    val hDp = (168f / ratio).dp
    Box(
        Modifier.size(wDp, hDp).clip(RoundedCornerShape(6.dp)).background(WeColors.Divider),
        contentAlignment = Alignment.Center
    ) {
        MatrixImage(
            url = url,
            thumbPx = 480,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            placeholder = { CircularProgressIndicator(Modifier.size(20.dp), color = WeColors.TextHint, strokeWidth = 2.dp) }
        )
    }
}

@Composable
private fun InputBar(
    inputFocus: FocusRequester,
    draft: String,
    onDraft: (String) -> Unit,
    panel: Int,
    onTogglePanel: (Int) -> Unit,
    onFocus: () -> Unit,
    onSend: () -> Unit
) {
    Column(Modifier.fillMaxWidth().background(WeColors.BottomBar).navigationBarsPadding()) {
        HorizontalDivider(thickness = 0.6.dp, color = WeColors.Divider)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable { onTogglePanel(1) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Mood,
                    contentDescription = "表情",
                    tint = if (panel == 1) WeColors.Action else WeColors.TextPrimary,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
            BasicTextField(
                value = draft,
                onValueChange = onDraft,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(inputFocus)
                    .onFocusChanged { if (it.isFocused) onFocus() }
                    .heightIn(min = 48.dp, max = 110.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color.White)
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                textStyle = TextStyle(fontSize = 16.sp, color = WeColors.TextPrimary, lineHeight = 21.sp),
                cursorBrush = SolidColor(WeColors.Green),
                maxLines = 5,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                decorationBox = { inner ->
                    Box {
                        if (draft.isEmpty()) Text("发消息", color = WeColors.TextHint, fontSize = 16.sp)
                        inner()
                    }
                }
            )
            Spacer(Modifier.width(6.dp))
            if (draft.isNotBlank()) {
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(WeColors.Action)
                        .clickable(onClick = onSend)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("发送", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            } else {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable { onTogglePanel(2) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AddCircleOutline,
                        contentDescription = "更多",
                        tint = if (panel == 2) WeColors.Action else WeColors.TextPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        }
    }
}

private val EMOJIS = listOf(
    "😀", "😁", "😂", "🤣", "😊", "😇", "🙂", "🙃",
    "😉", "😍", "🥰", "😘", "😜", "🤪", "🤗", "🤔",
    "🤭", "🤫", "😐", "😴", "😪", "😭", "😢", "🥺",
    "😤", "😡", "🤯", "😱", "😨", "😰", "🥳", "😎",
    "🤓", "🧐", "👍", "👎", "👌", "✌️", "🤝", "👏",
    "🙏", "💪", "👀", "🎉", "🎊", "❤️", "💔", "🔥",
    "⭐", "🌙", "☀️", "🌸", "🍀", "🍉", "☕", "🍺",
    "🎵", "📷", "✅", "❌", "❓", "❗", "💯", "🌹"
)

@Composable
private fun EmojiPanel(onPick: (String) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(48.dp),
        modifier = Modifier.fillMaxWidth().height(200.dp).background(WeColors.BottomBar),
        contentPadding = PaddingValues(8.dp)
    ) {
        items(EMOJIS) { e ->
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp)).clickable { onPick(e) },
                contentAlignment = Alignment.Center
            ) {
                Text(e, fontSize = 24.sp)
            }
        }
    }
}

@Composable
private fun PlusPanel(onPickImage: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(132.dp).background(WeColors.BottomBar).padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Column(
            Modifier.width(64.dp).clickable(onClick = onPickImage),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Image,
                    contentDescription = "图片",
                    tint = WeColors.TextSecondary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(Modifier.height(4.dp))
            Text("图片", fontSize = 12.sp, color = WeColors.TextSecondary)
        }
    }
}

@Composable
private fun ImagePreviewDialog(url: String, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.Center
        ) {
            MatrixImage(
                url = url,
                thumbPx = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
                placeholder = { CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp) }
            )
        }
    }
}
