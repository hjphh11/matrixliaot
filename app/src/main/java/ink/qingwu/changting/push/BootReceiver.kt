package ink.qingwu.changting.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import ink.qingwu.changting.ChangtingApp

/**
 * 开机 / 应用更新后自动恢复后台连接（无需用户手动打开 App）。
 *
 * 进程被系统拉起时 [ChangtingApp.onCreate] 已同步完成 `ChatRepository.bootstrap()`（恢复会话、启动 sync、
 * 按当前模式启用 UnifiedPush 或本机保活），这里只做一次兜底性的模式应用与日志。
 * Android 14+ 本应用使用 remoteMessaging 类型的前台服务，可从 BOOT_COMPLETED 启动（不受 dataSync 的启动限制）。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        val app = context.applicationContext as? ChangtingApp ?: return
        Log.i(TAG, "received $action, restoring background connection")
        runCatching { app.repo.onSystemBoot() }
            .onFailure { Log.w(TAG, "onSystemBoot failed: ${it.message}") }
    }

    companion object {
        private const val TAG = "ChangtingPush"
    }
}
