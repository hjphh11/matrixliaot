package ink.qingwu.changting.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import ink.qingwu.changting.data.mxidLocalpart
import ink.qingwu.changting.util.TimeFormat

@Composable
fun MeTab() {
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
    var expanded by remember { mutableStateOf(true) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        repo.refreshNotificationPermission()
        if (granted) repo.reapplyPush()
    }

    Column(Modifier.fillMaxSize().background(WeColors.ChatBg).verticalScroll(rememberScrollState())) {
        WeTopBar(title = "我")
        Spacer(Modifier.height(12.dp))

        Row(Modifier.fillMaxWidth().background(Color.White).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            WeAvatar(s.avatarUrl, s.displayName ?: "我", 64.dp, corner = 8.dp, thumbPx = 160)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = s.displayName?.takeIf { it.isNotBlank() } ?: mxidLocalpart(s.userId),
                    fontSize = 20.sp, fontWeight = FontWeight.Medium, color = WeColors.TextPrimary
                )
                Spacer(Modifier.height(4.dp))
                Text("长亭号：${s.userId}", fontSize = 13.sp, color = WeColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text("设备：${s.deviceId.ifBlank { "未知" }}", fontSize = 11.sp, color = WeColors.TextHint)
            }
        }
        Spacer(Modifier.height(8.dp))

        Column(Modifier.fillMaxWidth().background(Color.White)) {
            InfoRow("服务器", s.profile.baseUrl)
            WeDivider(16.dp)
            InfoRow("服务端", s.profile.serverVersion ?: "未知")
            WeDivider(16.dp)
            InfoRow("规范版本", "${s.profile.maxVersion}（共 ${s.profile.specVersions.size} 个）")
            WeDivider(16.dp)
            InfoRow("API 前缀", s.profile.apiPrefix)
            WeDivider(16.dp)
            InfoRow(
                "媒体接口",
                if (s.profile.mediaMode == "authenticated") "认证媒体 v1（规范 v1.11+）" else "旧版 _matrix/media/v3"
            )
        }
        Spacer(Modifier.height(8.dp))

        Column(Modifier.fillMaxWidth().background(Color.White)) {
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
                Column(Modifier.fillMaxWidth().background(Color(0xFFFAFAFA)).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(
                        "服务器声明的规范版本：${s.profile.specVersions.joinToString("、")}",
                        fontSize = 11.sp, color = WeColors.TextSecondary, lineHeight = 16.sp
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
            WeDivider(16.dp)
            InfoRow("登录方式", s.profile.loginFlows.joinToString("、").ifBlank { "m.login.password" })
        }
        Spacer(Modifier.height(8.dp))

        Column(Modifier.fillMaxWidth().background(Color.White)) {
            InfoRow(
                "同步状态",
                when {
                    sync.error != null -> "连接中断：${sync.error}"
                    sync.connected -> "在线 · 上次同步 ${TimeFormat.relative(sync.lastSyncAt)}"
                    else -> "正在连接…"
                },
                valueColor = if (sync.error != null) WeColors.ErrorText else WeColors.TextSecondary
            )
            WeDivider(16.dp)
            Row(
                Modifier.fillMaxWidth().clickable { repo.resync() }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("重新同步", fontSize = 15.sp, color = WeColors.TextPrimary, modifier = Modifier.weight(1f))
                Text("清除同步游标，重拉最近消息", fontSize = 12.sp, color = WeColors.TextHint)
            }
        }
        Spacer(Modifier.height(8.dp))

        Column(Modifier.fillMaxWidth().background(Color.White)) {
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
                Switch(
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
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = WeColors.Green,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = Color(0xFFD9D9D9),
                        uncheckedBorderColor = Color.Transparent
                    )
                )
            }
            WeDivider(16.dp)
            Row(
                Modifier.fillMaxWidth()
                    .clickable(enabled = !notifAllowed) { openNotificationSettings(context) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("系统通知权限", fontSize = 14.sp, color = WeColors.TextPrimary, modifier = Modifier.width(120.dp))
                Text(
                    if (notifAllowed) "已开启" else "未开启 · 点击去设置",
                    fontSize = 13.sp, color = if (notifAllowed) WeColors.TextSecondary else WeColors.ErrorText,
                    modifier = Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 1
                )
            }
            WeDivider(16.dp)
            Row(
                Modifier.fillMaxWidth()
                    .clickable(enabled = pushEnabled && !batteryIgnored) { openBatteryWhitelistSettings(context) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("后台运行白名单", fontSize = 14.sp, color = WeColors.TextPrimary, modifier = Modifier.width(120.dp))
                Text(
                    if (batteryIgnored) "已加入电池优化白名单" else "未加入 · 点击加入（建议）",
                    fontSize = 13.sp, color = if (batteryIgnored) WeColors.TextSecondary else WeColors.ErrorText,
                    modifier = Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 1
                )
            }
            WeDivider(16.dp)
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
            WeDivider(16.dp)
            val (upText, upColor) = when {
                !pushEnabled -> "已关闭" to WeColors.TextSecondary
                unifiedPush.error != null -> "失败：${unifiedPush.error}" to WeColors.ErrorText
                unifiedPush.busy -> "正在连接推送…" to WeColors.TextSecondary
                unifiedPush.connected -> {
                    val last = if (unifiedPush.lastPushAt > 0) " · 最近推送 ${TimeFormat.relative(unifiedPush.lastPushAt)}" else ""
                    "已连接，真离线推送可用$last" to WeColors.Green
                }
                unifiedPush.distributorInstalled -> "未连接 · 点击重试" to WeColors.TextSecondary
                else -> "未启用（可选，不影响后台接收）" to WeColors.TextSecondary
            }
            Row(
                Modifier.fillMaxWidth()
                    .clickable(enabled = pushEnabled && unifiedPush.distributorInstalled) { repo.setupUnifiedPush() }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("离线推送增强", fontSize = 14.sp, color = WeColors.TextPrimary, modifier = Modifier.width(120.dp))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(
                        upText, fontSize = 13.sp, color = upColor, textAlign = TextAlign.End,
                        maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    if (unifiedPush.connected && !unifiedPush.endpoint.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            unifiedPush.endpoint?.removePrefix("https://")?.removePrefix("http://") ?: "",
                            fontSize = 10.sp, color = WeColors.TextHint, textAlign = TextAlign.End,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        Text(
            "无常驻通知：长亭在后台保持一个同步长连接（实时收消息），进程被系统清理或在最近任务里划掉后，" +
                "每分钟一次的后台心跳会自动把它拉起来继续接收；开机 / 应用更新后自动恢复，无需打开 App。" +
                "加入「后台运行白名单」后系统不会冻结 / 回收后台进程（强烈建议）；若未加入，消息可能延迟到下一次唤醒。" +
                "如另装了 ntfy 等 UnifiedPush 分发器，会自动启用「离线推送增强」：由推送唤醒应用。" +
                "在系统设置里强行停止应用后，任何提醒都需重新打开一次才能恢复。",
            fontSize = 11.sp, color = WeColors.TextHint, lineHeight = 16.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        Spacer(Modifier.height(4.dp))

        Box(
            Modifier.fillMaxWidth().background(Color.White).clickable { confirmLogout = true }.padding(vertical = 15.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("退出登录", fontSize = 16.sp, color = WeColors.ErrorText)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "长亭 Android 1.4.0 · Matrix 客户端",
            fontSize = 11.sp, color = WeColors.TextHint,
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.navigationBarsPadding().height(8.dp))
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出登录", fontSize = 17.sp, fontWeight = FontWeight.Medium) },
            text = { Text("退出后需重新输入密码，本地缓存的会话与消息会被清除。", fontSize = 14.sp, color = WeColors.TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    repo.logout()
                }) { Text("退出", color = WeColors.ErrorText, fontWeight = FontWeight.Medium) }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("取消", color = WeColors.TextSecondary) }
            },
            containerColor = Color.White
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
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.sp, color = WeColors.TextPrimary, modifier = Modifier.width(76.dp))
        Text(
            value, fontSize = 13.sp, color = valueColor,
            modifier = Modifier.weight(1f), textAlign = TextAlign.End,
            maxLines = 2, overflow = TextOverflow.Ellipsis
        )
    }
}
