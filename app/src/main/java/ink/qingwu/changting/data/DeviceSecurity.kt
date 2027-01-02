package ink.qingwu.changting.data

import kotlinx.serialization.json.*
import org.matrix.rustcomponents.sdk.crypto.*

internal data class LoginDevice(val id: String, val name: String, val ip: String?, val seen: Long?, val trust: String)
internal data class VerificationFlow(val id: String, val device: String, val state: String, val symbols: List<Int> = emptyList(),
    val peer: String = "", val qr: String? = null, val canScan: Boolean = false, val canShow: Boolean = false)

internal class DeviceSecurity(private val user: String, private val device: String) {
    private val methods = listOf("m.sas.v1", "m.qr_code.show.v1", "m.qr_code.scan.v1", "m.reciprocate.v1")
    private var showing: QrCode? = null
    private var scanning: QrCode? = null
    private var preferQr = false

    private fun begin(request: VerificationRequest, qr: Boolean) {
        current = request
        showing = null
        scanning = null
        preferQr = qr
        started = android.os.SystemClock.elapsedRealtime()
    }

    suspend fun contact(machine: OlmMachine, peer: String, room: String,
                        send: suspend (String) -> String) {
        check(current == null && peer != user) { "已有验证正在进行" }
        val content = checkNotNull(machine.verificationRequestContent(peer, methods)) { "对方尚未设置跨设备身份" }
        val id = send(content)
        begin(checkNotNull(machine.requestVerification(peer, room, id, methods)), true)
    }

    fun receive(machine: OlmMachine, peer: String, room: String, event: JsonObject) {
        if (peer == user) return
        machine.receiveVerificationEvent(event.toString(), room)
        if (current != null) return
        machine.getVerificationRequests(peer).firstOrNull {
            it.roomId() == room && !it.isPassive() && !it.isCancelled() && !it.isDone()
        }?.let { begin(it, true) }
    }
    private var current: VerificationRequest? = null
    private var started = 0L

    fun devices(login: JsonArray, machine: OlmMachine?): List<LoginDevice> {
        val known = machine?.getUserDevices(user, 0u).orEmpty().associateBy { it.deviceId }
        return login.map {
            val d = it.jsonObject
            val id = requireNotNull(d.str("device_id"))
            val key = known[id]
            val state = when {
                id == device -> "本机"
                key == null -> "未知"
                key.isBlocked -> "已屏蔽"
                key.locallyTrusted || key.crossSigningTrusted -> "已验证"
                else -> "未验证"
            }
            LoginDevice(id, d.str("display_name") ?: key?.displayName ?: "未知", d.str("last_seen_ip"), d.long("last_seen_ts"), state)
        }.sortedByDescending { it.id == device }
    }

    suspend fun step(api: MatrixApi, machine: OlmMachine, action: String, target: String?, code: String?,
                     sendRoom: suspend (String, String, String, String) -> Unit): VerificationFlow? {
        suspend fun send(out: OutgoingVerificationRequest?) {
            when (out) {
                null -> return
                is OutgoingVerificationRequest.InRoom -> sendRoom(out.roomId, out.eventType, out.requestId, out.content)
                is OutgoingVerificationRequest.ToDevice -> {
                    val payload = Json.parseToJsonElement(out.body).jsonObject
                    val body = if ("messages" in payload) payload else buildJsonObject { put("messages", payload) }
                    val path = "/sendToDevice/${android.net.Uri.encode(out.eventType)}/${android.net.Uri.encode(out.requestId)}"
                    val response = api.keyRequest(path, body.toString(), true)
                    machine.markRequestAsSent(out.requestId, RequestType.TO_DEVICE, response)
                }
            }
        }
        suspend fun confirm(result: ConfirmVerificationResult?) {
            checkNotNull(result).requests.forEach { send(it) }
            result.signatureRequest?.let { api.uploadSignatures(it.body) }
        }
        val initiating = action == "request" || action == "requestQr"
        if (initiating) {
            check(current == null && target != device)
            val qr = action == "requestQr" && machine.getIdentity(user, 0u) != null
            val offered = if (qr) methods else listOf("m.sas.v1")
            val result = requireNotNull(machine.requestVerificationWithDevice(user, requireNotNull(target), offered))
            begin(result.verification, qr)
            try { send(result.request) } catch (e: Exception) {
                current?.cancel()
                current = null
                throw e
            }
        }
        if (current == null) {
            machine.getVerificationRequests(user).firstOrNull {
                !it.isPassive() && !it.isCancelled() && !it.isDone() && it.roomId() == null
            }?.let { begin(it, true) }
        }
        val request = current ?: return null
        val id = request.flowId()
        if (!initiating && action != "poll") check(target == id) { "验证会话已更改" }
        val peer = request.otherUserId()
        val other = request.otherDeviceId().orEmpty()
        fun status(state: String) = VerificationFlow(id, other, state, peer = peer)
        val verification = machine.getVerification(peer, id)
        val sas = verification?.asSas()
        val qr = scanning ?: showing ?: verification?.asQr()
        if (request.isDone() || request.isCancelled() || request.isPassive() || qr?.isCancelled() == true) {
            current = null
            showing = null
            scanning = null
            return status(when {
                !request.isDone() -> "已取消"
                peer == user -> "完成"
                machine.isIdentityVerified(peer) -> "身份已验证"
                else -> "身份未确认"
            })
        }
        val timeout = android.os.SystemClock.elapsedRealtime() - started >= 300000
        if (timeout || action == "cancel" || action == "mismatch") {
            current = null
            showing = null
            scanning = null
            send(if (action == "mismatch" && sas != null) sas.cancel("m.mismatched_sas") else request.cancel())
            return status(if (timeout) "已超时" else "已取消")
        }
        if (action == "accept") send(request.accept(methods))
        if (!request.weStarted() && !request.isReady() && sas == null && qr == null) return status("请求验证")
        if (action == "scan") {
            val result = checkNotNull(request.scanQrCode(requireNotNull(code))) { "二维码与当前验证不匹配" }
            scanning = result.qr
            send(result.request)
            return status("等待对方")
        }
        if (action == "show") {
            showing = checkNotNull(request.startQrVerification()) { "需要先设置跨设备身份" }
        }
        val display = showing ?: qr
        if (display != null && sas == null) {
            if (display.hasBeenScanned()) {
                if (action != "confirmQr") return status("确认扫码")
                confirm(display.confirm())
                return status("等待对方")
            }
            if (display.state() is QrCodeState.Started && showing != null) {
                return status("请对方扫码").copy(qr = checkNotNull(display.generateQrCode()))
            }
            return status("等待对方")
        }
        if (sas == null) {
            val theirs = request.theirSupportedMethods().orEmpty()
            val hasIdentity = machine.getIdentity(user, 0u) != null
            val scan = hasIdentity && "m.qr_code.show.v1" in theirs
            val show = hasIdentity && "m.qr_code.scan.v1" in theirs
            if (request.isReady() && preferQr && (scan || show) && action != "sas") {
                return status("选择验证方式").copy(canScan = scan, canShow = show)
            }
            if (request.isReady() && (request.weStarted() || action == "sas")) {
                send(request.startSasVerification()?.request)
            }
            return status("等待对方")
        }
        if (sas.state() is SasState.Started) send(sas.accept())
        if (sas.state() is SasState.KeysExchanged) {
            val symbols = sas.getEmojiIndices().orEmpty()
            check(symbols.size == 7 && symbols.all { it in 0..63 })
            if (action != "confirm") return status("核对表情").copy(symbols = symbols)
            confirm(sas.confirm())
        }
        return status("等待对方")
    }
}
