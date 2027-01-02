package ink.qingwu.changting.push

import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.work.Worker
import androidx.work.WorkerParameters
import ink.qingwu.changting.ChangtingApp
import ink.qingwu.changting.MainActivity
import ink.qingwu.changting.R

class MessageReminder(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext as ChangtingApp
        val repo = app.repo
        val room = inputData.getString("room") ?: return Result.failure()
        val event = inputData.getString("event") ?: return Result.failure()
        val notifier = PushNotifier(app)
        if (repo.session.value?.userId != inputData.getString("account") ||
            !repo.pushEnabled.value || !notifier.areNotificationsEnabled() ||
            repo.rooms.value.none { it.roomId == room && it.membership == "join" }) return Result.success()
        notifier.ensureChannels()
        val intent = Intent(app, MainActivity::class.java).apply {
            action = "reminder.$event"
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_ROOM_ID, room)
            putExtra("reminder_event", event)
        }
        val notification = NotificationCompat.Builder(app, PushNotifier.CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat_changting).setContentTitle("长亭 · 消息提醒")
            .setContentText("点击查看之前标记的消息").setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(app, 0, intent, PendingIntent.FLAG_IMMUTABLE))
            .build()
        app.getSystemService(NotificationManager::class.java).notify("reminder.$event", 2002, notification)
        return Result.success()
    }
}
