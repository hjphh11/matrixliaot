package ink.qingwu.changting

import ink.qingwu.changting.data.GroupEntry
import ink.qingwu.changting.ui.WeColors
import androidx.compose.foundation.background
import ui.feice.mochi.utils.mochiEnableEdgeToEdge
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.ui.ChangtingTheme
import ink.qingwu.changting.ui.ChatScreen
import ink.qingwu.changting.ui.HomeScreen
import ink.qingwu.changting.ui.RoomActionScreen
import ink.qingwu.changting.ui.LocalRepo
import ink.qingwu.changting.ui.LoginScreen
import ink.qingwu.changting.ui.PageTransition
import ink.qingwu.changting.ui.RoomInfoScreen
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** 通知点击带来的目标房间；进入后置空。 */
    private val pendingRoom = MutableStateFlow<Pair<String, String?>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        mochiEnableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val repo = (application as ChangtingApp).repo
        pendingRoom.value = intent?.getStringExtra(EXTRA_ROOM_ID)?.let { it to intent.getStringExtra("reminder_event") }
        setContent {
            CompositionLocalProvider(LocalRepo provides repo) {
                ChangtingTheme {
                    Box(Modifier.fillMaxSize().background(WeColors.ChatBg)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                        ChangtingRoot(pendingRoom)
                        ink.qingwu.changting.ui.StartupUpdateDialog()
                    }
                }
            }
        }
    }

    /** 应用已在运行时点通知：singleTop 复用当前实例，只更新目标房间。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_ROOM_ID)?.let { pendingRoom.value = it to intent.getStringExtra("reminder_event") }
    }

    override fun onStart() {
        super.onStart()
        (application as ChangtingApp).updates.checkOnLaunch()
    }

    override fun onResume() {
        super.onResume()
        // 用户可能刚从系统设置里改了通知权限 / 电池优化白名单
        val repo = (application as ChangtingApp).repo
        repo.refreshNotificationPermission()
        repo.refreshBatteryOptimization()
        // 回到前台立刻拉一轮增量同步，不用等长轮询自然返回或重连
        repo.requestSyncNow()
    }

    companion object {
        const val EXTRA_ROOM_ID = "ink.qingwu.changting.extra.ROOM_ID"
    }
}

@Composable
private fun ChangtingRoot(pendingRoom: MutableStateFlow<Pair<String, String?>?>) {
    val repo = LocalRepo.current
    val session by repo.session.collectAsStateWithLifecycle()
    var locateEvent by remember { mutableStateOf<Pair<String, String>?>(null) }
    val pending by pendingRoom.collectAsStateWithLifecycle()
    var entry by rememberSaveable { mutableStateOf<GroupEntry?>(null) }
    var route by rememberSaveable { mutableStateOf("home") }

    LaunchedEffect(session?.userId) {
        if (session == null) route = "home"
    }

    // 点击通知进入对应房间：冷启动、后台唤起、停留在别的页面都走这里
    LaunchedEffect(pending, session?.userId) {
        val (rid, event) = pending ?: return@LaunchedEffect
        if (session != null) {
            entry = null
            locateEvent = event?.let { rid to it }
            route = "chat:$rid"
            pendingRoom.value = null
        }
    }

    if (session == null) {
        LoginScreen(onLoggedIn = { route = "home" })
        return
    }

    ink.qingwu.changting.ui.VerificationPrompt(repo)
    val pages = rememberSaveableStateHolder()
    PageTransition(route, { path ->
        when {
            path.startsWith("info:") -> 2
            path != "home" -> 1
            else -> 0
        }
    }) { visible ->
        val roomId = visible.substringAfter(':')
        pages.SaveableStateProvider(visible) {
            when {
                visible.startsWith("chat:") -> ChatScreen(
                    roomId = roomId,
                    entry = entry?.takeIf { it.roomId == roomId },
                    onBack = { route = "home" },
                    locateEvent = locateEvent?.takeIf { it.first == roomId }?.second,
                    located = { locateEvent = null },
                    onOpenInfo = { route = "info:$roomId" }
                )
                visible.startsWith("info:") -> RoomInfoScreen(
                    roomId = roomId,
                    onBack = { route = "chat:$roomId" },
                    locate = { locateEvent = roomId to it; route = "chat:$roomId" },
                    onLeft = {
                        pages.removeState("chat:$roomId")
                        route = "home"
                    }
                )
                visible == "home" -> HomeScreen(
                    onOpenRoom = {
                        entry = repo.groupEntry(it)
                        route = "chat:$it"
                    },
                    onAction = { route = it }
                )
                else -> RoomActionScreen(visible, { route = "home" }, { route = "chat:$it" })
            }
        }
    }
}
