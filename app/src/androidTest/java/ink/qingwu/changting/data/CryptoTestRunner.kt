package ink.qingwu.changting.data

import android.app.Instrumentation
import android.os.Bundle
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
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

    private suspend fun checkSticker(alice: MatrixCrypto, bob: MatrixCrypto, a: MatrixApi, room: String) {
        val sticker = buildJsonObject { put("body", "测试表情"); put("url", "mxc://test/sticker") }
        val sealed = alice.encrypt(a, room, sticker, buildJsonObject { put("algorithm", MEGOLM) }, "m.sticker")
        check("测试表情" !in sealed.toString())
        val received = bob.decrypt(room, buildJsonObject {
            put("type", "m.room.encrypted")
            put("event_id", "$" + "sticker")
            put("origin_server_ts", System.currentTimeMillis())
            put("sender", "@alice:test")
            put("content", sealed)
        })
        check(received?.str("msgtype") == "m.sticker" && received.str("url") == sticker.str("url"))
        check(alice.identity(a, "@alice:test") == "未设置")
    }

    private suspend fun checkMedia() {
        val sources = mutableMapOf<String, String>()
        val mixed = ink.qingwu.changting.ui.styledMessage("fallback",
            """<mx-reply>旧引用</mx-reply>IP:qq_caigou:<br><img data-mx-emoticon src="mxc://example.org/dog" alt=":dog:">你好:unknown:<img src="https://example.org/a" alt="安全回退">""", sources)
        check(sources.values.toList() == listOf("", "mxc://example.org/dog"))
        check(mixed.text == "IP:qq_caigou:\n:dog:你好:unknown:安全回退")
        val dir = java.io.File(targetContext.cacheDir, "cache-test-" + java.util.UUID.randomUUID())
        try {
            val a = MediaCache(java.io.File(dir, "a"))
            val b = MediaCache(java.io.File(dir, "b"))
            val key = "mxc://test/dog"
            var downloads = 0
            kotlinx.coroutines.coroutineScope {
                repeat(8) { launch {
                    check(a.original(key) { downloads++; kotlinx.coroutines.delay(20); byteArrayOf(1) }!!.single() == 1.toByte())
                } }
            }
            check(downloads == 1)
            check(b.original(key) { null } == null)
            a.trimMemory()
            val reopened = MediaCache(java.io.File(dir, "a"))
            check(reopened.original(key) { error("unexpected download") }!!.single() == 1.toByte())
            check(reopened.clear(MediaKind.IMAGE))
            check(reopened.original(key) { null } == null)
        } finally { dir.deleteRecursively() }
    }

    private fun checkRichText() {
        val rich = ink.qingwu.changting.ui.styledMessage("**粗体** 和 `code`", null)
        check(rich.text == "粗体 和 code" && rich.spanStyles.size >= 2) { "Markdown: $rich" }
        val html = ink.qingwu.changting.ui.styledMessage("纯文本",
            "<mx-reply>旧引用</mx-reply><b>正文</b><script>bad()</script><a href='javascript:bad()'>链接</a>")
        check(html.text == "正文链接" && html.getLinkAnnotations(0, html.length).isEmpty())
        val url = "https://github.com/matrix-construct/tuwunel"
        val outgoing = ink.qingwu.changting.ui.styledMessage("fallback",
            """前端：matrix-js-sdk<br>服务端：<br><a href="$url">$url</a>:qq_caigou:""",
            mutableMapOf())
        val prefix = "前端：matrix-js-sdk\n服务端：\n"
        check(outgoing.text == prefix + url + ":qq_caigou:")
        val end = prefix.length + url.length
        check(outgoing.getLinkAnnotations(0, prefix.length).isEmpty())
        check(outgoing.getLinkAnnotations(prefix.length, end).size == 1)
        check(outgoing.getLinkAnnotations(end - 1, end).size == 1)
        check(outgoing.getLinkAnnotations(end, outgoing.length).isEmpty())
    }

    private suspend fun exchange() {
        checkMedia()
        checkRichText()
        val profile = ServerProfile("test", "http://127.0.0.1:8189", "test", emptyList(), "/_matrix/client/v3", "legacy")
        fun api(id: String) = MatrixApi(profile, Session("@$id:test", id, id, profile = profile))
        val a = api("alice")
        val b = api("bob")
        val room = "!room:test"
        val alice = MatrixCrypto(targetContext, "@alice:test", "alice")
        val bob = MatrixCrypto(targetContext, "@bob:test", "bob")
        try {
            val initial = buildJsonObject { put("next_batch", "1"); putJsonObject("device_one_time_keys_count") {} }
            check(!bob.needsSync(initial, false))
            check(bob.needsSync(initial, true))
            val newRoom = Json.parseToJsonElement("""{"rooms":{"join":{"!room:test":{"state":{"events":[{"type":"m.room.encryption"}]}}}}}""").jsonObject
            check(bob.needsSync(newRoom, false))
            check(bob.needsSync(Json.parseToJsonElement("""{"to_device":{"events":[{}]}}""").jsonObject, false))
            bob.sync(b, initial)
            alice.sync(a, initial)
            val source = buildJsonObject { put("body", "你好，世界"); put("msgtype", "m.text")
                putJsonObject("m.mentions") { putJsonArray("user_ids") { add("@bob:test") } }
                putMarkdown("**你好，世界**") }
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
            var shield = ""
            val decoded = checkNotNull(bob.decrypt(room, event) { shield = it })
            check(shield.isNotBlank())
            check(plainPreview("**项目进度**") == "项目进度")
            check(decoded.mentions("@bob:test") && !decoded.mentions("@alice:test") && decoded.richBody() != null)
            checkSticker(alice, bob, a, room)
            check(decoded == source) { "Unable to decrypt" }
            val file = EncryptedMedia.upload(a, "attachment test".toByteArray())
            val bytes = requireNotNull(b.downloadMedia(requireNotNull(file.str("url"))))
            check(String(bytes) != "attachment test")
            check(String(EncryptedMedia.decrypt(file, bytes)) == "attachment test")
            bytes[0] = (bytes[0].toInt() xor 1).toByte()
            check(runCatching { EncryptedMedia.decrypt(file, bytes) }.isFailure)
            val secret = bob.recoveryKey(true)
            val cloud = bob.cloud(b, "create", secret)
            check(cloud.enabled && cloud.backedUp > 0) { "No cloud keys: $cloud" }
            val fresh = MatrixCrypto(targetContext, "@bob:test", "bob-fresh")
            try {
                check(runCatching { fresh.cloud(b, "restore", fresh.recoveryKey(true)) }.isFailure)
                check(fresh.cloud(b, "restore", secret).restored > 0) { "Cloud import failed" }
                check(fresh.decrypt(room, event) == source)
            } finally { fresh.dispose() }
            val partial = MatrixCrypto(targetContext, "@bob:test", "bob-partial")
            try {
                val id = checkNotNull(cipher.str("session_id"))
                check(!partial.recoverSession(b, room, id))
                partial.cloud(b, "resume", secret)
                check(!partial.recoverSession(b, room, "missing"))
                check(partial.recoverSession(b, room, id))
                check(partial.decrypt(room, event) == source)
                check(!partial.recoverSession(b, room, id))
            } finally { partial.dispose() }
            val second = MatrixCrypto(targetContext, "@alice:test", "alice-2")
            val secondApi = MatrixApi(profile, Session("@alice:test", "alice-2", "alice-2", profile = profile))
            try {
                check(second.trustedOnly(true))
                check(!second.trustedOnly(false))
                val backup = bob.exportKeys("local-test-passphrase")
                check(second.importKeys(backup, "local-test-passphrase") > 0)
                check(second.decrypt(room, event) == source) { "Backup restore failed" }
                second.sync(secondApi, initial)
                var token = 3
                suspend fun pump(c: MatrixCrypto, api: MatrixApi) {
                    val batch = api.sync(null, 0, "{}")
                    c.sync(api, buildJsonObject {
                        batch.forEach { (k, v) -> put(k, v) }
                        put("next_batch", (++token).toString())
                        putJsonObject("device_lists") { putJsonArray("changed") { add("@alice:test") } }
                    })
                }
                pump(alice, a)
                pump(second, secondApi)
                check(alice.devices(a).any { it.id == "alice-2" && it.trust == "未验证" })
                val first = requireNotNull(alice.verify(a, "request", "alice-2"))
                pump(second, secondApi)
                check(second.verify(secondApi, "poll")?.state == "请求验证")
                second.verify(secondApi, "cancel", first.id)
                pump(alice, a)
                check(alice.verify(a, "poll")?.state == "已取消")
                check(alice.devices(a).none { it.trust == "已验证" })
                suspend fun compare(): VerificationFlow {
                    val flow = requireNotNull(alice.verify(a, "request", "alice-2"))
                    pump(second, secondApi)
                    second.verify(secondApi, "accept", flow.id)
                    repeat(4) {
                        pump(alice, a)
                        alice.verify(a, "poll")
                        pump(second, secondApi)
                        second.verify(secondApi, "poll")
                    }
                    val symbols = alice.verify(a, "poll")?.symbols
                    check(symbols?.size == 7 && symbols == second.verify(secondApi, "poll")?.symbols)
                    return flow
                }
                val rejected = compare()
                second.verify(secondApi, "mismatch", rejected.id)
                pump(alice, a)
                check(alice.verify(a, "poll")?.state == "已取消")
                check(alice.devices(a).none { it.trust == "已验证" })
                check(second.devices(secondApi).none { it.trust == "已验证" })
                val flow = compare()
                alice.verify(a, "confirm", flow.id)
                second.verify(secondApi, "confirm", flow.id)
                repeat(3) { pump(alice, a); pump(second, secondApi) }
                check(alice.devices(a).any { it.id == "alice-2" && it.trust == "已验证" })
                check(second.devices(secondApi).any { it.id == "alice" && it.trust == "已验证" })
                alice.verify(a, "poll")
                second.verify(secondApi, "poll")
                check(alice.identity(a, "@alice:test", "fixture-password") == "已验证")
                check(bob.identity(b, "@bob:test", "fixture-password") == "已验证")
                pump(second, secondApi)
                val aliceRecovery = alice.recoveryKey(true)
                check(alice.cloud(a, "create", aliceRecovery).enabled)
                val same = checkNotNull(alice.verify(a, "requestQr", "alice-2"))
                pump(second, secondApi)
                second.verify(secondApi, "accept", same.id)
                pump(alice, a)
                val selfQr = checkNotNull(alice.verify(a, "show", same.id)?.qr)
                second.verify(secondApi, "scan", same.id, selfQr)
                pump(alice, a)
                check(alice.verify(a, "poll")?.state == "确认扫码")
                alice.verify(a, "confirmQr", same.id)
                repeat(3) { pump(second, secondApi); pump(alice, a) }
                second.verify(secondApi, "poll")
                alice.verify(a, "poll")
                check(second.identity(secondApi, "@alice:test") == "已验证")
                repeat(4) { pump(alice, a); pump(second, secondApi) }
                check(second.canSignContacts()) { "Missing signing key after verified device sync" }
                check(second.cloud(secondApi, "status").localKey) { "Backup key not available after device verification" }
                check(!second.cloud(secondApi, "status").enabled)
                check(second.cloud(secondApi, "restore").enabled)
                check(second.recoveryKey(false) == aliceRecovery)
                suspend fun relay(c: MatrixCrypto, api: MatrixApi): VerificationFlow? {
                    val batch = api.sync(null, 0, "{}")
                    c.sync(api, buildJsonObject {
                        batch.forEach { (k, v) -> put(k, v) }
                        put("next_batch", (++token).toString())
                        putJsonObject("device_lists") { putJsonArray("changed") { add("@alice:test"); add("@bob:test") } }
                    })
                    var last: VerificationFlow? = null
                    for (e in batch.arr("verification_events").orEmpty()) {
                        var clear: JsonObject? = null
                        c.decrypt(room, e.jsonObject, { clear = it })
                        last = c.receiveVerification(api, room, checkNotNull(clear) { "Encrypted verification not decrypted" })
                    }
                    return last
                }
                relay(alice, a)
                relay(bob, b)
                val contact = checkNotNull(alice.contact(a, "@bob:test", room))
                val inbound = relay(bob, b)
                check(inbound?.state == "请求验证") { "Missing contact request: $inbound" }
                bob.verify(b, "accept", contact.id)
                relay(alice, a)
                val qr = checkNotNull(alice.verify(a, "show", contact.id)?.qr) { "QR unavailable" }
                check(runCatching { bob.verify(b, "scan", contact.id, "bad") }.isFailure)
                val bitmap = ink.qingwu.changting.ui.qrBitmap(qr)
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                val luminance = com.google.zxing.RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
                val scan = com.google.zxing.qrcode.QRCodeReader().decode(
                    com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(luminance)))
                val segments = scan.resultMetadata[com.google.zxing.ResultMetadataType.BYTE_SEGMENTS] as List<*>
                val encoded = java.util.Base64.getEncoder().withoutPadding().encodeToString(segments.single() as ByteArray)
                bob.verify(b, "scan", contact.id, encoded)
                check(relay(alice, a)?.state == "确认扫码") { "QR scan acknowledgement missing" }
                alice.verify(a, "confirmQr", contact.id)
                repeat(3) { relay(bob, b); relay(alice, a) }
                check(alice.identity(a, "@bob:test") == "已验证") { "Alice did not trust Bob" }
                check(bob.identity(b, "@alice:test") == "已验证") { "Bob did not trust Alice" }
                bob.automaticBackup(b)
                val updated = bob.cloud(b, "status")
                check(updated.backedUp > cloud.backedUp && updated.backedUp == updated.total) { "Backup counts: $updated" }
                check(!bob.cloud(b, "pause").enabled)
                check(bob.cloud(b, "resume").enabled)
            } finally { second.dispose() }
        } finally {
            alice.dispose()
            bob.dispose()
        }
    }
}
