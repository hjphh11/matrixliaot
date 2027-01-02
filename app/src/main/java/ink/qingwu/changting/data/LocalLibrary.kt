package ink.qingwu.changting.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID

internal fun InputStream.readAttachment(): ByteArray {
    val buffer = ByteArray(64 * 1024)
    val out = ByteArrayOutputStream()
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        require(out.size() + n <= 25 * 1024 * 1024) { "附件不能超过 25 MB" }
        out.write(buffer, 0, n)
    }
    require(out.size() > 0) { "不能发送空文件" }
    return out.toByteArray()
}

@Serializable
data class SavedItem(val id: String, val message: Message, val sticker: Boolean, val added: Long)

class LocalLibrary(private val context: Context, private val user: () -> String?) {
    private val prefs = context.getSharedPreferences("local_library", 0)
    val revision = MutableStateFlow(0L)
    private val lock = Any()

    // Each login has a private directory. Never derive a path from a remote event or filename.
    fun current(): String = synchronized(lock) {
        val key = checkNotNull(user())
        prefs.getString(key, null) ?: UUID.randomUUID().toString().also { prefs.edit().putString(key, it).apply() }
    }
    private fun folder(account: String) = File(context.noBackupFilesDir, "library-$account")
    private fun file(account: String, id: String, suffix: String) =
        File(folder(account), UUID.fromString(id).toString() + suffix)

    fun clearSession() = synchronized(lock) {
        val key = user() ?: return@synchronized
        val account = prefs.getString(key, null) ?: return@synchronized
        prefs.edit().clear().apply()
        folder(account).deleteRecursively()
        revision.value++
    }

    fun attachment(item: SavedItem) = file(current(), item.id, ".bin")
    fun exists(item: SavedItem) = file(current(), item.id, ".json").exists()

    suspend fun list(): List<SavedItem> = withContext(Dispatchers.IO) {
        val account = current()
        val dir = folder(account)
        synchronized(lock) {
            val key = "aemeath-v1:$account"
            if (!prefs.getBoolean(key, false) && user() != null && current() == account) {
                dir.mkdirs()
                val existing = dir.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull {
                    runCatching { Json.decodeFromString<SavedItem>(it.readText()) }.getOrNull()
                }.filter { it.sticker }.map { file(account, it.id, ".bin") }
                val names = context.assets.list("aemeath").orEmpty().sorted()
                names.forEachIndexed { index, name ->
                    val bytes = context.assets.open("aemeath/$name").use { it.readBytes() }
                    val id = UUID.nameUUIDFromBytes(bytes).toString()
                    if (file(account, id, ".json").exists() || existing.any {
                            it.length() == bytes.size.toLong() && it.readBytes().contentEquals(bytes)
                        }) return@forEachIndexed
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    val m = Message(id, "", checkNotNull(user()), "我", 0, "sticker", name, "local",
                        "image/png", opts.outWidth, opts.outHeight, bytes.size.toLong(), name)
                    file(account, id, ".bin").writeBytes(bytes)
                    val temp = file(account, id, ".tmp")
                    temp.writeText(Json.encodeToString(SavedItem(id, m, true, (names.size - index).toLong())))
                    check(temp.renameTo(file(account, id, ".json")))
                }
                prefs.edit().putBoolean(key, true).apply()
            }
        }
        dir.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull {
            runCatching { Json.decodeFromString<SavedItem>(it.readText()) }.getOrNull()
        }.sortedByDescending { it.added }
    }

    suspend fun store(account: String, message: Message, sticker: Boolean, bytes: ByteArray?) {
        val id = UUID.nameUUIDFromBytes("$sticker:${message.eventId}".toByteArray()).toString()
        val item = SavedItem(id, message, sticker, System.currentTimeMillis())
        val dir = folder(account)
        val temp = File(dir, "${UUID.randomUUID()}.tmp")
        try {
            dir.mkdirs()
            if (bytes != null) temp.writeBytes(bytes)
            synchronized(lock) {
                check(user() != null && account == current())
                if (bytes != null) check(temp.renameTo(file(account, id, ".bin")))
                temp.writeText(Json.encodeToString(item))
                check(temp.renameTo(file(account, id, ".json")))
                revision.value++
            }
        } finally { temp.delete() }
    }

    fun remove(item: SavedItem) = synchronized(lock) {
        file(current(), item.id, ".json").delete()
        attachment(item).delete()
        revision.value++
    }

    fun background(room: String) = prefs.getString("bg:${current()}:$room", null)
    fun backgroundFile(id: String) = file(current(), id, ".wall")

    fun setBackground(room: String, value: String?) = synchronized(lock) {
        val previous = background(room)
        prefs.edit().putString("bg:${current()}:$room", value).apply()
        if (previous != null && !previous.startsWith("#") && previous != value) backgroundFile(previous).delete()
        revision.value++
    }

    suspend fun importImage(uri: Uri, room: String? = null) = withContext(Dispatchers.IO) {
        val account = current()
        val bytes = checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readAttachment() }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        require(opts.outWidth > 0 && opts.outHeight > 0) { "无法识别图片" }
        val id = UUID.randomUUID().toString()
        if (room == null) {
            val name = "表情包." + (opts.outMimeType?.substringAfter('/') ?: "png")
            store(account, Message(id, "", checkNotNull(user()), "我", System.currentTimeMillis(), "image", name,
                "local", opts.outMimeType, opts.outWidth, opts.outHeight, bytes.size.toLong(), name), true, bytes)
        } else {
            val dir = folder(account)
            dir.mkdirs()
            val target = file(account, id, ".wall")
            target.writeBytes(bytes)
            synchronized(lock) {
                check(account == current())
                setBackground(room, id)
            }
        }
    }
}
