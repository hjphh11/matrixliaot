package ink.qingwu.changting.ui

import ui.feice.mochi.effect.glass.rememberMochiBackdrop
import ui.feice.mochi.effect.glass.mochiBackdropSource
import ui.feice.mochi.effect.glass.MochiBackdrop
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiToastHost
import ui.feice.mochi.basic.rememberMochiToastState
import ui.feice.mochi.basic.MochiTabBar
import ui.feice.mochi.basic.MochiTabItem
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.outlined.Explore
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun HomeScreen(onOpenRoom: (String) -> Unit, onAction: (String) -> Unit) {
    val repo = LocalRepo.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val rooms by repo.rooms.collectAsStateWithLifecycle()
    val action by repo.actionMessage.collectAsStateWithLifecycle()
    val unread = rooms.filter { it.membership == "join" && !it.hidden }.sumOf { it.unread }
    val toast = rememberMochiToastState()
    val mochi = useMochi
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
        AppDialog(
            onDismissRequest = { showBatteryAsk = false },
            title = { Text("允许在后台接收消息", fontSize = 17.sp, fontWeight = FontWeight.Medium) },
            text = {
                Text(
                    "系统可能暂停后台连接，导致消息延迟。允许长亭在后台运行有助于及时接收消息，也可能增加耗电。你可以稍后在「我」中设置。",
                    fontSize = 14.sp, color = WeColors.TextSecondary, lineHeight = 20.sp
                )
            },
            confirmButton = {
                AppTextButton(onClick = {
                    showBatteryAsk = false
                    openBatteryWhitelistSettings(context)
                }) { Text("去设置", color = WeColors.Action, fontWeight = FontWeight.Medium) }
            },
            dismissButton = {
                AppTextButton(onClick = { showBatteryAsk = false }) { Text("暂不", color = WeColors.TextSecondary) }
            },
            containerColor = WeColors.ListBg
        )
    }

    LaunchedEffect(action) {
        val msg = action
        if (msg != null) {
            try {
                if (mochi) toast.show(msg) else snackbarHostState.showSnackbar(msg)
            } finally {
                repo.actionMessage.compareAndSet(msg, null)
            }
        }
    }

    val reading = remember { ReadingState(context) }
    val tabState = rememberSaveableStateHolder()
    val backdrop = if (useMochi) rememberMochiBackdrop() else null
    Scaffold(
        containerColor = WeColors.ListBg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            val gap = if (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 650) 4.dp else 12.dp
            Box(Modifier.padding(top = if (mochi) gap else 0.dp, bottom = gap)) {
                WeBottomBar(backdrop, selected = tab, unread = unread, onSelect = { tab = it })
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().mochiBackdropSource(backdrop).background(WeColors.ListBg)) {
            tabState.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> ChatsTab(onOpenRoom, onAction, padding)
                    1 -> ContactsTab(onOpenRoom, onAction, padding)
                    2 -> ReadingTab(padding, reading)
                    else -> MeTab(padding)
                }
            }
            if (mochi) MochiToastHost(toast)
        }
    }
}

@Composable
private fun WeBottomBar(backdrop: MochiBackdrop?, selected: Int, unread: Int, onSelect: (Int) -> Unit) {
    if (!useMochi) {
        OriginalBottomBar(selected, unread, onSelect)
        return
    }
    val items = remember(unread) {
        persistentListOf(
            MochiTabItem("消息", Icons.Outlined.ChatBubbleOutline, Icons.Filled.ChatBubble, unreadLabel(unread)),
            MochiTabItem("通讯录", Icons.Outlined.People, Icons.Filled.People),
            MochiTabItem("发现", Icons.Outlined.Explore, Icons.Filled.Explore),
            MochiTabItem("我", Icons.Outlined.Person, Icons.Filled.Person)
        )
    }
    // Recreate the glass layer when appearance changes so its contrast follows the active palette.
    androidx.compose.runtime.key(LocalDark.current) {
        MochiTabBar(selectedIndex = selected, onSelect = onSelect, items = items, backdrop = backdrop,
            colors = ui.feice.mochi.basic.MochiTabBarDefaults.colors(
                content = WeColors.TextPrimary, selectedContent = WeColors.Action))
    }
}
