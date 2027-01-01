package ink.qingwu.changting.ui

import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.material.icons.outlined.StarOutline
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiConfirmationDialog
import ui.feice.mochi.list.MochiListLeadingStyle
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListButton
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.foundation.layout.PaddingValues
import ui.feice.mochi.list.MochiListSection
import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ink.qingwu.changting.data.StorageUsage
import ink.qingwu.changting.data.mxidLocalpart
import ink.qingwu.changting.util.TimeFormat

@Composable
fun MeTab(contentPadding: PaddingValues) {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val session by repo.session.collectAsStateWithLifecycle()
    val sync by repo.syncState.collectAsStateWithLifecycle()
    val pushEnabled by repo.pushEnabled.collectAsStateWithLifecycle()
    val notifAllowed by repo.notificationsAllowed.collectAsStateWithLifecycle()
    val unifiedPush by repo.unifiedPush.collectAsStateWithLifecycle()
    val batteryIgnored by repo.batteryOptimizationIgnored.collectAsStateWithLifecycle()
    val s = session ?: return
    var confirmLogout by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        repo.refreshNotificationPermission()
        if (granted) repo.reapplyPush()
    }
    var page by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
    var usage by remember { mutableStateOf<StorageUsage?>(null) }
    LaunchedEffect(page) {
        if (page == SettingsPage.MAIN || page == SettingsPage.STORAGE) usage = repo.storageUsage()
    }
    val back: () -> Unit = { expanded = false; page = SettingsPage.MAIN }
    BackHandler(enabled = page != SettingsPage.MAIN, onBack = back)
    Column(Modifier.fillMaxSize().background(WeColors.ChatBg)) {
        WeTopBar(page.title, onBack = if (page == SettingsPage.MAIN) null else back)
        val states = rememberSaveableStateHolder()
        states.SaveableStateProvider(page.name) {
            val visible = page
            if (visible == SettingsPage.FAVORITES) FavoritesPage(contentPadding)
            else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding)) {
                when (visible) {
                    SettingsPage.FAVORITES -> Unit
                    SettingsPage.PROFILE -> {
                        Spacer(Modifier.height(12.dp))
                        EditableAvatar(s)
                        WeDivider(16.dp)
                        EditDetail("名字", s.displayName.orEmpty()) { repo.rename(it, null) }
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            DetailRow("长亭号", s.userId)
                        }
                        Spacer(Modifier.height(10.dp))
                        DetailRow("服务器", s.profile.serverName)
                        DetailRow("设备 ID", s.deviceId)
                    }
                    SettingsPage.MAIN -> {
                        Spacer(Modifier.height(12.dp))

                        if (useMochi) {
                            SettingsGroup {
                                val name = s.displayName?.takeIf { it.isNotBlank() } ?: mxidLocalpart(s.userId)
                                MochiListRow(
                                    title = name, subtitle = "长亭号：${s.userId}\n设备：${s.deviceId.ifBlank { "未知" }}",
                                    leading = { WeAvatar(s.avatarUrl, name, 54.dp) }, leadingStyle = MochiListLeadingStyle.Tile, leadingSize = 54.dp,
                                    chevron = true, onClick = { page = SettingsPage.PROFILE }
                                )
                            }
                        } else {
                            Row(Modifier.fillMaxWidth().background(WeColors.ListBg).clickable { page = SettingsPage.PROFILE }
                                .padding(horizontal = 18.dp, vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                                WeAvatar(s.avatarUrl, s.displayName ?: s.userId, 64.dp, corner = 9.dp)
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = s.displayName?.takeIf { it.isNotBlank() } ?: mxidLocalpart(s.userId),
                                        fontSize = 20.sp, fontWeight = FontWeight.Medium, color = WeColors.TextPrimary
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text("长亭号：${s.userId}", fontSize = 13.sp, color = WeColors.TextSecondary)
                                    Spacer(Modifier.height(2.dp))
                                    Text("设备：${s.deviceId.ifBlank { "未知" }}", fontSize = 12.sp, color = WeColors.TextHint)
                                }
                                Text("›", color = WeColors.TextHint, fontSize = 26.sp)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        SettingsGroup {
                            SettingsLink(Icons.Outlined.StarOutline, "收藏", "") { page = SettingsPage.FAVORITES }
                            if (!useMochi) WeDivider(56.dp)
                            SettingsLink(Icons.Outlined.Palette, SettingsPage.APPEARANCE.title, LocalAppearance.current.label) {
                                page = SettingsPage.APPEARANCE
                            }
                            if (!useMochi) WeDivider(56.dp)
                            SettingsLink(Icons.Outlined.Notifications, SettingsPage.NOTIFICATIONS.title,
                                when { !pushEnabled -> "已关闭"; !notifAllowed -> "未授权"; else -> "已开启" }
                            ) { page = SettingsPage.NOTIFICATIONS }
                            if (!useMochi) WeDivider(56.dp)
                            SettingsLink(Icons.Outlined.Storage, SettingsPage.STORAGE.title,
                                usage?.let { formatBytes(it.totalBytes) } ?: "计算中…"
                            ) { page = SettingsPage.STORAGE }
                        }
                        Spacer(Modifier.height(10.dp))
                        SettingsGroup {
                            SettingsLink(Icons.Outlined.Sync, SettingsPage.SYNC.title,
                                when { sync.error != null -> "正在重连"; sync.connected -> "在线"; else -> "连接中" }
                            ) { page = SettingsPage.SYNC }
                            if (!useMochi) WeDivider(56.dp)
                            SettingsLink(Icons.Outlined.Dns, SettingsPage.SERVER.title, s.profile.serverName) {
                                page = SettingsPage.SERVER
                            }
                            if (!useMochi) WeDivider(56.dp)
                            SettingsLink(Icons.Outlined.SystemUpdate, SettingsPage.UPDATE.title,
                                "当前版本 " + ink.qingwu.changting.BuildConfig.VERSION_NAME) { page = SettingsPage.UPDATE }
                        }
                        Spacer(Modifier.height(18.dp))
                        if (useMochi) {
                            SettingsGroup {
                                MochiListButton("退出登录", { confirmLogout = true }, destructive = true, centered = true)
                            }
                        } else {
                            Box(
                                Modifier.fillMaxWidth().background(WeColors.ListBg).clickable { confirmLogout = true }.padding(vertical = 15.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("退出登录", fontSize = 16.sp, color = WeColors.ErrorText)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "长亭 Android ${ink.qingwu.changting.BuildConfig.VERSION_NAME} · Matrix 客户端",
                            fontSize = 12.sp, color = WeColors.TextHint,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    SettingsPage.APPEARANCE -> AppearanceSettings()
                    SettingsPage.UPDATE -> UpdateSettings()
                    SettingsPage.STORAGE -> StorageSettings(usage) { usage = it }
                    SettingsPage.NOTIFICATIONS -> {
                        Spacer(Modifier.height(10.dp))
                        SettingsGroup {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("新消息通知", fontSize = 15.sp, color = WeColors.TextPrimary)
                                    Spacer(Modifier.height(2.dp))
                                    Text("退到后台也保持连接，新消息弹出系统通知", fontSize = 12.sp, color = WeColors.TextSecondary)
                                }
                                Spacer(Modifier.width(12.dp))
                                AppSwitch(
                                    checked = pushEnabled,
                                    onCheckedChange = { checked ->
                                        if (checked && Build.VERSION.SDK_INT >= 33 &&
                                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                                            android.content.pm.PackageManager.PERMISSION_GRANTED
                                        ) {
                                            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        repo.setPushEnabled(checked)
                                    },
                                )
                            }
                            if (!useMochi) WeDivider(16.dp)
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = !notifAllowed) { openNotificationSettings(context) }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("系统通知权限", fontSize = 14.sp, color = WeColors.TextPrimary, modifier = Modifier.widthIn(min = 96.dp).padding(end = 10.dp))
                                Text(
                                    if (notifAllowed) "已开启" else "未开启 · 点击去设置",
                                    fontSize = 13.sp, color = if (notifAllowed) WeColors.TextSecondary else WeColors.ErrorText,
                                    modifier = Modifier.weight(1f), textAlign = TextAlign.End
                                )
                            }
                            if (!useMochi) WeDivider(16.dp)
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = pushEnabled && !batteryIgnored) { openBatteryWhitelistSettings(context) }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("后台运行", fontSize = 14.sp, color = WeColors.TextPrimary, modifier = Modifier.widthIn(min = 96.dp).padding(end = 10.dp))
                                Text(
                                    when {
                                        batteryIgnored -> "已加入白名单"
                                        !pushEnabled -> "通知已关闭"
                                        else -> "加入电池优化白名单"
                                    },
                                    fontSize = 13.sp, color = if (batteryIgnored || !pushEnabled) WeColors.TextSecondary else WeColors.Link,
                                    modifier = Modifier.weight(1f), textAlign = TextAlign.End
                                )
                            }
                            if (!useMochi) WeDivider(16.dp)
                            InfoRow(
                                "后台接收",
                                when {
                                    !pushEnabled -> "已关闭"
                                    unifiedPush.connected -> "已交由离线推送接管（无常驻通知）"
                                    sync.error != null -> "连接中断，正在自动重连（每分钟唤醒）"
                                    sync.connected -> "实时接收中（无常驻通知）"
                                    else -> "正在连接…"
                                },
                                valueColor = if (pushEnabled && !unifiedPush.connected && sync.error != null) WeColors.ErrorText else WeColors.TextSecondary
                            )
                            if (!useMochi) WeDivider(16.dp)
                            val (upText, upColor) = when {
                                !pushEnabled -> "已关闭" to WeColors.TextSecondary
                                unifiedPush.error != null -> "失败：${unifiedPush.error}" to WeColors.ErrorText
                                unifiedPush.busy -> "正在连接推送…" to WeColors.TextSecondary
                                unifiedPush.connected -> {
                                    val last = if (unifiedPush.lastPushAt > 0) " · 最近推送 ${TimeFormat.relative(unifiedPush.lastPushAt)}" else ""
                                    "已连接$last" to WeColors.Action
                                }
                                unifiedPush.distributorInstalled -> "未连接 · 点击重试" to WeColors.TextSecondary
                                else -> "未启用（可选）" to WeColors.TextSecondary
                            }
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = pushEnabled && unifiedPush.distributorInstalled) { repo.setupUnifiedPush() }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("离线推送增强", fontSize = 14.sp, color = WeColors.TextPrimary, modifier = Modifier.widthIn(min = 96.dp).padding(end = 10.dp))
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                                    Text(
                                        upText, fontSize = 13.sp, color = upColor, textAlign = TextAlign.End,
                                        softWrap = true
                                    )
                                    if (unifiedPush.connected && !unifiedPush.endpoint.isNullOrBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            unifiedPush.endpoint?.removePrefix("https://")?.removePrefix("http://") ?: "",
                                            fontSize = 12.sp, color = WeColors.TextHint, textAlign = TextAlign.End,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            "系统可能暂停后台连接，导致消息延迟。强行停止应用后，请重新打开长亭以恢复提醒。",
                            fontSize = 12.sp, color = WeColors.TextHint, lineHeight = 18.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    SettingsPage.SYNC -> {
                        Spacer(Modifier.height(10.dp))
                        SettingsGroup {
                            InfoRow(
                                "同步状态",
                                when {
                                    sync.error != null -> "连接中断：${sync.error}"
                                    sync.connected -> "在线 · 上次同步 ${TimeFormat.relative(sync.lastSyncAt)}"
                                    else -> "正在连接…"
                                },
                                valueColor = if (sync.error != null) WeColors.ErrorText else WeColors.TextSecondary
                            )
                            if (!useMochi) WeDivider(16.dp)
                            Column(Modifier.fillMaxWidth().clickable { repo.resync() }.padding(16.dp)) {
                                Text("重新同步", fontSize = 15.sp, color = WeColors.Link)
                                Text("清除同步游标，重新获取最近消息", fontSize = 12.sp, color = WeColors.TextHint)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    SettingsPage.SERVER -> {
                        Spacer(Modifier.height(10.dp))
                        SettingsGroup {
                            InfoRow("服务器", s.profile.baseUrl)
                            if (!useMochi) WeDivider(16.dp)
                            InfoRow("服务端", s.profile.serverVersion ?: "未知")
                            if (!useMochi) WeDivider(16.dp)
                            InfoRow("规范版本", "${s.profile.maxVersion}（共 ${s.profile.specVersions.size} 个）")
                            if (!useMochi) WeDivider(16.dp)
                            InfoRow("API 前缀", s.profile.apiPrefix)
                            if (!useMochi) WeDivider(16.dp)
                            InfoRow(
                                "媒体接口",
                                if (s.profile.mediaMode == "authenticated") "认证媒体 v1（规范 v1.11+）" else "旧版 _matrix/media/v3"
                            )
                        }
                        Spacer(Modifier.height(8.dp))

                        SettingsGroup {
                            Row(
                                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("协议自动适配", fontSize = 15.sp, color = WeColors.TextPrimary)
                                    Spacer(Modifier.height(2.dp))
                                    Text("服务器发现、版本协商、接口降级", fontSize = 12.sp, color = WeColors.TextSecondary)
                                }
                                Text(if (expanded) "收起" else "展开", fontSize = 13.sp, color = WeColors.Link)
                            }
                            if (expanded) {
                                Column(Modifier.fillMaxWidth().background(WeColors.InputBg).padding(horizontal = 16.dp, vertical = 10.dp)) {
                                    Text(
                                        "服务器声明的规范版本：${s.profile.specVersions.joinToString("、")}",
                                        fontSize = 12.sp, color = WeColors.TextSecondary, lineHeight = 16.sp
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    s.profile.capabilities.forEach { cap ->
                                        Row(Modifier.padding(vertical = 3.dp)) {
                                            Box(Modifier.padding(top = 6.dp).size(5.dp).clip(CircleShape).background(WeColors.Green))
                                            Spacer(Modifier.width(8.dp))
                                            Text(cap, fontSize = 12.sp, color = WeColors.TextSecondary, lineHeight = 17.sp)
                                        }
                                    }
                                }
                            }
                            if (!useMochi) WeDivider(16.dp)
                            InfoRow("登录方式", s.profile.loginFlows.joinToString("、").ifBlank { "m.login.password" })
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }

    if (confirmLogout) {
        if (useMochi) {
            MochiConfirmationDialog(
                visible = true, onDismissRequest = { confirmLogout = false }, title = "退出登录",
                message = "退出会清除本机记录、收藏、表情包、聊天背景、缓存和加密密钥。服务器记录会保留，但重新登录后可能无法解密旧消息。",
                actions = persistentListOf(
                    MochiDialogAction("退出", MochiDialogActionRole.Destructive) { repo.logout() },
                    MochiDialogAction("取消", MochiDialogActionRole.Cancel)
                )
            )
        } else AppDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出登录", fontSize = 17.sp, fontWeight = FontWeight.Medium) },
            text = { Text("退出会清除本机记录、收藏、表情包、聊天背景、缓存和加密密钥。服务器记录会保留，但重新登录后可能无法解密旧消息。", fontSize = 14.sp, color = WeColors.TextSecondary) },
            confirmButton = {
                AppTextButton(onClick = {
                    confirmLogout = false
                    repo.logout()
                }) { Text("退出", color = WeColors.ErrorText, fontWeight = FontWeight.Medium) }
            },
            dismissButton = {
                AppTextButton(onClick = { confirmLogout = false }) { Text("取消", color = WeColors.TextSecondary) }
            },
            containerColor = WeColors.ListBg
        )
    }
}

private fun openNotificationSettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

@Composable
private fun InfoRow(label: String, value: String, valueColor: Color = WeColors.TextSecondary) {
    if (useMochi) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(0.36f), fontSize = 16.sp)
            Text(value, Modifier.weight(0.64f), fontSize = 14.sp, color = valueColor, textAlign = TextAlign.End)
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.sp, color = WeColors.TextPrimary, modifier = Modifier.padding(end = 16.dp))
        Text(
            value, fontSize = 13.sp, color = valueColor,
            modifier = Modifier.weight(1f), textAlign = TextAlign.End
        )
    }
}
private enum class SettingsPage(val title: String) {
    MAIN("设置"), FAVORITES("收藏"), APPEARANCE("界面外观"), PROFILE("个人资料"), NOTIFICATIONS("消息通知"), STORAGE("存储与聊天记录"), SYNC("消息同步"), SERVER("服务器与协议"), UPDATE("检查更新")
}

@Composable
internal fun SettingsGroup(content: @Composable () -> Unit) {
    if (useMochi) MochiListSection(Modifier.padding(horizontal = 16.dp), content = content)
    else Column(Modifier.fillMaxWidth().background(WeColors.ListBg)) { content() }
}

@Composable
private fun AppearanceSettings() {
    val current = LocalAppearance.current
    val select = LocalSelectAppearance.current
    Spacer(Modifier.height(16.dp))
    SettingsGroup {
        Appearance.entries.forEach { appearance ->
            val selected = current == appearance
            val choose = { select(appearance) }
            if (useMochi) {
                MochiListRow(title = appearance.label, checked = selected, onClick = choose,
                    selected = selected, role = Role.RadioButton)
            } else {
                Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = choose)
                    .padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(appearance.label, Modifier.weight(1f), color = WeColors.TextPrimary)
                    RadioButton(selected, null)
                }
                if (appearance == Appearance.ORIGINAL) WeDivider(16.dp)
            }
        }
    }
    Text("原版使用浅色界面。Mochi iOS 跟随系统切换浅色和深色。", Modifier.padding(20.dp),
        color = WeColors.TextSecondary, fontSize = 13.sp)
    SectionHeader("字体大小")
    val size = LocalFontSize.current
    val change = LocalSetFontSize.current
    SettingsGroup {
        listOf(85 to "较小", 100 to "标准", 115 to "大", 130 to "特大").forEach { (percent, label) ->
            val selected = size == percent
            if (useMochi) MochiListRow(label, value = "$percent%", checked = selected, selected = selected,
                role = Role.RadioButton, onClick = { change(percent) })
            else Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) { change(percent) }
                .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$label · $percent%", Modifier.weight(1f))
                RadioButton(selected, null)
            }
        }
    }
    Text("预览：今天的消息看得清吗？", Modifier.padding(20.dp), fontSize = 16.sp)
}
