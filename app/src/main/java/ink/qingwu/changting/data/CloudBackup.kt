package ink.qingwu.changting.data

import java.io.File
import kotlinx.serialization.json.*
import org.matrix.rustcomponents.sdk.crypto.*

internal data class BackupStatus(
    val enabled: Boolean,
    val remote: Boolean,
    val localKey: Boolean,
    val total: Long,
    val backedUp: Long,
    val restored: Long = 0,
    val skipped: Int = 0
)

// Only the opt-in flag is kept outside the SDK's encrypted, per-device store.
internal class CloudBackup(folder: File) {
    private val enabled = File(folder, "automatic-backup")
    private var lastCheck = 0L
    private var activeVersion: String? = null

    fun isEnabled() = enabled.exists()

    private fun unpack(key: BackupRecoveryKey, room: String, id: String, session: JsonObject?): JsonObject? = runCatching {
        val box = requireNotNull(session?.obj("session_data"))
        val json = key.decryptV1(requireNotNull(box.str("ephemeral")), requireNotNull(box.str("mac")),
            requireNotNull(box.str("ciphertext")))
        val data = Json.parseToJsonElement(json).jsonObject
        JsonObject(data + mapOf("room_id" to JsonPrimitive(room), "session_id" to JsonPrimitive(id)))
    }.getOrNull()

    fun importSession(machine: OlmMachine, version: String, room: String, id: String, box: JsonObject): Boolean {
        if (!isEnabled()) return false
        val saved = machine.getBackupKeys() ?: return false
        if (saved.backupVersion() != version) return false
        val clear = unpack(saved.recoveryKey(), room, id, box) ?: return false
        val result = machine.importRoomKeysFromBackup(JsonArray(listOf(clear)).toString(), version,
            object : ProgressListener { override fun onProgress(progress: Int, total: Int) = Unit })
        return result.imported > 0
    }

    fun automatic(api: MatrixApi, machine: OlmMachine) {
        if (!enabled.exists()) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastCheck != 0L && now - lastCheck < 30000) return
        lastCheck = now
        val counts = machine.roomKeyCounts()
        if (machine.backupEnabled() && counts.total == counts.backedUp) return
        run(api, machine, "sync")
    }

    fun run(api: MatrixApi, machine: OlmMachine, action: String, secret: String? = null): BackupStatus {
        if (action == "pause") {
            check(!enabled.exists() || enabled.delete())
        }
        var remote = api.backupVersion()
        val saved = machine.getBackupKeys()
        val local = saved?.recoveryKey()
        var restored = 0L
        var skipped = 0
        if (action == "create") {
            check(remote == null) { "服务器已有备份，请使用原恢复密钥" }
            val key = BackupRecoveryKey.fromBase58(requireNotNull(secret))
            val public = key.megolmV1PublicKey()
            val auth = buildJsonObject { put("public_key", public.publicKey) }
            val body = buildJsonObject {
                put("algorithm", public.backupAlgorithm)
                putJsonObject("auth_data") {
                    put("public_key", public.publicKey)
                    put("signatures", Json.encodeToJsonElement(machine.sign(auth.toString())))
                }
            }
            val created = Json.parseToJsonElement(api.keyRequest("/room_keys/version", body.toString(), false)).jsonObject
            remote = requireNotNull(api.backupVersion())
            check(remote.str("version") == created.str("version"))
        }
        val version = remote?.str("version")
        val publicKey = remote?.obj("auth_data")?.str("public_key")
        check(remote == null || (!version.isNullOrBlank() && !publicKey.isNullOrBlank() &&
            remote.str("algorithm") == "m.megolm_backup.v1.curve25519-aes-sha2")) {
            "服务器备份信息不完整或格式不受支持，请在原设备检查备份"
        }
        val matches = local != null && version != null && saved.backupVersion() == version &&
            local.megolmV1PublicKey().publicKey == publicKey
        if (action !in listOf("status", "pause")) {
            check(version != null) { "没有可用的云备份" }
            val key = if (secret != null) try { BackupRecoveryKey.fromBase58(secret.trim()) }
            catch (_: Exception) { error("恢复密钥格式无效，请粘贴原设备保存的完整恢复密钥") } else
                checkNotNull(local?.takeIf { matches }) { "备份版本已变化，请重新输入恢复密钥" }
            val public = key.megolmV1PublicKey()
            check(remote.str("algorithm") == public.backupAlgorithm && public.publicKey == publicKey) {
                "恢复密钥与服务器备份不匹配"
            }
            if (!matches || activeVersion != version || !machine.backupEnabled()) {
                if (saved?.backupVersion() != null && saved.backupVersion() != version) machine.disableBackup()
                machine.enableBackupV1(public, version)
                machine.saveRecoveryKey(key, version)
                activeVersion = version
            }
            if (action == "restore") {
                val rooms = requireNotNull(api.backupKeys(version).obj("rooms"))
                val batch = ArrayList<JsonObject>()
                fun flush() {
                    if (batch.isEmpty()) return
                    val result = machine.importRoomKeysFromBackup(JsonArray(batch).toString(), version,
                        object : ProgressListener { override fun onProgress(progress: Int, total: Int) = Unit })
                    restored += result.imported
                    skipped += batch.size - result.total.toInt()
                    batch.clear()
                }
                for ((room, data) in rooms) {
                    for ((id, session) in data.objOrNull()?.obj("sessions").orEmpty()) {
                        val clear = unpack(key, room, id, session.objOrNull())
                        if (clear == null) { skipped++; continue }
                        batch.add(clear)
                        if (batch.size == 100) flush()
                    }
                }
                flush()
            }
            if (!enabled.exists()) check(enabled.createNewFile())
            // Bound sync work. The SDK retains unacknowledged batches for the next attempt.
            // A later upload failure must not mask a successful import or block local decryption.
            for (batchIndex in 0 until when (action) { "restore" -> 0; "sync" -> 1; else -> 10 }) {
                val request = machine.backupRoomKeys() as? Request.KeysBackup ?: break
                check(request.version == version)
                val payload = Json.parseToJsonElement(request.rooms).jsonObject
                val body = if ("rooms" in payload) payload else buildJsonObject { put("rooms", payload) }
                val response = api.backupKeys(version, body.toString())
                machine.markRequestAsSent(request.requestId, RequestType.KEYS_BACKUP, response.toString())
            }
        }
        val counts = machine.roomKeyCounts()
        val available = matches || action !in listOf("status", "pause")
        return BackupStatus(enabled.exists() && available, remote != null, available, counts.total, counts.backedUp, restored, skipped)
    }
}
