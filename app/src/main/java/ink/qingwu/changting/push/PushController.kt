package ink.qingwu.changting.push

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * 推送 / 后台策略的统一入口：开关通知时同步启停「后台心跳（AlarmManager）+ 定期兜底（WorkManager）」。
 *
 * 1.4.0 起不再使用前台服务，因此**没有常驻通知**；后台实时接收依靠进程内的 sync 长轮询，
 * 进程被系统回收后由 [SyncAlarm]（约 1 分钟）拉起，最坏情况下由 [SyncWorker]（约 15 分钟）兜底。
 * UnifiedPush 就绪时由 [ChatRepository] 停用本入口（改由分发器推送唤醒）。
 */
object PushController {

    private const val WORK_NAME = "changting-periodic-sync"
    private const val INTERVAL_MINUTES = 15L

    fun enable(context: Context) {
        SyncAlarm.schedule(context)
        schedulePeriodicSync(context)
    }

    fun disable(context: Context) {
        SyncAlarm.cancel(context)
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    fun schedulePeriodicSync(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag("changting-sync")
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
        )
    }
}
