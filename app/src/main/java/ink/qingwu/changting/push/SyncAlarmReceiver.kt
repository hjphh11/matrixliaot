package ink.qingwu.changting.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import ink.qingwu.changting.ChangtingApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 后台心跳接收器：由 [SyncAlarm] 每分钟触发一次。
 *  - 先把下一次心跳排上（即使本轮异常也不会断掉）；
 *  - 进程可能正是被这次心跳拉起的：`Application.onCreate` 已恢复会话并启动 sync，这里只确保 sync 在跑；
 *  - 若当前尚未连上，用 `goAsync()` 短暂保持进程优先级，等首轮增量同步落地（新消息会在 processSync 里弹通知）。
 */
class SyncAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_PULSE) return
        val app = context.applicationContext as? ChangtingApp ?: return
        val repo = app.repo
        if (repo.session.value == null || !repo.pushEnabled.value) return
        SyncAlarm.schedule(context)
        repo.onAlarmPulse()
        if (repo.syncState.value.connected) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                repo.awaitFreshSync(timeoutMs = 12_000)
            } catch (e: Exception) {
                Log.w(TAG, "heartbeat sync wait failed: ${e.message}")
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    companion object {
        private const val TAG = "ChangtingPush"
        const val ACTION_PULSE = "ink.qingwu.changting.action.SYNC_PULSE"
    }
}
