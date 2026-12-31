package ink.qingwu.changting.push

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

/**
 * 无前台服务时的后台心跳：用 AlarmManager 约每分钟唤醒一次进程。
 *
 * 设计取舍（1.4.0 起不再使用前台服务，因此**没有任何常驻通知**）：
 *  - 进程活着时，sync 长轮询本来就在实时收消息，心跳触发只是 no-op；
 *  - 进程被系统回收 / 从最近任务划掉后，下一次心跳会把进程拉起（Application.onCreate → bootstrap → 长轮询），
 *    消息延迟上限约等于心跳间隔（默认 60 秒）；加入电池优化白名单后进程通常不会被冻结 / 回收，延迟为秒级；
 *  - 心跳是一次性的，每次触发后由 [SyncAlarmReceiver] 重新排下一次；开机 / 应用更新由 [BootReceiver] 重排。
 */
object SyncAlarm {

    private const val TAG = "ChangtingPush"
    private const val REQ_CODE = 4301

    /** 心跳间隔：60 秒。进程被杀后最迟约 1 分钟恢复实时接收。 */
    const val HEARTBEAT_MS = 60_000L

    fun schedule(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntent(context)
        val triggerAt = System.currentTimeMillis() + HEARTBEAT_MS
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                // 没有精确闹钟权限（Android 14+ 新装默认不给）：退化为非精确但仍能在低电耗模式触发的闹钟
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (e: SecurityException) {
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi) }
                .onFailure { Log.w(TAG, "schedule heartbeat failed: ${it.message}") }
        } catch (e: Exception) {
            Log.w(TAG, "schedule heartbeat failed: ${e.message}")
        }
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        runCatching { am?.cancel(pendingIntent(context)) }
    }

    /** 当前是否已排了下一次心跳（调试 / 状态展示用）。 */
    fun isScheduled(context: Context): Boolean =
        PendingIntent.getBroadcast(
            context, REQ_CODE,
            Intent(context, SyncAlarmReceiver::class.java).setAction(SyncAlarmReceiver.ACTION_PULSE),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) != null

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context, REQ_CODE,
            Intent(context, SyncAlarmReceiver::class.java).setAction(SyncAlarmReceiver.ACTION_PULSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}
