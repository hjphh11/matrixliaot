package ink.qingwu.changting.push

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import ink.qingwu.changting.MainActivity
import ink.qingwu.changting.R
import kotlin.math.abs

/**
 * 本机通知层：新消息通知（按会话一条、微信式聚合）与群邀请通知。
 *
 * 说明：1.4.0 起不再发前台服务常驻通知 —— 后台连接依靠进程内 sync 长轮询 + AlarmManager 心跳
 * （进程被回收后约 1 分钟拉起）+ WorkManager 15 分钟兜底；不需要 Google 服务 / FCM，也不依赖服务器侧推送网关；
 * 所有通知都在拿到新事件后立刻发出。旧版本（1.3.0 及之前）留下的「后台消息服务」通知渠道会在首次启动时删除。
 *
 * 注意：这里刻意**不**自建 group summary。Android 16 会把同一应用的多个通知自动打包成 bundle，
 * 若应用自己维护 summary，当只剩一个会话、取消 summary 时系统会把剩余的子通知一并清掉
 * （实测：点掉一个会话的通知，另一个会话的通知也消失）。交给系统自动聚合后，点哪条只清哪条。
 */
class PushNotifier(private val context: Context) {

    private val nm = context.getSystemService(NotificationManager::class.java)

    /** roomId -> 最近几条消息（用于 InboxStyle 多行展示），同时用来判断是否要显示分组汇总。 */
    private val history = LinkedHashMap<String, ArrayDeque<String>>()

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        if (nm.getNotificationChannel(CHANNEL_MESSAGES) == null) {
            val ch = NotificationChannel(CHANNEL_MESSAGES, "新消息", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "聊天消息与群聊邀请提醒"
                enableVibration(true)
                enableLights(true)
                lightColor = COLOR_BRAND
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            nm.createNotificationChannel(ch)
        }
        // 1.3.0 及之前的前台服务常驻通知渠道：1.4.0 起不再使用，清掉系统设置里的残留项
        if (nm.getNotificationChannel(CHANNEL_SERVICE) != null) {
            nm.deleteNotificationChannel(CHANNEL_SERVICE)
        }
    }

    /** 系统层面是否允许弹出通知（Android 13+ 还要看运行时权限）。 */
    fun areNotificationsEnabled(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return nm.areNotificationsEnabled()
    }

    /** 新消息：lines 为已经格式化好的行（群聊带「昵称：」前缀，单聊为纯内容）。 */
    fun notifyMessages(roomId: String, roomName: String, lines: List<String>) {
        if (lines.isEmpty()) return
        if (!areNotificationsEnabled()) return
        ensureChannels()
        val recent: List<String>
        synchronized(this) {
            val h = history.getOrPut(roomId) { ArrayDeque() }
            lines.forEach { h.addLast(it.take(160)) }
            while (h.size > MAX_LINES) h.removeFirst()
            recent = h.toList()
        }
        val latest = recent.last()
        val openRoom = PendingIntent.getActivity(
            context, roomId.hashCode(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_ROOM_ID, roomId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val style = NotificationCompat.InboxStyle()
        recent.takeLast(6).forEach { style.addLine(it) }
        val builder = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_changting)
            .setColor(COLOR_BRAND)
            .setContentTitle(roomName)
            .setContentText(latest)
            .setStyle(style)
            .setLargeIcon(letterIcon(roomName))
            .setContentIntent(openRoom)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        nm.notify(roomId, ROOM_NOTIF_ID, builder.build())
    }

    /** 群邀请：点通知回到消息列表（在那里接受 / 拒绝）。 */
    fun notifyInvite(roomId: String, roomName: String, text: String) {
        if (!areNotificationsEnabled()) return
        ensureChannels()
        synchronized(this) {
            val h = ArrayDeque<String>()
            h.addLast(text)
            history[roomId] = h
        }
        val openHome = PendingIntent.getActivity(
            context, HOME_REQ,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_changting)
            .setColor(COLOR_BRAND)
            .setContentTitle(roomName)
            .setContentText(text)
            .setLargeIcon(letterIcon(roomName))
            .setContentIntent(openHome)
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        nm.notify(roomId, ROOM_NOTIF_ID, builder.build())
    }

    /** 进入房间 / 接受或拒绝邀请 / 退出群聊后，撤掉该会话的通知。 */
    fun clearRoom(roomId: String) {
        synchronized(this) { history.remove(roomId) }
        nm.cancel(roomId, ROOM_NOTIF_ID)
    }

    /** 退出登录 / 关闭通知时清空全部消息通知。 */
    fun cancelAll() {
        val rooms = synchronized(this) {
            val keys = history.keys.toList()
            history.clear()
            keys
        }
        rooms.forEach { nm.cancel(it, ROOM_NOTIF_ID) }
    }

    /** 用会话名首字画一个圆角方形头像，作为通知大图标（不依赖网络）。 */
    private fun letterIcon(name: String): Bitmap {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = PALETTE[abs(name.hashCode()) % PALETTE.size]
        canvas.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), 26f, 26f, paint)
        paint.color = Color.WHITE
        paint.textSize = 66f
        paint.textAlign = Paint.Align.CENTER
        paint.isFakeBoldText = true
        val fm = paint.fontMetrics
        val text = name.trim().take(1).ifBlank { "亭" }
        canvas.drawText(text, size / 2f, size / 2f - (fm.ascent + fm.descent) / 2f, paint)
        return bmp
    }

    companion object {
        const val CHANNEL_MESSAGES = "messages"
        /** 旧版前台服务常驻通知渠道（仅用于升级后删除，不再创建）。 */
        private const val CHANNEL_SERVICE = "push_service"
        const val ROOM_NOTIF_ID = 2001
        private const val HOME_REQ = 100
        private const val MAX_LINES = 8
        private const val COLOR_BRAND = 0xFF07C160.toInt()
        private val PALETTE = intArrayOf(
            0xFF5B8FF9.toInt(), 0xFF61C06A.toInt(), 0xFFF6A623.toInt(), 0xFFE86A5C.toInt(),
            0xFF9B7EDE.toInt(), 0xFF3FB6C9.toInt(), 0xFFE489B5.toInt(), 0xFF7A8CA8.toInt()
        )
    }
}
