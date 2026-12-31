package ink.qingwu.changting.push

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import ink.qingwu.changting.ChangtingApp

/**
 * WorkManager 定期兜底（最快 15 分钟一次）：
 * 进程被系统回收 / 前台服务没起来时，由系统按约束把进程拉起来，Application.onCreate 会恢复会话并启动 sync，
 * 这里只等待首轮增量同步落地（新消息会在 processSync 里直接弹通知），然后结束。
 */
class SyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? ChangtingApp ?: return Result.success()
        val repo = app.repo
        if (repo.session.value == null) return Result.success()
        if (!repo.pushEnabled.value) return Result.success()
        repo.refreshNotificationPermission()
        val ok = repo.awaitFreshSync(timeoutMs = 40_000)
        Log.i(TAG, "periodic sync sweep finished, fresh=$ok")
        return Result.success()
    }

    companion object {
        private const val TAG = "ChangtingPush"
    }
}
