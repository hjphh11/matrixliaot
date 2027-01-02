package ink.qingwu.changting.ui

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.PhotoCamera
import ink.qingwu.changting.data.SavedItem
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.animation.core.animateDpAsState
import ui.feice.mochi.basic.MochiToastHost
import ui.feice.mochi.basic.rememberMochiToastState

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.gestures.animateScrollBy
import ink.qingwu.changting.data.GroupEntry
import androidx.lifecycle.compose.currentStateAsState
import ink.qingwu.changting.data.canForward
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import ink.qingwu.changting.data.Quote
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
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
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
fun ChatScreen(roomId: String, entry: GroupEntry?, locateEvent: String?, located: () -> Unit, onBack: () -> Unit, onOpenInfo: (String) -> Unit) {
    WithRecordingOverlay { ChatContent(roomId, entry, locateEvent, located, onBack, onOpenInfo) }
}

@Composable
private fun ChatContent(roomId: String, entry: GroupEntry?, locateEvent: String?, located: () -> Unit, onBack: () -> Unit, onOpenInfo: (String) -> Unit) {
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
    // Only reset navigation state on a fresh list selection. Keep drafts and info-page returns.
    val listState = key(entry?.visit) { rememberLazyListState() }
    var positioned by key(entry?.visit) { rememberSaveable(roomId) { mutableStateOf(false) } }
    var unreadMarker by key(entry?.visit) { rememberSaveable(roomId) { mutableStateOf<String?>(null) } }
    var consumed by key(entry?.visit) { rememberSaveable(roomId) { mutableStateOf(false) } }
    var locating by remember(entry) { mutableStateOf(false) }
    var retry by remember(entry) { mutableStateOf(false) }
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var editor by rememberSaveable(roomId, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val draft = editor.text
    fun replaceDraft(value: String) { editor = TextFieldValue(value, TextRange(value.length)) }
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
    val lifecycle by lifecycleOwner.lifecycle.currentStateAsState()
    val latest = msgs.lastOrNull { it.kind != "reaction" }
    val unread = room?.unread ?: 0
    // Capture the old layout before LazyColumn preserves its former first key on insertion.
    val follow = remember(latest?.eventId) {
        positioned && !locating && lifecycle == Lifecycle.State.RESUMED && !listState.canScrollBackward &&
            !listState.isScrollInProgress && listState.layoutInfo.visibleItemsInfo.isNotEmpty()
    }
    var handledHead by remember(roomId) { mutableStateOf<String?>(null) }
    LaunchedEffect(roomId in messagesMap, latest?.eventId, unread, lifecycle, locateEvent, room?.lastEventId) {
        if (roomId !in messagesMap || room == null || lifecycle != Lifecycle.State.RESUMED || locateEvent != null)
            return@LaunchedEffect
        if (!positioned) {
            if (entry == null && unread > 0 && items.isNotEmpty() && !listState.isScrollInProgress) {
                var remaining = unread
                val index = items.indexOfFirst {
                    it is ChatItem.Msg && it.m.sender != selfId && --remaining == 0
                }
                listState.scrollToItem(if (index < 0) items.lastIndex else minOf(items.lastIndex, index + 1))
            }
            positioned = true
        }
        if (handledHead != latest?.eventId && latest != null) {
            handledHead = latest.eventId
            if (!locating && !listState.isScrollInProgress && (follow || latest.sender == selfId && latest.status == "sending"))
                listState.scrollToItem(0)
        }
        if (unread > 0 || room.highlight > 0 || room.mentioned) {
            snapshotFlow {
                !listState.isScrollInProgress && !listState.canScrollBackward &&
                    (items.isEmpty() || listState.layoutInfo.visibleItemsInfo.any { it.index == 0 })
            }.collect { bottom ->
                if (bottom) {
                    kotlinx.coroutines.delay(350)
                    if (!listState.canScrollBackward && !listState.isScrollInProgress)
                        repo.readVisible(roomId, room.lastEventId)
                }
            }
        }
    }
    val context = LocalContext.current
    val toast = rememberMochiToastState()
    val mochi = useMochi
    fun notifyUser(message: String) {
        if (mochi) toast.show(message) else Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
    val feedback by repo.actionMessage.collectAsStateWithLifecycle()
    LaunchedEffect(feedback) {
        feedback?.let {
            notifyUser(it)
            repo.actionMessage.compareAndSet(it, null)
        }
    }
    var merged by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf(false) }
    var voice by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(ime, density) {
        var hadKeyboard = false
        snapshotFlow { ime.getBottom(density) > 0 }.collect { visible ->
            if (hadKeyboard && !visible && panel == 0) focus.clearFocus()
            hadKeyboard = visible
        }
    }
    var mentions by rememberSaveable(roomId) { mutableStateOf(arrayListOf<String>()) }
    var savedPicker by rememberSaveable(roomId) { mutableStateOf(false) }
    var cameraPath by rememberSaveable(roomId) { mutableStateOf<String?>(null) }
    var documentUrl by rememberSaveable(roomId) { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = cameraPath?.let { File(it) }
        cameraPath = null
        if (file != null) {
            if (ok && file.length() > 0) {
                repo.sendImage(roomId, FileProvider.getUriForFile(context, context.packageName + ".updates", file), reply, file)
                reply = null
            } else file.delete()
        }
    }
    fun takePhoto() {
        try {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val file = File.createTempFile("photo_", ".jpg", dir)
            cameraPath = file.absolutePath
            camera.launch(FileProvider.getUriForFile(context, context.packageName + ".updates", file))
        } catch (_: Exception) {
            cameraPath?.let { File(it).delete() }
            cameraPath = null
            notifyUser("无法打开系统相机")
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) takePhoto() else notifyUser("未获得相机权限，无法拍照")
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { repo.sendFile(roomId, uri, reply); reply = null }
    }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { dest ->
        val url = documentUrl
        documentUrl = null
        if (dest != null && url != null) historyScope.launch {
            try { repo.saveDocument(url, dest); notifyUser("文件已保存") }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { notifyUser("文件保存失败") }
        }
    }
    fun sendItem(item: SavedItem) {
        savedPicker = false
        historyScope.launch {
            try { repo.sendSaved(roomId, item); notifyUser("已发送") }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { notifyUser(e.message ?: "发送失败") }
        }
    }
    if (savedPicker) ToolPage({ savedPicker = false }, "发送收藏") {
        FavoritesPage(send = ::sendItem)
    }
    var selection by remember(roomId) { mutableStateOf(emptySet<String>()) }
    val selecting = selection.isNotEmpty()
    var forward by remember(roomId) { mutableStateOf<List<Message>?>(null) }
    var jump by remember(roomId) { mutableStateOf<Pair<String?, String>?>(null) }
    var highlight by remember(roomId) { mutableStateOf<String?>(null) }
    var searchText by remember { mutableStateOf("") }
    var reminder by remember { mutableStateOf<Message?>(null) }
    var reading by remember { mutableStateOf<List<String>?>(null) }
    reminder?.let { ReminderDialog(it, { reminder = null }, ::notifyUser) }
    LaunchedEffect(lifecycle) { if (lifecycle != Lifecycle.State.RESUMED) reading = null }
    if (search) HistorySearch(roomId, { search = false }, searchText) {
        search = false
        jump = it.eventId to it.eventId
    }
    LaunchedEffect(locateEvent, roomId in messagesMap) {
        if (locateEvent != null && roomId in messagesMap) { jump = locateEvent to locateEvent; located() }
    }
    val pins by repo.pinnedEvents.collectAsStateWithLifecycle()
    val pinned = pins[roomId].orEmpty()
    var mayPin by remember(roomId) { mutableStateOf(false) }
    LaunchedEffect(roomId, isGroup, selfId) {
        if (isGroup) {
            runCatching { repo.refreshPins(roomId) }
            mayPin = runCatching { repo.access(roomId).allowed(selfId, "m.room.pinned_events") }.getOrDefault(false)
        }
    }
    val currentItems by rememberUpdatedState(items)
    LaunchedEffect(locating, dragged, jump) {
        if (!locating || entry == null) return@LaunchedEffect
        if (dragged || jump != null) {
            locating = false
            return@LaunchedEffect
        }
        try {
            kotlinx.coroutines.withTimeoutOrNull(30000) {
                val id = unreadMarker ?: repo.firstUnread(entry)
                unreadMarker = id
                val depth = repo.locateMessage(roomId, id)
                if (depth + 30 > historyLimit) historyLimit = depth + 300
                // Reverse layout measures offsets from the bottom. Wait for the marked row
                // to be measured, then align its top just inside the viewport.
                val index = snapshotFlow {
                    currentItems.indexOfFirst { it is ChatItem.Msg && it.m.eventId == id }
                }.first { it >= 0 }
                val viewport = listState.layoutInfo.viewportEndOffset
                // Approach from below, without scrolling a full screen past the marker.
                listState.animateScrollToItem(index, -viewport * 9 / 10)
                if (listState.layoutInfo.visibleItemsInfo.none { it.key == id }) {
                    // A live insertion can shift the index during the animation.
                    val updated = currentItems.indexOfFirst { it is ChatItem.Msg && it.m.eventId == id }
                    check(updated >= 0)
                    listState.animateScrollToItem(updated, -viewport * 9 / 10)
                }
                val layout = listState.layoutInfo
                val row = layout.visibleItemsInfo.first { it.key == id }
                listState.animateScrollBy((row.offset + row.size - layout.viewportEndOffset + layout.beforeContentPadding).toFloat())
                check(listState.layoutInfo.visibleItemsInfo.any { it.key == id })
                consumed = true
            } ?: error("查找超时")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            retry = true
        } finally {
            locating = false
        }
    }
    LaunchedEffect(jump) {
        highlight = null
        val source = jump ?: return@LaunchedEffect
        try {
            val id = source.first ?: repo.restoreLegacyReply(roomId, source.second) ?: error("原消息不可用")
            if (id !in byId) {
                val depth = kotlinx.coroutines.withTimeoutOrNull(30000) { repo.locateMessage(roomId, id) }
                    ?: error("查找超时，请重试")
                historyLimit = maxOf(historyLimit, depth + 30)
            }
            val index = kotlinx.coroutines.withTimeoutOrNull(3000) {
                snapshotFlow { currentItems.indexOfFirst { it is ChatItem.Msg && it.m.eventId == id } }
                    .first { it >= 0 }
            } ?: error("原消息不可用")
            listState.scrollToItem(index, -listState.layoutInfo.viewportSize.height / 3)
            highlight = id
            delay(1500)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Toast.makeText(context, e.message ?: "原消息不可用", Toast.LENGTH_SHORT).show() }
        finally { if (jump == source) jump = null }
    }
    fun navigateBack() {
        when {
            selecting -> selection = emptySet()
            panel != 0 -> { panel = 0; focus.clearFocus(); keyboard?.hide() }
            else -> { focus.clearFocus(); keyboard?.hide(); onBack() }
        }
    }
    val gesture = backGesture(!selecting && panel == 0, ::navigateBack)
    BackHandler(selecting || panel != 0, ::navigateBack)

    Column(Modifier.fillMaxSize().then(gesture).background(WeColors.ChatBg)) {
        WeTopBar(
            wideActions = !selecting,
            title = if (selecting) "已选择 ${selection.size} 条" else if (room?.encrypted == true) "🔒 $title" else title,
            subtitle = if (selecting) null else subtitle,
            onBack = ::navigateBack,
            right = {
                if (selecting) AppTextButton(onClick = { selection = emptySet() }) { Text("取消") }
                else {
                    SearchToggle(false) { focus.clearFocus(); panel = 0; searchText = ""; search = true }
                    AppIconButton({ panel = 0; focus.clearFocus(); keyboard?.hide(); onOpenInfo(roomId) }) {
                        Icon(
                            imageVector = Icons.Filled.MoreHoriz,
                            contentDescription = "聊天信息",
                            tint = WeColors.TextPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        )

        if (room == null) {
            EmptyState("聊天不存在", "可能已被退出或删除", Modifier.weight(1f))
        } else {
            reading?.let { ContinuousReader(it, { reading = null }, ::notifyUser) }
            if (isGroup && pinned.isNotEmpty()) PinStrip(roomId, pinned, byId, revision) { jump = it to it }
            if (jump != null && highlight == null) {
                AppTextButton(onClick = { jump = null }, modifier = Modifier.fillMaxWidth()) { Text("正在查找原消息 · 取消") }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                val background = chatBackground(roomId, isGroup)
                val onWhite = background == WHITE_BACKGROUND
                val hint = if (onWhite) Color(0xFF62626A) else WeColors.TextHint
                val secondary = if (onWhite) hint else WeColors.TextSecondary
                LazyColumn(
                    // Anchor the newest row above the composer as the keyboard or panels resize it.
                    reverseLayout = true,
                    verticalArrangement = Arrangement.Top,
                    state = listState,
                    modifier = Modifier.fillMaxSize().then(backdrop(background)).pointerInput(roomId) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            focus.clearFocus()
                            panel = 0
                        }
                    },
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    if (items.isEmpty() && roomId in messagesMap && !room.encrypted) {
                        item {
                            EmptyState("暂时没有消息", null, Modifier.fillParentMaxHeight())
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
                            is ChatItem.TimeMark -> TimeSeparator(item.ts, hint)
                            is ChatItem.System -> SystemLine(item.text, hint)
                            is ChatItem.Msg -> {
                                val m = item.m
                                val mine = m.sender == selfId
                                MessageRow(
                                    m = m,
                                    mine = mine,
                                    secondary = secondary,
                                    hint = hint,
                                    showName = !mine && isGroup,
                                    avatarUrl = if (mine) session?.avatarUrl else repo.memberAvatar(roomId, m.sender),
                                    reactions = reactions[m.eventId],
                                    quote = quoteFor(roomId, m.relatesTo, byId[m.relatesTo], m.fallback, revision, m.eventId),
                                    pinLabel = if (!mayPin) null else if (m.eventId in pinned) "取消置顶" else "置顶",
                                    selecting = selecting,
                                    selected = m.eventId in selection,
                                    highlighted = highlight == m.eventId,
                                    jump = { jump = m.relatesTo to m.eventId },
                                    onAction = { action ->
                                        if (action == "提醒") reminder = m
                                        else if (action == "连续朗读") reading = msgs.dropWhile { it.eventId != m.eventId }
                                            .filter { !it.redacted && it.kind in setOf("text", "notice", "emote") && it.body.isNotBlank() }
                                            .map { it.body }
                                        else if (action == "搜一搜") {
                                            searchText = m.body.take(80)
                                            search = true
                                        } else if (action == "提及") {
                                            val label = "@" + m.senderName.ifBlank { m.sender.substringAfter('@').substringBefore(':') }
                                            val before = draft.take(editor.selection.min)
                                            val after = draft.drop(editor.selection.max).trimStart(' ')
                                            val prefix = before + (if (before.isNotEmpty() && !before.last().isWhitespace()) " " else "") + label + " "
                                            editor = TextFieldValue(prefix + after, TextRange(prefix.length))
                                            mentions = ArrayList(mentions + listOf(label, m.sender))
                                            panel = 0
                                            voice = false
                                            historyScope.launch { withFrameNanos { }; inputFocus.requestFocus(); keyboard?.show() }
                                        } else if (action == "收藏" || action == "添加表情") {
                                            historyScope.launch {
                                                try {
                                                    repo.collectMessage(m, action == "添加表情")
                                                    notifyUser(if (action == "收藏") "已加入收藏" else "已添加到表情包")
                                                } catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { notifyUser(e.message ?: "收藏失败") }
                                            }
                                        } else if (action == "保存文件") {
                                            documentUrl = m.mediaUrl
                                            if (m.mediaUrl != null) saveFile.launch((m.filename ?: m.body).substringAfterLast('/').ifBlank { "附件" })
                                        } else if (action == "置顶" || action == "取消置顶") {
                                            historyScope.launch {
                                                try { repo.pinEvent(roomId, m.eventId, action == "置顶") }
                                                catch (e: Exception) {
                                                    Toast.makeText(context, "操作失败，请检查群权限及网络", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        } else if (action == "多选" && m.canForward()) {
                                            focus.clearFocus()
                                            panel = 0
                                            selection = if (m.eventId in selection) selection - m.eventId else selection + m.eventId
                                        } else if (action == "转发") { merged = false; forward = listOf(m) }
                                        else if (action == "引用") {
                                            reply = m.eventId
                                            panel = 0
                                            voice = false
                                            historyScope.launch { withFrameNanos { }; inputFocus.requestFocus(); keyboard?.show() }
                                        } else if (action != "多选") pending = m to action
                                    },
                                    onRetry = { repo.retryMessage(roomId, m.eventId) },
                                    onImageClick = { previewUrl = it }
                                )
                                // reverseLayout places the last child above the message.
                                if (m.eventId == unreadMarker) {
                                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                        Text("——  以下是新消息  ——", color = WeColors.Action, fontSize = 14.sp)
                                    }
                                }
                            }
                        }
                    }
                    if (roomId in messagesMap) item(key = "history-control") {
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val local = history.size > historyLimit
                            when {
                                loadingHistory || fetching -> AppSpinner(Modifier.size(20.dp), strokeWidth = 2.dp)
                                !local && !more -> Text("已到最早的消息", fontSize = 12.sp, color = hint)
                                else -> {
                                    historyError?.let { Text(it, fontSize = 12.sp, color = WeColors.ErrorText) }
                                    AppTextButton(onClick = {
                                        if (fetching) return@AppTextButton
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

                if (entry != null && entry.count > 0 && positioned && !consumed && jump == null) {
                    Row(Modifier.align(Alignment.TopEnd).padding(top = 12.dp)
                        .clip(RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp))
                        .background(WeColors.ListBg).clickable(enabled = !locating && !dragged && !fetching) {
                            retry = false
                            locating = true
                        }.padding(horizontal = 15.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.ArrowUpward, "定位第一条未读消息", Modifier.size(20.dp), tint = WeColors.Action)
                        Spacer(Modifier.width(5.dp))
                        Text(when {
                            locating -> "正在定位…"
                            retry -> "加载失败，点击重试"
                            else -> "${entry.count} 条新消息"
                        }, color = WeColors.Action, fontSize = 15.sp)
                    }
                }
                if ((unread > 0 || isGroup) && positioned && listState.canScrollBackward && !locating && jump == null) {
                    Row(Modifier.align(if (isGroup) Alignment.BottomEnd else Alignment.TopEnd).padding(vertical = 12.dp)
                        .clip(RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp))
                        .background(WeColors.ListBg).clickable { historyScope.launch { listState.animateScrollToItem(0) } }
                        .padding(horizontal = 15.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.ArrowDownward, "跳到最新消息", Modifier.size(20.dp), tint = WeColors.Action)
                        Spacer(Modifier.width(5.dp))
                        Text(if (unread > 0) "$unread 条新消息" else "回到最新", color = WeColors.Action, fontSize = 15.sp)
                    }
                }
            }
            if (selecting) {
                Row(Modifier.fillMaxWidth().background(WeColors.BottomBar).navigationBarsPadding()) {
                    listOf("逐条转发", "合并转发").forEachIndexed { index, label ->
                        AppTextButton(modifier = Modifier.weight(1f),
                        onClick = {
                            val chosen = msgs.filter { it.eventId in selection && it.canForward() }
                            if (chosen.size == selection.size) { merged = index == 1; forward = chosen }
                            else {
                                selection = chosen.map { it.eventId }.toSet()
                                Toast.makeText(context, "已移除不可用消息，请重新确认", Toast.LENGTH_SHORT).show()
                            }
                        }) { Text(label, color = WeColors.Action) }
                    }
                }
            } else {
                reply?.let { id ->
                    val target = quoteFor(roomId, id, byId[id], null, revision)
                    ReplyBar(target ?: Quote("回复", "正在读取原消息…")) { reply = null }
                }
                val token = draft.substringAfterLast(' ').substringAfterLast('\n')
                if (isGroup && !voice && panel == 0 && token.startsWith("@") && token.length <= 64) {
                    val members by repo.roomMembers.collectAsStateWithLifecycle()
                    LaunchedEffect(roomId) {
                        if (members[roomId] == null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            repo.loadRoomMembers(roomId)
                        }
                    }
                    val matches = members[roomId].orEmpty().filter {
                        it.userId != selfId && (it.displayName.contains(token.drop(1), true) || it.userId.contains(token, true))
                    }
                    if (matches.isNotEmpty()) LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 156.dp).background(WeColors.ListBg)
                    ) {
                        items(matches, key = { it.userId }) { member ->
                            val name = member.displayName.ifBlank { member.userId.removePrefix("@") }
                            DetailRow(name, member.userId) {
                                val label = if (matches.count { it.displayName == name } > 1) member.userId else "@$name"
                                replaceDraft(draft.dropLast(token.length) + label + " ")
                                mentions = ArrayList(mentions + listOf(label, member.userId))
                            }
                        }
                    }
                }
                InputBar(
                    inputFocus = inputFocus,
                    voice = voice,
                    transcript = { replaceDraft(draft + it); voice = false },
                    onVoice = { bytes, duration -> repo.sendVoice(roomId, bytes, duration, reply); reply = null },
                    toggleVoice = {
                        voice = !voice
                        panel = 0
                        if (voice) focus.clearFocus()
                        else historyScope.launch { withFrameNanos { }; inputFocus.requestFocus(); keyboard?.show() }
                    },
                    editor = editor,
                    onDraft = { value ->
                        editor = value
                        val v = value.text
                        if (mentions.isNotEmpty()) mentions = ArrayList(mentions.chunked(2).filter { it[0] in v }.flatten())
                        if (v.isNotEmpty()) repo.notifyTyping(roomId)
                    },
                    panel = panel,
                    onTogglePanel = { which ->
                        voice = false
                        focus.clearFocus()
                        keyboard?.hide()
                        panel = if (panel == which) 0 else which
                        if (which == 1 && panel == 0) historyScope.launch {
                            withFrameNanos { }; inputFocus.requestFocus(); keyboard?.show()
                        }
                    },
                    onFocus = { if (panel != 0) panel = 0 },
                    onSend = {
                        val text = draft.trim()
                        if (text.isNotEmpty()) {
                            val ids = mentions.chunked(2).filter { it.size == 2 && (text.endsWith(it[0]) || it[0] + " " in text || it[0] + "\n" in text) }.map { it[1] }.toSet()
                            repo.sendText(roomId, text, reply, ids)
                            mentions = arrayListOf()
                            reply = null
                            replaceDraft("")
                        }
                    }
                )
                Box(Modifier.fillMaxWidth().background(WeColors.BottomBar)) {
                    Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.ime.union(WindowInsets.navigationBars)))
                    AnimatedContent(panel, transitionSpec = {
                        (slideInVertically(tween(220)) { it } + fadeIn(tween(150))) togetherWith
                            (slideOutVertically(tween(180)) { it } + fadeOut(tween(150))) using
                            SizeTransform(clip = true) { _, _ -> tween(220) }
                    }, label = "聊天面板") { tray ->
                        when (tray) {
                            1 -> EmojiPanel(::sendItem, { replaceDraft(draft + it) }, {
                                if (draft.isNotEmpty()) {
                                    val iterator = android.icu.text.BreakIterator.getCharacterInstance()
                                    iterator.setText(draft)
                                    replaceDraft(draft.take(iterator.preceding(draft.length).coerceAtLeast(0)))
                                }
                            })
                            2 -> PlusPanel(
                                image = { panel = 0; picker.launch("image/*") },
                                video = { panel = 0; files.launch(arrayOf("video/*")) },
                                file = { panel = 0; files.launch(arrayOf("*/*")) },
                                favorite = { panel = 0; savedPicker = true },
                                camera = {
                                    panel = 0
                                    if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                        takePhoto()
                                    } else cameraPermission.launch(Manifest.permission.CAMERA)
                                }
                            )
                            else -> Spacer(Modifier.fillMaxWidth().height(0.dp))
                        }
                    }
                }
            }
        }
    }

    if (mochi) MochiToastHost(toast)
    forward?.let { batch ->
        ForwardDialog(batch, merged) { done ->
            forward = null
            if (done) selection = emptySet()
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
private fun TimeSeparator(ts: Long, hint: Color) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(TimeFormat.chatTime(ts), fontSize = 12.sp, color = hint)
    }
}

@Composable
private fun SystemLine(text: String, hint: Color) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 12.sp, color = hint, textAlign = TextAlign.Center, lineHeight = 16.sp)
    }
}

@Composable
private fun MessageRow(
    m: Message,
    mine: Boolean,
    secondary: Color,
    hint: Color,
    showName: Boolean,
    avatarUrl: String?,
    reactions: List<Pair<String, Int>>?,
    quote: Quote?,
    pinLabel: String?,
    selecting: Boolean,
    selected: Boolean,
    highlighted: Boolean,
    jump: () -> Unit,
    onAction: (String) -> Unit,
    onRetry: () -> Unit,
    onImageClick: (String) -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (highlighted) Color(0x66FFCB42) else if (selected) WeColors.Action.copy(alpha = .14f) else Color.Transparent)
            .then(if (selecting && m.canForward()) Modifier.clickable { onAction("多选") } else Modifier)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top
    ) {
        if (selecting) {
            AppCheckbox(selected, null, enabled = m.canForward(), modifier = Modifier.size(40.dp))
        }
        if (!mine) {
            WeAvatar(url = avatarUrl, name = m.senderName, size = 40.dp,
                modifier = if (selecting) Modifier else Modifier.combinedClickable(
                    onLongClickLabel = "提及", onLongClick = { onAction("提及") },
                    onClick = {}
                ))
            Spacer(Modifier.width(8.dp))
        }
        Column(
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
            modifier = Modifier.weight(1f, fill = selecting && mine).widthIn(max = 320.dp)
        ) {
            val mentioned = !mine && LocalRepo.current.session.value?.userId in m.mentionIds
            if (showName || mentioned) {
                Text(
                    text = if (mentioned) "${m.senderName}  @了你" else m.senderName,
                    fontSize = if (mentioned) 14.sp else 12.sp,
                    color = if (mentioned) WeColors.ErrorText else secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 2.dp, bottom = 3.dp)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (mine && (m.status == "sending" || m.status == "uploading")) {
                    AppSpinner(Modifier.size(16.dp), color = hint, strokeWidth = 2.dp)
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
                MessageBubble(m, mine, quote, pinLabel, selecting, jump, onAction, onImageClick)
            }
            if (m.edited) Text("已编辑", color = hint, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
            if (!reactions.isNullOrEmpty()) {
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    reactions.forEach { (key, count) ->
                        Box(
                            Modifier.padding(end = 4.dp).clip(RoundedCornerShape(12.dp))
                                .background(WeColors.ListBg).padding(horizontal = 6.dp, vertical = 2.dp)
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
    if (m.kind == "sticker") {
        MatrixImage(url, Modifier.size(124.dp), original = true, contentScale = ContentScale.Fit) {
            AppSpinner(Modifier.size(20.dp), color = WeColors.TextHint, strokeWidth = 2.dp)
        }
        return
    }
    val wDp = 168.dp
    val hDp = (168f / ratio).dp
    Box(
        Modifier.size(wDp, hDp).clip(RoundedCornerShape(if (useMochi) 16.dp else 6.dp)).background(WeColors.Divider),
        contentAlignment = Alignment.Center
    ) {
        MatrixImage(
            url = url,
            thumbPx = 480,
            original = m.mime.isNullOrBlank() || m.mime.equals("image/gif", true) || m.filename?.endsWith(".gif", true) == true,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            placeholder = { AppSpinner(Modifier.size(20.dp), color = WeColors.TextHint, strokeWidth = 2.dp) }
        )
    }
}

@Composable
private fun InputBar(
    inputFocus: FocusRequester,
    voice: Boolean,
    toggleVoice: () -> Unit,
    transcript: (String) -> Unit,
    onVoice: (ByteArray, Long) -> Unit,
    editor: TextFieldValue,
    onDraft: (TextFieldValue) -> Unit,
    panel: Int,
    onTogglePanel: (Int) -> Unit,
    onFocus: () -> Unit,
    onSend: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(WeColors.BottomBar)) {
        WeDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ComposerButton(toggleVoice) {
                Icon(if (voice) Icons.Outlined.Keyboard else Icons.Outlined.VolumeUp,
                    if (voice) "切换键盘" else "语音输入", Modifier.size(27.dp).border(1.7.dp, WeColors.TextPrimary, CircleShape).padding(4.dp))
            }
            val draft = editor.text
            val field = Modifier.weight(1f).padding(horizontal = 6.dp).clip(RoundedCornerShape(14.dp))
                .background(if (LocalDark.current) Color(0xFF303136) else Color(0xFFF0F2F5))
                .border(1.dp, WeColors.TextPrimary.copy(alpha = .22f), RoundedCornerShape(14.dp))
            if (voice) VoiceButton(field, transcript, onVoice)
            else Box(field) {
                BasicTextField(
                    value = editor,
                    onValueChange = onDraft,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(inputFocus)
                        .onFocusChanged { focused = it.isFocused; if (focused) onFocus() }
                        .heightIn(min = 44.dp, max = 110.dp)
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                    textStyle = TextStyle(fontSize = 16.sp, color = WeColors.TextPrimary, lineHeight = 21.sp),
                    cursorBrush = SolidColor(WeColors.Green),
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty() && focused) Text("发消息", color = WeColors.TextHint, fontSize = 16.sp)
                            inner()
                        }
                    }
                )
                if (!focused && draft.isEmpty()) VoiceButton(Modifier.fillMaxWidth(), transcript, onVoice) {
                    inputFocus.requestFocus()
                }
            }
            ComposerButton({ onTogglePanel(1) }) {
                Icon(if (panel == 1) Icons.Outlined.Keyboard else Icons.Outlined.Mood,
                    if (panel == 1) "切换键盘" else "表情",
                    if (panel == 1) Modifier.size(27.dp).border(1.7.dp, WeColors.TextPrimary, CircleShape).padding(4.dp)
                    else Modifier.size(31.dp))
            }
            if (!voice && draft.isNotBlank()) {
                AppButton(onClick = onSend) {
                    Text("发送", color = Color.White)
                }
            } else {
                ComposerButton(onClick = { onTogglePanel(2) }) {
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
private fun EmojiPanel(send: (SavedItem) -> Unit, onPick: (String) -> Unit, erase: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("emoji", 0) }
    var recent by remember { mutableStateOf(prefs.getString("recent", "").orEmpty().split(" ").filter { it.isNotBlank() }) }
    var favorites by remember { mutableStateOf(prefs.getString("favorites", "").orEmpty().split(" ").filter { it.isNotBlank() }) }
    var category by remember { mutableIntStateOf(prefs.getInt("category", 0).coerceIn(0, 4)) }
    LaunchedEffect(category) { prefs.edit().putInt("category", category).apply() }
    var search by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val tags = remember {
        ("开心笑 露齿笑 笑哭 大笑 微笑 天使 微笑 倒脸 眨眼 喜欢爱心 爱心 亲亲 吐舌 鬼脸 拥抱 思考 " +
            "偷笑 嘘 无语 睡觉 困 大哭 流泪 委屈 哼 生气 爆炸 惊讶 冷汗 害怕 庆祝 酷 " +
            "眼镜 研究 点赞 差评 好 胜利 握手 鼓掌 谢谢 加油 看眼睛 礼花 彩球 爱心 伤心 火 " +
            "星星 月亮 太阳 花 好运 西瓜 咖啡 啤酒 音乐 相机 成功 错误 问号 感叹 满分 玫瑰花").split(" ")
    }
    val groups = listOf(EMOJIS, favorites, EMOJIS.subList(34, 43), EMOJIS.drop(43))
    val labels = listOf("所有表情", "收藏", "手势", "生活")
    val stickers = savedItems(true)
    val packs = remember(stickers) { stickers.chunked(24) }
    val library = LocalRepo.current.library
    var expanded by remember { mutableStateOf(false) }
    val screen = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp
    val height by animateDpAsState(when {
        search -> minOf(156.dp, screen * .24f)
        expanded -> screen * .60f
        else -> minOf(260.dp, screen * .35f)
    }, label = "表情高度")
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().background(WeColors.BottomBar).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIconButton({ search = !search; query = ""; focus.clearFocus() }) {
                Icon(Icons.Outlined.Search, "搜索表情", tint = if (search) WeColors.Action else WeColors.TextPrimary)
            }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(4 + maxOf(1, packs.size)) { index ->
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (!search && category == index) WeColors.ActionSurface else Color.Transparent)
                        .clickable { category = index; search = false; query = ""; focus.clearFocus() }, contentAlignment = Alignment.Center) {
                        when (index) {
                            0 -> Icon(Icons.Outlined.Mood, "所有表情", tint = if (category == index) WeColors.Action else WeColors.TextPrimary)
                            1 -> Icon(Icons.Outlined.FavoriteBorder, "收藏")
                            2, 3 -> Text(if (index == 2) "👌" else "🌹", fontSize = 22.sp)
                            else -> {
                                val cover = packs.getOrNull(index - 4)?.firstOrNull()
                                if (cover == null) Icon(Icons.Outlined.Collections, "表情包")
                                else coil.compose.AsyncImage(library.attachment(cover), "表情包 ${index - 3}", Modifier.size(32.dp))
                            }
                        }
                    }
                }
            }
            AppIconButton(erase) { Icon(Icons.AutoMirrored.Outlined.Backspace, "退格") }
        }
        if (!search) Box(Modifier.fillMaxWidth().height(24.dp)
            .pointerInput(Unit) {
                var delta = 0f
                detectVerticalDragGestures(onDragStart = { delta = 0f }, onDragEnd = {
                    if (kotlin.math.abs(delta) > 12.dp.toPx()) expanded = delta < 0
                }) { change, dy -> change.consume(); delta += dy }
            }.clickable { expanded = !expanded }, contentAlignment = Alignment.Center) {
            Spacer(Modifier.size(38.dp, 4.dp).background(WeColors.TextSecondary.copy(alpha = .55f), CircleShape))
        }
        if (search) SearchField(query, "搜索表情") { query = it }
        WeDivider()
        val visibleCategory = category.coerceAtMost(3 + maxOf(1, packs.size))
        key(visibleCategory, search, query) {
            val cell = (44f * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
            if (visibleCategory == 1 && !search) Column(Modifier.height(height)) {
                if (favorites.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    favorites.forEach { emoji ->
                        Box(Modifier.size(cell).combinedClickable(onClick = { onPick(emoji) }, onLongClick = {
                            favorites = favorites - emoji
                            prefs.edit().putString("favorites", favorites.joinToString(" ")).apply()
                        }), contentAlignment = Alignment.Center) { Text(emoji, fontSize = 25.sp) }
                    }
                }
                StickerPanel(send, stickers, if (favorites.isEmpty()) height else (height - cell).coerceAtLeast(1.dp))
            }
            else if (visibleCategory >= 4 && !search) StickerPanel(send, packs.getOrNull(visibleCategory - 4).orEmpty(), height)
            else LazyVerticalGrid(columns = GridCells.Adaptive(cell), modifier = Modifier.fillMaxWidth().height(height),
                contentPadding = PaddingValues(horizontal = 8.dp)) {
                fun section(title: String, list: List<String>) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Text(title, Modifier.padding(8.dp), color = WeColors.TextSecondary, fontSize = 13.sp)
                    }
                    items(list) { emoji ->
                        Box(Modifier.height(cell).combinedClickable(onLongClick = {
                            val remove = emoji in favorites
                            favorites = if (remove) favorites - emoji else favorites + emoji
                            prefs.edit().putString("favorites", favorites.joinToString(" ")).apply()
                            Toast.makeText(context, if (remove) "已取消收藏" else "已收藏", Toast.LENGTH_SHORT).show()
                        }, onClick = {
                            recent = (listOf(emoji) + recent).distinct().take(8)
                            prefs.edit().putString("recent", recent.joinToString(" ")).apply()
                            onPick(emoji)
                        }), contentAlignment = Alignment.Center) { Text(emoji, fontSize = 25.sp, lineHeight = 34.sp, maxLines = 1) }
                    }
                }
                if (search) {
                    val matches = EMOJIS.filterIndexed { index, emoji ->
                        emoji.contains(query.trim()) || tags.getOrNull(index)?.contains(query.trim()) == true
                    }
                    section(if (matches.isEmpty()) "未找到表情" else "搜索结果", matches)
                } else if (visibleCategory in groups.indices) {
                    if (visibleCategory == 0 && recent.isNotEmpty()) section("最近使用", recent)
                    section(if (visibleCategory == 1 && favorites.isEmpty()) "暂无收藏" else labels[visibleCategory], groups[visibleCategory])
                }
            }
        }
    }
}

@Composable
private fun PlusPanel(image: () -> Unit, video: () -> Unit, camera: () -> Unit, file: () -> Unit, favorite: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(WeColors.BottomBar).navigationBarsPadding().padding(vertical = 16.dp)) {
        listOf(
            Triple("图片", Icons.Outlined.Image, image),
            Triple("视频", androidx.compose.material.icons.Icons.Outlined.Videocam, video),
            Triple("拍照", Icons.Outlined.PhotoCamera, camera),
            Triple("文件", Icons.Outlined.InsertDriveFile, file),
            Triple("收藏", Icons.Outlined.StarOutline, favorite)
        ).forEach { (label, icon, action) ->
            Column(Modifier.weight(1f).then(if (useMochi) Modifier else Modifier.clickable(onClick = action)), horizontalAlignment = Alignment.CenterHorizontally) {
                if (useMochi) ui.feice.mochi.basic.MochiIconButton(action, Modifier.size(48.dp),
                    style = ui.feice.mochi.basic.MochiButtonStyle.Tonal) {
                    Icon(icon, label, Modifier.size(24.dp), tint = WeColors.Action)
                } else Box(Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)).background(WeColors.InputBg),
                    contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(26.dp), tint = WeColors.Action)
                }
                Spacer(Modifier.height(6.dp))
                Text(label, modifier = if (useMochi) Modifier.clickable(onClick = action) else Modifier, fontSize = 13.sp, color = WeColors.TextPrimary)
            }
        }
    }
}

@Composable
private fun ImagePreviewDialog(url: String, onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scale by remember(url) { mutableFloatStateOf(1f) }
    var offset by remember(url) { mutableStateOf(Offset.Zero) }
    var saving by remember { mutableStateOf(false) }
    fun save(uri: android.net.Uri?) {
        saving = true
        scope.launch {
            try {
                repo.saveImage(url, uri)
                Toast.makeText(context, if (uri == null) "已保存到相册" else "图片已保存", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, "保存失败，请检查网络和存储空间", Toast.LENGTH_SHORT).show() }
            finally { saving = false }
        }
    }
    val destination = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/*")) {
        if (it != null) save(it)
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(), contentAlignment = Alignment.Center) {
            MatrixImage(
                url = url, thumbPx = null,
                modifier = Modifier.fillMaxSize()
                    .pointerInput(url) {
                        detectTapGestures(onTap = { onDismiss() }, onDoubleTap = { point ->
                            scale = if (scale > 1f) 1f else 2.5f
                            offset = (Offset(size.width / 2f, size.height / 2f) - point) * (scale - 1f)
                        })
                    }
                    .pointerInput(url) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val next = (scale * zoom).coerceIn(1f, 6f)
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val limit = center * (next - 1f)
                            val moved = offset + pan + (offset + center - centroid) * (next / scale - 1f)
                            offset = Offset(moved.x.coerceIn(-limit.x, limit.x), moved.y.coerceIn(-limit.y, limit.y))
                            scale = next
                        }
                    }
                    .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
                contentScale = ContentScale.Fit,
                placeholder = { AppSpinner(color = Color.White, strokeWidth = 2.dp) }
            )
            AppTextButton(enabled = !saving, onClick = {
                if (android.os.Build.VERSION.SDK_INT >= 29) save(null)
                else destination.launch("Changting_${System.currentTimeMillis()}")
            }, modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp)
                .background(Color.Black.copy(.65f), RoundedCornerShape(24.dp))) {
                Text(if (saving) "保存中…" else "保存图片", color = Color.White)
            }
        }
    }
}
