package ink.qingwu.changting.data

import android.app.Instrumentation
import android.os.Bundle
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*

/** Run against tools/crypto_test_server.py on the emulator host. Uses disposable devices only. */
class CryptoTestRunner : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = runCatching { runBlocking { exchange() } }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply {
            putString("exchange", result.exceptionOrNull()?.stackTraceToString()?.take(1800) ?: "PASS")
        })
    }

    private suspend fun exchange() {
        val profile = ServerProfile("test", "http://127.0.0.1:8189", "test", emptyList(), "/_matrix/client/v3", "legacy")
        fun api(id: String) = MatrixApi(profile, Session("@$id:test", id, id, profile = profile))
        val a = api("alice")
        val b = api("bob")
        val room = "!room:test"
        val alice = MatrixCrypto(targetContext, "@alice:test", "alice")
        val bob = MatrixCrypto(targetContext, "@bob:test", "bob")
        try {
            val initial = buildJsonObject { put("next_batch", "1"); putJsonObject("device_one_time_keys_count") {} }
            bob.sync(b, initial)
            alice.sync(a, initial)
            val source = buildJsonObject { put("body", "你好，世界"); put("msgtype", "m.text") }
            val cipher = alice.encrypt(a, room, source, buildJsonObject { put("algorithm", MEGOLM) })
            check(!cipher.toString().contains("你好") && cipher.str("algorithm") == MEGOLM)
            bob.sync(b, b.sync(null, 0, "{}"))
            val event = buildJsonObject {
                put("type", "m.room.encrypted")
                put("event_id", "$" + "test")
                put("origin_server_ts", System.currentTimeMillis())
                put("sender", "@alice:test")
                put("content", cipher)
            }
            check(bob.decrypt(room, event) == source) { "Unable to decrypt" }
            val file = EncryptedMedia.upload(a, "attachment test".toByteArray())
            val bytes = requireNotNull(b.downloadMedia(requireNotNull(file.str("url"))))
            check(String(bytes) != "attachment test")
            check(String(EncryptedMedia.decrypt(file, bytes)) == "attachment test")
            bytes[0] = (bytes[0].toInt() xor 1).toByte()
            check(runCatching { EncryptedMedia.decrypt(file, bytes) }.isFailure)
        } finally {
            alice.dispose()
            bob.dispose()
        }
    }
}
