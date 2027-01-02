package ink.qingwu.changting.data

import kotlinx.serialization.json.*

@kotlinx.serialization.Serializable
data class Quote(val author: String, val text: String, val image: String? = null)

fun Message.quote(): Quote = when {
    redacted -> Quote("回复", "原消息已撤回")
    kind == "image" -> Quote(senderName, "[图片]", mediaUrl)
    kind == "encrypted" -> Quote(senderName, "[加密消息]")
    else -> Quote(senderName, body.take(240))
}

// Older clients stored the Matrix plain-text fallback verbatim, without the reply ID.
private val fallbackHeader = Regex("""^> <(@[^>\s]+:[^>\s]+)> ?""")

fun Message.withoutReplyFallback(): Message {
    if (kind !in listOf("text", "notice", "emote") || !body.startsWith("> ")) return this
    val raw = body.replace("\r\n", "\n")
    val split = raw.indexOf("\n\n")
    if (split <= 0 || split + 2 >= raw.length) return this
    val header = fallbackHeader.find(raw)
    if (header == null && relatesTo == null) return this
    val lines = raw.substring(0, split).lines()
    if (lines.any { !it.startsWith("> ") && it != ">" }) return this
    val sender = header?.groupValues?.get(1)
    val preview = lines.mapIndexed { index, line ->
        if (index == 0 && header != null) line.drop(header.value.length) else line.removePrefix(">").trimStart()
    }.joinToString("\n")
    return copy(body = raw.substring(split + 2), fallback = Quote(sender?.let { mxidLocalpart(it) } ?: "回复", preview.take(240)))
}

internal fun JsonObject.withReply(id: String?): JsonObject {
    if (id.isNullOrBlank()) return this
    return buildJsonObject {
        this@withReply.forEach { (key, value) -> put(key, value) }
        putJsonObject("m.relates_to") { putJsonObject("m.in_reply_to") { put("event_id", id) } }
    }
}

internal fun Message.replacement(text: String) = buildJsonObject {
    val updated = buildJsonObject {
        put("msgtype", "m.$kind")
        put("body", text)
        putMarkdown(text)
        if (kind == "image") {
            put("url", mediaUrl)
            put("filename", filename ?: "image")
            putJsonObject("info") {
                put("w", width)
                put("h", height)
                put("size", size)
                put("mimetype", mime)
            }
        }
    }
    updated.forEach { (key, value) -> put(key, value) }
    put("body", "* $text")
    put("m.new_content", updated)
    putJsonObject("m.relates_to") {
        put("rel_type", "m.replace")
        put("event_id", eventId)
    }
}
