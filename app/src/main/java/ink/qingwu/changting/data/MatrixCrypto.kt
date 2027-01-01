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

internal const val MEGOLM = "m.megolm.v1.aes-sha2"

private fun ByteArray.b64() = Base64.getEncoder().withoutPadding().encodeToString(this)
private fun random(size: Int) = ByteArray(size).also { SecureRandom().nextBytes(it) }

// The Rust store is scoped to a single Matrix device. Its password is wrapped by Android Keystore.
internal class MatrixCrypto(context: Context, private val user: String, private val device: String) {
    private val id = MessageDigest.getInstance("SHA-256").digest("$user|$device".toByteArray())
        .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    private val folder = File(context.noBackupFilesDir, "olm-$id")
    private val alias = "changting-$id"
    private val lock = Mutex()
    private val decryptSettings = DecryptionSettings(TrustRequirement.UNTRUSTED)
    private var disposed = false
    private val engine = lazy {
        check(folder.isDirectory || folder.mkdirs())
        val file = File(folder, "store.key")
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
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

    suspend fun dispose() = lock.withLock {
        disposed = true
        if (engine.isInitialized()) engine.value.close()
        folder.deleteRecursively()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }

    private fun process(api: MatrixApi, machine: OlmMachine, request: Request) {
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
                submit(request.requestId, RequestType.TO_DEVICE,
                    "/sendToDevice/${android.net.Uri.encode(request.eventType)}/${android.net.Uri.encode(request.requestId)}", body.toString())
            }
            else -> Unit
        }
    }

    suspend fun sync(api: MatrixApi, response: JsonObject) = lock.withLock {
        if (disposed) return@withLock
        val machine = engine.value
        val devices = response.obj("device_lists")
        fun JsonArray.ids() = mapNotNull { it.strOrNull() }
        val counts = response.obj("device_one_time_keys_count").orEmpty().mapValues { it.value.jsonPrimitive.int }
        machine.receiveSyncChanges(response.obj("to_device")?.toString() ?: """{"events":[]}""",
            DeviceLists(devices?.arr("changed")?.ids().orEmpty(), devices?.arr("left")?.ids().orEmpty()),
            counts, response.arr("device_unused_fallback_key_types")?.ids(), response.str("next_batch").orEmpty(), decryptSettings)
        // A network failure here must not reprocess a successfully received batch.
        try { machine.outgoingRequests().forEach { process(api, machine, it) } }
        catch (_: MatrixException) { /* pending requests remain in the SDK */ }
    }

    suspend fun encrypt(api: MatrixApi, room: String, content: JsonObject, config: JsonObject): JsonObject = lock.withLock {
        check(!disposed && config.str("algorithm") == MEGOLM) { "不支持此加密算法" }
        val machine = engine.value
        val users = api.joinedMembers(room).map { it.userId }
        check(user in users) { "无法确认群成员" }
        machine.updateTrackedUsers(users)
        machine.outgoingRequests().forEach { process(api, machine, it) }
        machine.getMissingSessions(users)?.let { process(api, machine, it) }
        val settings = EncryptionSettings(EventEncryptionAlgorithm.MEGOLM_V1_AES_SHA2,
            ((config.long("rotation_period_ms") ?: 604800000L) / 1000).coerceIn(1, 604800).toULong(),
            (config.long("rotation_period_msgs") ?: 100L).coerceIn(1, 100).toULong(),
            HistoryVisibility.JOINED, false, true)
        machine.shareRoomKey(room, users, settings).forEach { process(api, machine, it) }
        Json.parseToJsonElement(machine.encrypt(room, "m.room.message", content.toString())).jsonObject
    }

    fun decrypt(room: String, event: JsonObject): JsonObject? = runCatching {
        if (disposed) return null
        val clear = engine.value.decryptRoomEvent(event.toString(), room, false, true, decryptSettings)
        val json = Json.parseToJsonElement(clear.clearEvent).jsonObject
        if (json.str("type") != "m.room.message") return null
        json.obj("content")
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
