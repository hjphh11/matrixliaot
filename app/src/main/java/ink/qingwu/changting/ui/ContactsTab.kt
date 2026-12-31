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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.Contact
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsTab(onOpenRoom: (String) -> Unit) {
    val repo = LocalRepo.current
    val contacts by repo.contacts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(WeColors.ListBg)) {
        WeTopBar(title = "通讯录")
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                if (refreshing) return@PullToRefreshBox
                scope.launch {
                    refreshing = true
                    val ok = repo.refreshNow()
                    refreshing = false
                    if (!ok) repo.actionMessage.value = "刷新失败：无法连接服务器"
                }
            },
            modifier = Modifier.fillMaxSize().weight(1f)
        ) {
        LazyColumn(Modifier.fillMaxSize()) {
            item { SectionHeader("长亭空间成员（${contacts.size}）") }
            if (contacts.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "还没有遇到过其他成员\n加入一个公开房间后，成员会出现在这里，点一下就能私聊",
                            color = WeColors.TextHint, fontSize = 13.sp, textAlign = TextAlign.Center, lineHeight = 20.sp
                        )
                    }
                }
            }
            items(contacts, key = { it.userId }) { c ->
                ContactRow(
                    c = c,
                    busy = busy == c.userId,
                    enabled = busy == null,
                    onClick = {
                        busy = c.userId
                        scope.launch {
                            val res = repo.openDirect(c.userId)
                            busy = null
                            res.onSuccess { onOpenRoom(it) }.onFailure {
                                repo.actionMessage.value = "无法发起私聊：${it.message}"
                            }
                        }
                    }
                )
                WeDivider(indent = 72.dp)
            }
        }
        }
    }
}

@Composable
private fun ContactRow(c: Contact, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WeAvatar(url = c.avatarUrl, name = c.displayName, size = 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(c.displayName, fontSize = 16.sp, color = WeColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (c.directRoomId != null) "私聊已建立 · ${c.userId}" else c.userId,
                fontSize = 12.sp, color = WeColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), color = WeColors.Green, strokeWidth = 2.dp)
        } else {
            Text(
                text = "发消息",
                fontSize = 12.sp,
                color = WeColors.Green,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFFE6F7EE))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    }
}
