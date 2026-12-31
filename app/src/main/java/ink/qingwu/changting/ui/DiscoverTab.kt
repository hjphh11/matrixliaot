package ink.qingwu.changting.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.PublicRoom
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverTab(onOpenRoom: (String) -> Unit) {
    val repo = LocalRepo.current
    val dir by repo.directory.collectAsStateWithLifecycle()
    val rooms by repo.rooms.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var joinInput by rememberSaveable { mutableStateOf("") }
    var joiningId by remember { mutableStateOf<String?>(null) }
    var joinError by remember { mutableStateOf<String?>(null) }
    var joinedMsg by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val joinedIds = remember(rooms) { rooms.map { it.roomId }.toSet() }

    LaunchedEffect(Unit) {
        if (repo.directory.value.rooms.isEmpty() && !repo.directory.value.loading) repo.loadDirectory()
    }

    Column(Modifier.fillMaxSize().background(WeColors.ChatBg)) {
        WeTopBar(title = "发现")
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                if (refreshing) return@PullToRefreshBox
                scope.launch {
                    refreshing = true
                    repo.loadDirectory()
                    refreshing = false
                }
            },
            modifier = Modifier.fillMaxSize().weight(1f)
        ) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.fillMaxWidth().background(Color.White).padding(16.dp)) {
                    Text("加入聊天", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = WeColors.TextPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text("输入房间 ID 或别名，例如 #changting:matrix.qingwu.ink", fontSize = 12.sp, color = WeColors.TextSecondary)
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(
                            value = joinInput,
                            onValueChange = { joinInput = it; joinError = null; joinedMsg = null },
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 15.sp, color = WeColors.TextPrimary),
                            cursorBrush = SolidColor(WeColors.Green),
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(WeColors.InputBg)
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            decorationBox = { inner ->
                                Box {
                                    if (joinInput.isEmpty()) Text("#room:server 或 !roomid:server", color = WeColors.TextHint, fontSize = 14.sp)
                                    inner()
                                }
                            }
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier
                                .height(40.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (joiningId != null) WeColors.Green.copy(alpha = 0.5f) else WeColors.Green)
                                .clickable(enabled = joiningId == null) {
                                    joinError = null
                                    joinedMsg = null
                                    val text = joinInput.trim()
                                    if (text.isEmpty()) {
                                        joinError = "请输入房间 ID 或别名"
                                    } else {
                                        joiningId = "input"
                                        scope.launch {
                                            val res = repo.joinRoomById(text)
                                            joiningId = null
                                            res.onSuccess {
                                                joinedMsg = "已加入：$it"
                                                joinInput = ""
                                            }.onFailure {
                                                joinError = it.message ?: "加入失败"
                                            }
                                        }
                                    }
                                }
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (joiningId == "input") {
                                CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                            } else {
                                Text("加入", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    if (joinError != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(joinError ?: "", color = WeColors.ErrorText, fontSize = 12.sp)
                    }
                    if (joinedMsg != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(joinedMsg ?: "", color = WeColors.Green, fontSize = 12.sp)
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
            item {
                Row(
                    Modifier.fillMaxWidth().background(Color.White).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("公开房间", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = WeColors.TextPrimary, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).clickable(enabled = !dir.loading) {
                            scope.launch { repo.loadDirectory() }
                        },
                        contentAlignment = Alignment.Center
                    ) {
                        if (dir.loading) {
                            CircularProgressIndicator(Modifier.size(16.dp), color = WeColors.Green, strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.Refresh, contentDescription = "刷新", tint = WeColors.TextSecondary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
            when {
                dir.loading && dir.rooms.isEmpty() -> item {
                    Box(Modifier.fillMaxWidth().background(Color.White).padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                        Text("正在获取公开房间…", color = WeColors.TextHint, fontSize = 13.sp)
                    }
                }
                dir.error != null && dir.rooms.isEmpty() -> item {
                    Box(Modifier.fillMaxWidth().background(Color.White).padding(vertical = 32.dp, horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        Text("获取失败：${dir.error}", color = WeColors.ErrorText, fontSize = 13.sp, textAlign = TextAlign.Center)
                    }
                }
                dir.rooms.isEmpty() -> item {
                    Box(Modifier.fillMaxWidth().background(Color.White).padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                        Text("这台服务器没有公开的房间目录", color = WeColors.TextHint, fontSize = 13.sp)
                    }
                }
                else -> items(dir.rooms, key = { it.roomId }) { r ->
                    val joined = r.roomId in joinedIds
                    DirectoryRow(
                        r = r,
                        joined = joined,
                        busy = joiningId == r.roomId,
                        onAction = {
                            if (joined) {
                                onOpenRoom(r.roomId)
                            } else {
                                joiningId = r.roomId
                                scope.launch {
                                    val res = repo.joinPublicRoom(r.roomId)
                                    joiningId = null
                                    res.onSuccess { onOpenRoom(it) }.onFailure {
                                        repo.actionMessage.value = "加入失败：${it.message}"
                                    }
                                }
                            }
                        }
                    )
                    WeDivider(indent = 72.dp)
                }
            }
            if (dir.nextBatch != null && dir.rooms.isNotEmpty()) {
                item {
                    Box(
                        Modifier.fillMaxWidth().background(Color.White)
                            .clickable(enabled = !dir.loadingMore) { scope.launch { repo.loadDirectory(loadMore = true) } }
                            .padding(vertical = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(if (dir.loadingMore) "加载中…" else "加载更多", color = WeColors.Link, fontSize = 14.sp)
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
        }
    }
}

@Composable
private fun DirectoryRow(r: PublicRoom, joined: Boolean, busy: Boolean, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WeAvatar(r.avatarUrl, r.name, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(r.name, fontSize = 15.sp, color = WeColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (r.topic.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(r.topic, fontSize = 12.sp, color = WeColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(2.dp))
            Text(
                "${r.members} 人" + (r.alias?.let { " · $it" } ?: ""),
                fontSize = 11.sp, color = WeColors.TextHint, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(if (joined) Color(0xFFF2F3F5) else WeColors.Green)
                .clickable(enabled = !busy, onClick = onAction)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
            } else {
                Text(if (joined) "进入" else "加入", fontSize = 13.sp, color = if (joined) WeColors.TextSecondary else Color.White)
            }
        }
    }
}
