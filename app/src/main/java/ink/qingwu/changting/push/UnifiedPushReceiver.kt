package ink.qingwu.changting.push

import android.util.Log
import ink.qingwu.changting.ChangtingApp
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService as ConnectorPushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/**
 * UnifiedPush 客户端接收端（由 ntfy 等分发器回调，必须在 Manifest 中声明且不导出）。
 *
 * 这个 Service 跑在「长亭」自己的进程里，所以即使应用进程已被系统回收，
 * 分发器收到推送后也会把进程拉起来执行 onMessage —— 这就是真·离线推送的唤醒入口。
 * 具体业务全部交给 [ink.qingwu.changting.data.ChatRepository] 的 onUnifiedPush* 方法。
 */
class UnifiedPushReceiver : ConnectorPushService() {

    private val repo get() = (application as ChangtingApp).repo

    /** 分发器分配了新的推送端点：上报给 Matrix 服务器注册 pusher。 */
    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        Log.i(TAG, "onNewEndpoint instance=$instance endpoint=${endpoint.url}")
        runCatching { repo.onUnifiedPushEndpoint(endpoint.url) }
            .onFailure { Log.w(TAG, "onNewEndpoint failed: ${it.message}") }
    }

    /** 收到一条推送：内容为 Matrix 推送网关格式 JSON（由 ntfy 的 Matrix 网关转发而来）。 */
    override fun onMessage(message: PushMessage, instance: String) {
        Log.i(TAG, "onMessage instance=$instance bytes=${message.content.size} decrypted=${message.decrypted}")
        runCatching { repo.onUnifiedPushMessage(message.content) }
            .onFailure { Log.w(TAG, "onMessage failed: ${it.message}") }
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        Log.w(TAG, "onRegistrationFailed instance=$instance reason=$reason")
        runCatching { repo.onUnifiedPushRegistrationFailed(reason.name) }
    }

    override fun onUnregistered(instance: String) {
        Log.w(TAG, "onUnregistered instance=$instance")
        runCatching { repo.onUnifiedPushUnregistered() }
    }

    companion object {
        private const val TAG = "ChangtingPush"
    }
}
