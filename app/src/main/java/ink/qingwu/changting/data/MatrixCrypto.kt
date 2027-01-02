package ink.qingwu.changting.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import org.matrix.rustcomponents.sdk.crypto.*
import uniffi.matrix_sdk_crypto.DecryptionSettings
import uniffi.matrix_sdk_crypto.TrustRequirement

internal fun JsonObject.isVerification() = str("type")?.startsWith("m.key.verification.") == true ||
    (str("type") == "m.room.message" && obj("content")?.str("msgtype") == "m.key.verification.request")

internal fun JsonObject.asSticker() = JsonObject(this + ("msgtype" to JsonPrimitive("m.sticker")))

internal const val MEGOLM = "m.megolm.v1.aes-sha2"

private fun ByteArray.b64() = Base64.getEncoder().withoutPadding().encodeToString(this)
private fun random(size: Int) = ByteArray(size).also { SecureRandom().nextBytes(it) }

// The Rust store is scoped to a single Matrix device. Its password is wrapped by Android Keystore.
internal class MatrixCrypto(context: Context, private val user: String, private val device: String, private val wasEncrypted: (String) -> Boolean = { false }) {
    private val id = MessageDigest.getInstance("SHA-256").digest("$user|$device".toByteArray())
        .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    private val folder = File(context.noBackupFilesDir, "olm-$id")
    private val alias = "changting-$id"
    private val lock = Mutex()
    private val decryptSettings = DecryptionSettings(TrustRequirement.UNTRUSTED)
    private var disposed = false
    private val engine = lazy {
        check(user.isNotBlank() && device.isNotBlank()) { "登录会话缺少账号或设备 ID，请保留数据并核对登录状态" }
        check(folder.isDirectory || folder.mkdirs()) { "无法访问加密存储，请检查可用空间" }
        val file = File(folder, "store.key")
        check(file.exists() || folder.listFiles()?.all { it.name == "store.tmp" } == true) {
            "本机密钥文件缺失，请保留应用数据并从原设备导出密钥"
        }
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        check(file.exists() || !keys.containsAlias(alias)) { "本机加密存储不完整，请保留数据并检查原设备密钥" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val password = if (file.exists()) {
            val bytes = file.readBytes()
            cipher.init(Cipher.DECRYPT_MODE, keys.getKey(alias, null) as SecretKey,
                GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.doFinal(bytes, 12, bytes.size - 12)
        } else {
            val key = KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes("GCM").setEncryptionPaddings("NoPadding").setKeySize(256).build())
            }.generateKey()
            cipher.init(Cipher.ENCRYPT_MODE, key)
            random(32).also {
                val tmp = File(folder, "store.tmp")
                tmp.writeBytes(cipher.iv + cipher.doFinal(it))
                check(tmp.renameTo(file))
            }
        }
        OlmMachine(user, device, folder.path, password.b64())
    }

    private val security = DeviceSecurity(user, device)

    suspend fun trustedOnly(enabled: Boolean? = null) = lock.withLock {
        check(!disposed)
        enabled?.let { engine.value.setOnlyAllowTrustedDevices(it) }
        engine.value.getOnlyAllowTrustedDevices()
    }

    suspend fun devices(api: MatrixApi, login: JsonArray = api.loginDevices()) = lock.withLock {
        check(!disposed)
        val machine = engine.value
        val available = refreshOwnKeys(api, machine)
        security.devices(login, machine.takeIf { available })
    }

    // A failed upload, unrelated federated query or queued verification must not
    // prevent a read of this account. Leave the SDK queue intact for sync.
    private fun refreshOwnKeys(api: MatrixApi, machine: OlmMachine): Boolean {
        machine.updateTrackedUsers(listOf(user))
        val body = buildJsonObject { putJsonObject("device_keys") { putJsonArray(user) {} } }
        val raw = api.keyRequest("/keys/query", body.toString(), false)
        val response = Json.parseToJsonElement(raw).jsonObject
        check(response.obj("failures").isNullOrEmpty() && response.obj("device_keys") != null) {
            "服务器未完整返回本账号的设备密钥，请稍后重试"
        }
        if (response.obj("device_keys")?.obj(user).isNullOrEmpty()) return false
        machine.markRequestAsSent(java.util.UUID.randomUUID().toString(), RequestType.KEYS_QUERY, raw)
        return true
    }

    private val backup = CloudBackup(folder)
    private var pendingIdentity: BootstrapCrossSigningResult? = null

    suspend fun cloud(api: MatrixApi, action: String, secret: String? = null) = lock.withLock {
        check(!disposed)
        backup.run(api, engine.value, action, secret)
    }

    // Empty key counts and device list metadata are present even in plain-text accounts.
    fun needsSync(response: JsonObject, encryptedRoom: Boolean): Boolean {
        if (encryptedRoom || engine.isInitialized() || backup.isEnabled()) return true
        if (!response.obj("to_device")?.arr("events").isNullOrEmpty()) return true
        return response.obj("rooms")?.obj("join").orEmpty().values.any { room ->
            fun relevant(section: String) = room.objOrNull()?.obj(section)?.arr("events").orEmpty().any {
                val event = it.objOrNull() ?: return@any false
                when (event.str("type")) {
                    "m.room.encryption", "m.room.encrypted" -> true
                    else -> event.isVerification()
                }
            }
            relevant("state") || relevant("timeline")
        }
    }

    suspend fun automaticBackup(api: MatrixApi) = lock.withLock {
        if (!disposed && backup.isEnabled()) backup.automatic(api, engine.value)
    }

    private val recoveryLock = Mutex()
    private val attempts = android.util.LruCache<Pair<String, String>, Long>(128)

    // Fetch a single missing Megolm session without holding up the sync loop during HTTP.
    suspend fun recoverSession(api: MatrixApi, room: String, id: String, retry: Boolean = false): Boolean =
        recoveryLock.withLock {
            val key = room to id
            val now = android.os.SystemClock.elapsedRealtime()
            if (!retry && attempts.get(key)?.let { now - it < 60000 } == true) return@withLock false
            val version = lock.withLock {
                if (disposed || !backup.isEnabled()) null else engine.value.getBackupKeys()?.backupVersion()
            } ?: return@withLock false
            attempts.put(key, now)
            val box = api.backupSession(version, room, id) ?: return@withLock false
            lock.withLock { !disposed && backup.importSession(engine.value, version, room, id, box) }
        }

    suspend fun recoveryKey(new: Boolean) = lock.withLock {
        check(!disposed)
        if (new) BackupRecoveryKey().toBase58() else checkNotNull(engine.value.getBackupKeys()?.recoveryKey()).toBase58()
    }

    private suspend fun track(api: MatrixApi, peer: String) {
        val machine = engine.value
        machine.updateTrackedUsers(listOf(user, peer).distinct())
        machine.outgoingRequests().forEach { process(api, machine, it) }
    }

    suspend fun identity(api: MatrixApi, peer: String, password: String? = null) = lock.withLock {
        check(!disposed)
        val machine = engine.value
        if (peer == user && password == null) {
            if (!refreshOwnKeys(api, machine)) return@withLock "暂无设备密钥"
        } else track(api, peer)
        if (password != null) {
            check(peer == user)
            val query = buildJsonObject { putJsonObject("device_keys") { putJsonArray(user) {} } }
            val existing = Json.parseToJsonElement(api.keyRequest("/keys/query", query.toString(), false)).jsonObject
            check(existing.obj("failures").isNullOrEmpty() && existing.obj("device_keys")?.obj(user) != null)
            check(existing.obj("master_keys")?.get(user) == null) { "已有身份，请在已验证设备上确认本机" }
            val result = pendingIdentity ?: machine.bootstrapCrossSigning().also { pendingIdentity = it }
            result.uploadKeysRequest?.let { process(api, machine, it) }
            val keys = result.uploadSigningKeysRequest
            api.uploadIdentity(buildJsonObject {
                put("master_key", Json.parseToJsonElement(checkNotNull(keys.masterKey)))
                put("self_signing_key", Json.parseToJsonElement(checkNotNull(keys.selfSigningKey)))
                put("user_signing_key", Json.parseToJsonElement(checkNotNull(keys.userSigningKey)))
            }, password)
            api.uploadSignatures(result.uploadSignatureRequest.body)
            pendingIdentity = null
        }
        when {
            pendingIdentity != null && user == peer -> "未设置"
            machine.getIdentity(peer, 0u) == null -> "未设置"
            machine.isIdentityVerified(peer) -> "已验证"
            else -> "未验证"
        }
    }

    suspend fun canSignContacts() = lock.withLock {
        !disposed && engine.value.crossSigningStatus().hasUserSigning
    }

    suspend fun contact(api: MatrixApi, peer: String, room: String) = lock.withLock {
        check(!disposed)
        track(api, peer)
        val machine = engine.value
        check(machine.crossSigningStatus().hasUserSigning) { "请先在安全与隐私中设置身份，或通过已验证设备同步身份密钥" }
        security.contact(machine, peer, room) { body ->
            val request = Json.parseToJsonElement(body).jsonObject
            val payload = JsonObject(request + ("msgtype" to JsonPrimitive("m.key.verification.request")))
            sendVerification(api, room, "m.room.message", java.util.UUID.randomUUID().toString(), payload.toString())
        }
        step(api, "poll", null, null)
    }

    suspend fun receiveVerification(api: MatrixApi, room: String, event: JsonObject) = lock.withLock {
        check(!disposed)
        val peer = requireNotNull(event.str("sender"))
        if (event.obj("content")?.str("msgtype") == "m.key.verification.request") track(api, peer)
        security.receive(engine.value, peer, room, event)
        engine.value.outgoingRequests().forEach { process(api, engine.value, it) }
        step(api, "poll", null, null)
    }

    suspend fun verify(api: MatrixApi, action: String, target: String? = null, code: String? = null) = lock.withLock {
        check(!disposed)
        val result = step(api, action, target, code)
        if (result?.state == "完成" && result.peer == user) {
            val machine = engine.value
            // Let the SDK request secrets only after it has authenticated the other device.
            if (machine.getUserDevices(user, 0u).any {
                    it.deviceId == result.device && !it.isBlocked && (it.crossSigningTrusted || it.locallyTrusted)
                }) {
                try {
                    machine.getMissingSessions(listOf(user))?.let { process(api, machine, it) }
                    machine.queryMissingSecretsFromOtherSessions()
                    machine.outgoingRequests().forEach { process(api, machine, it) }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { /* Pending requests remain in the SDK for the next sync. */ }
            }
        }
        result
    }

    private suspend fun step(api: MatrixApi, action: String, target: String?, code: String?) =
        security.step(api, engine.value, action, target, code) { room, type, id, body ->
            sendVerification(api, room, type, id, body)
        }

    private val encryptedRooms = mutableSetOf<String>()

    private suspend fun sendVerification(api: MatrixApi, room: String, type: String, id: String, body: String): String {
        val machine = engine.value
        val content = Json.parseToJsonElement(body).jsonObject
        val config = api.stateContent(room, "m.room.encryption")
        val payload = if (config == null) {
            check(room !in encryptedRooms && !wasEncrypted(room)) { "无法确认加密状态" }
            content
        } else {
            encryptedRooms.add(room)
            encryptLocked(api, room, content, config, type)
        }
        val eventId = api.sendMessage(room, id, payload, config != null, type)
        machine.markRequestAsSent(id, RequestType.ROOM_MESSAGE, buildJsonObject { put("event_id", eventId) }.toString())
        return eventId
    }

    suspend fun exportKeys(password: String) = lock.withLock {
        check(!disposed && password.length >= 12)
        engine.value.exportRoomKeys(password, 500000)
    }

    suspend fun importKeys(data: String, password: String) = lock.withLock {
        check(!disposed)
        engine.value.importRoomKeys(data, password, object : ProgressListener {
            override fun onProgress(progress: Int, total: Int) = Unit
        }).imported
    }

    suspend fun dispose() = lock.withLock {
        disposed = true
        if (engine.isInitialized()) engine.value.close()
        folder.deleteRecursively()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }

    private val backupRequests = android.util.LruCache<String, Long>(8)

    // The Rust SDK imports signing secrets. The backup secret additionally needs to be
    // matched to the current, trusted server backup before storing it in the SDK.
    private fun acceptBackupKey(api: MatrixApi, machine: OlmMachine, event: JsonObject) {
        if (event.str("type") != "m.secret.send" || event.str("sender") != user || event.str("recipient") != user) return
        val content = event.obj("content") ?: return
        if (content.str("name") != "m.megolm_backup.v1") return
        val id = content.str("request_id") ?: return
        val requested = backupRequests.get(id) ?: return
        if (android.os.SystemClock.elapsedRealtime() - requested > 600000) return
        val sender = event.obj("sender_device_keys")?.str("device_id") ?: return
        if (machine.getUserDevices(user, 0u).none {
                it.deviceId == sender && !it.isBlocked && (it.crossSigningTrusted || it.locallyTrusted)
            }) return
        val key = BackupRecoveryKey.fromBase64(content.str("secret") ?: return)
        val remote = api.backupVersion() ?: return
        val version = remote.str("version") ?: return
        val public = key.megolmV1PublicKey()
        if (remote.str("algorithm") != public.backupAlgorithm ||
            remote.obj("auth_data")?.str("public_key") != public.publicKey ||
            !machine.verifyBackup(remote.toString()).trusted) return
        val saved = machine.getBackupKeys()
        if (saved != null && saved.backupVersion() != version) return
        machine.saveRecoveryKey(key, version)
        backupRequests.remove(id)
    }

    private suspend fun process(api: MatrixApi, machine: OlmMachine, request: Request) {
        fun submit(id: String, type: RequestType, path: String, body: String) {
            val response = api.keyRequest(path, body, type == RequestType.TO_DEVICE)
            if (type == RequestType.KEYS_QUERY || type == RequestType.KEYS_CLAIM) {
                check(Json.parseToJsonElement(response).jsonObject.obj("failures").isNullOrEmpty()) { "部分设备密钥不可用" }
            }
            machine.markRequestAsSent(id, type, response)
        }
        when (request) {
            is Request.KeysUpload -> submit(request.requestId, RequestType.KEYS_UPLOAD, "/keys/upload", request.body)
            is Request.KeysQuery -> submit(request.requestId, RequestType.KEYS_QUERY, "/keys/query",
                buildJsonObject { putJsonObject("device_keys") { request.users.forEach { putJsonArray(it) {} } } }.toString())
            is Request.KeysClaim -> submit(request.requestId, RequestType.KEYS_CLAIM, "/keys/claim",
                buildJsonObject { put("one_time_keys", Json.encodeToJsonElement(request.oneTimeKeys)) }.toString())
            is Request.ToDevice -> {
                val json = Json.parseToJsonElement(request.body).jsonObject
                val body = if ("messages" in json) json else buildJsonObject { put("messages", json) }
                if (request.eventType == "m.secret.request") {
                    body.obj("messages")?.obj(user).orEmpty().values.forEach { entry ->
                        val content = entry.objOrNull()
                        if (content?.str("name") == "m.megolm_backup.v1" && content.str("action") == "request") {
                            content.str("request_id")?.let { backupRequests.put(it, android.os.SystemClock.elapsedRealtime()) }
                        }
                    }
                }
                submit(request.requestId, RequestType.TO_DEVICE,
                    "/sendToDevice/${android.net.Uri.encode(request.eventType)}/${android.net.Uri.encode(request.requestId)}", body.toString())
            }
            is Request.RoomMessage -> sendVerification(api, request.roomId, request.eventType, request.requestId, request.content)
            is Request.SignatureUpload -> machine.markRequestAsSent(request.requestId,
                RequestType.SIGNATURE_UPLOAD, api.uploadSignatures(request.body))
            else -> Unit
        }
    }

    suspend fun sync(api: MatrixApi, response: JsonObject) = lock.withLock {
        if (disposed) return@withLock
        val machine = engine.value
        val devices = response.obj("device_lists")
        fun JsonArray.ids() = mapNotNull { it.strOrNull() }
        val counts = response.obj("device_one_time_keys_count").orEmpty().mapValues { it.value.jsonPrimitive.int }
        val changed = machine.receiveSyncChanges(response.obj("to_device")?.toString() ?: """{"events":[]}""",
            DeviceLists(devices?.arr("changed")?.ids().orEmpty(), devices?.arr("left")?.ids().orEmpty()),
            counts, response.arr("device_unused_fallback_key_types")?.ids(), response.str("next_batch").orEmpty(), decryptSettings)
        val incoming = response.obj("to_device")?.arr("events").orEmpty()
        if (backupRequests.size() > 0 && incoming.none { it.objOrNull()?.str("type") == "m.secret.send" } &&
            incoming.any { it.objOrNull()?.str("type") == "m.room.encrypted" }) {
            for (item in changed.toDeviceEvents) {
                try {
                    acceptBackupKey(api, machine, Json.parseToJsonElement(item).jsonObject)
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { /* Recovery by manually entered key remains available. */ }
            }
        }
        // Secret replies must use an Olm session even if we have never sent an encrypted chat.
        try {
            if (response.obj("to_device")?.arr("events").orEmpty().any {
                    val event = it.objOrNull()
                    event?.str("sender") == user && event.str("type") == "m.secret.request"
                }) {
                machine.getMissingSessions(listOf(user))?.let { process(api, machine, it) }
            }
            machine.outgoingRequests().forEach { process(api, machine, it) }
        }
        catch (_: MatrixException) { /* pending requests remain in the SDK */ }
    }

    suspend fun encrypt(api: MatrixApi, room: String, content: JsonObject, config: JsonObject, type: String = "m.room.message"): JsonObject = lock.withLock {
        encryptLocked(api, room, content, config, type)
    }

    private suspend fun encryptLocked(api: MatrixApi, room: String, content: JsonObject, config: JsonObject, type: String): JsonObject {
        check(!disposed && config.str("algorithm") == MEGOLM) { "不支持此加密算法" }
        val machine = engine.value
        val users = api.joinedMembers(room).map { it.userId }
        check(user in users) { "无法确认群成员" }
        machine.updateTrackedUsers(users)
        machine.outgoingRequests().filterNot { it is Request.RoomMessage }.forEach { process(api, machine, it) }
        machine.getMissingSessions(users)?.let { process(api, machine, it) }
        val settings = EncryptionSettings(EventEncryptionAlgorithm.MEGOLM_V1_AES_SHA2,
            ((config.long("rotation_period_ms") ?: 604800000L) / 1000).coerceIn(1, 604800).toULong(),
            (config.long("rotation_period_msgs") ?: 100L).coerceIn(1, 100).toULong(),
            HistoryVisibility.JOINED, machine.getOnlyAllowTrustedDevices(), true)
        machine.shareRoomKey(room, users, settings).forEach { process(api, machine, it) }
        return Json.parseToJsonElement(machine.encrypt(room, type, content.toString())).jsonObject
    }

    fun decrypt(room: String, event: JsonObject, verification: ((JsonObject) -> Unit)? = null, report: (String) -> Unit = {}): JsonObject? = runCatching {
        if (disposed) return null
        val clear = engine.value.decryptRoomEvent(event.toString(), room, false, true, decryptSettings)
        val json = Json.parseToJsonElement(clear.clearEvent).jsonObject
        if (json.isVerification()) {
            verification?.invoke(JsonObject(event + json))
            return null
        }
        if (json.str("type") !in setOf("m.room.message", "m.sticker")) return null
        val shield = clear.shieldState
        report(when {
            shield.color == ShieldColor.NONE -> "SDK 未发现身份异常"
            else -> when (shield.code?.name) {
                "UNKNOWN_DEVICE" -> "未知设备"
                "UNSIGNED_DEVICE" -> "设备未签名"
                "UNVERIFIED_IDENTITY" -> "发送者身份未验证"
                "MISMATCHED_SENDER" -> "发送者不匹配"
                "VERIFICATION_VIOLATION" -> "已验证身份发生变化"
                else -> "无法确认发送设备身份"
            }
        })
        json.obj("content")?.let { if (json.str("type") == "m.sticker") it.asSticker() else it }
    }.getOrNull()
}

internal object EncryptedMedia {
    private fun transform(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        require(key.size == 32 && iv.size == 16)
        return Cipher.getInstance("AES/CTR/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            doFinal(data)
        }
    }

    suspend fun upload(api: MatrixApi, bytes: ByteArray): JsonObject {
        val key = random(32)
        val iv = random(8) + ByteArray(8)
        val encrypted = transform(bytes, key, iv)
        val uri = api.uploadMedia(encrypted, "attachment", "application/octet-stream")
        return buildJsonObject {
            put("url", uri)
            put("v", "v2")
            put("iv", iv.b64())
            putJsonObject("key") {
                put("alg", "A256CTR")
                put("kty", "oct")
                put("ext", true)
                putJsonArray("key_ops") { add("encrypt"); add("decrypt") }
                put("k", Base64.getUrlEncoder().withoutPadding().encodeToString(key))
            }
            putJsonObject("hashes") { put("sha256", MessageDigest.getInstance("SHA-256").digest(encrypted).b64()) }
        }
    }

    fun decrypt(file: JsonObject, bytes: ByteArray): ByteArray {
        require(file.str("v") == "v2" && file.obj("key")?.str("alg") == "A256CTR")
        val hash = Base64.getDecoder().decode(requireNotNull(file.obj("hashes")?.str("sha256")))
        require(MessageDigest.isEqual(hash, MessageDigest.getInstance("SHA-256").digest(bytes)))
        return transform(bytes, Base64.getUrlDecoder().decode(requireNotNull(file.obj("key")?.str("k"))),
            Base64.getDecoder().decode(requireNotNull(file.str("iv"))))
    }
}
