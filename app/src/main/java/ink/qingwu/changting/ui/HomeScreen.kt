package ink.qingwu.changting.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private data class TabItem(val label: String, val filled: ImageVector, val outlined: ImageVector)

@Composable
fun HomeScreen(onOpenRoom: (String) -> Unit) {
    val repo = LocalRepo.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val rooms by repo.rooms.collectAsStateWithLifecycle()
    val action by repo.actionMessage.collectAsStateWithLifecycle()
    val unread = rooms.filter { it.membership == "join" }.sumOf { it.unread }
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var showBatteryAsk by remember { mutableStateOf(false) }

    // 无前台服务后，电池优化白名单决定后台进程能否持续在线：首次进入首页引导一次
    fun askBatteryIfNeeded() {
        repo.refreshBatteryOptimization()
        if (repo.pushEnabled.value && !repo.batteryOptimizationIgnored.value && repo.shouldAskBatteryWhitelist()) {
            repo.markBatteryWhitelistAsked()
            showBatteryAsk = true
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        repo.refreshNotificationPermission()
        if (granted) repo.reapplyPush()
        askBatteryIfNeeded()
    }

    // Android 13+ 首次进入首页时申请一次通知权限（拒绝后可在「我 → 新消息通知」里重新授权）
    LaunchedEffect(Unit) {
        repo.refreshNotificationPermission()
        if (Build.VERSION.SDK_INT >= 33 && !repo.notificationsAllowed.value && repo.shouldAskNotificationPermission()) {
            repo.markNotificationPermissionAsked()
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            askBatteryIfNeeded()
        }
    }

    if (showBatteryAsk) {
        AlertDialog(
            onDismissRequest = { showBatteryAsk = false },
            title = { Text("允许在后台接收消息", fontSize = 17.sp, fontWeight = FontWeight.Medium) },
            text = {
                Text(
                    "长亭不在通知栏显示常驻通知，需要系统允许它在后台运行，才能及时收到新消息。\n" +
                        "加入电池优化白名单后系统不会冻结或回收后台进程（强烈建议）；不加入也能用，但后台可能被系统暂停，消息会延迟。",
                    fontSize = 14.sp, color = WeColors.TextSecondary, lineHeight = 20.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showBatteryAsk = false
                    openBatteryWhitelistSettings(context)
                }) { Text("去设置", color = WeColors.Green, fontWeight = FontWeight.Medium) }
            },
            dismissButton = {
                TextButton(onClick = { showBatteryAsk = false }) { Text("暂不", color = WeColors.TextSecondary) }
            },
            containerColor = Color.White
        )
    }

    LaunchedEffect(action) {
        val msg = action
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            repo.clearActionMessage()
        }
    }

    Scaffold(
        containerColor = WeColors.ListBg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = { WeBottomBar(selected = tab, unread = unread, onSelect = { tab = it }) }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            when (tab) {
                0 -> ChatsTab(onOpenRoom = onOpenRoom)
                1 -> ContactsTab(onOpenRoom = onOpenRoom)
                2 -> DiscoverTab(onOpenRoom = onOpenRoom)
                else -> MeTab()
            }
        }
    }
}

@Composable
private fun WeBottomBar(selected: Int, unread: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        TabItem("消息", Icons.Filled.ChatBubble, Icons.Outlined.ChatBubbleOutline),
        TabItem("通讯录", Icons.Filled.People, Icons.Outlined.People),
        TabItem("发现", Icons.Filled.Explore, Icons.Outlined.Explore),
        TabItem("我", Icons.Filled.Person, Icons.Outlined.Person)
    )
    Column(Modifier.fillMaxWidth().background(WeColors.BottomBar).navigationBarsPadding()) {
        HorizontalDivider(thickness = 0.6.dp, color = WeColors.Divider)
        Row(Modifier.fillMaxWidth().height(56.dp)) {
            items.forEachIndexed { index, item ->
                val sel = selected == index
                val interaction = remember { MutableInteractionSource() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(interactionSource = interaction, indication = null) { onSelect(index) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
                ) {
                    Box {
                        Icon(
                            imageVector = if (sel) item.filled else item.outlined,
                            contentDescription = item.label,
                            tint = if (sel) WeColors.Green else Color(0xFF565656),
                            modifier = Modifier.size(26.dp)
                        )
                        if (index == 0 && unread > 0) {
                            UnreadBadge(unread, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-4).dp))
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.label,
                        fontSize = 10.sp,
                        color = if (sel) WeColors.Green else WeColors.TextSecondary,
                        fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal
                    )
                }
            }
        }
    }
}
