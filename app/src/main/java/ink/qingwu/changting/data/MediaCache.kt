package ink.qingwu.changting.data

import android.util.Base64
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class MediaKind(val folder: String, val maxMiB: Int) {
    AVATAR("avatars", 32), IMAGE("images", 224)
}

data class StorageUsage(
    val historyBytes: Long,
    val messageCount: Long,
    val avatarBytes: Long,
    val imageBytes: Long,
    val resourceBytes: Long,
    val appBytes: Long,
    val capacity: Long,
    val available: Long
) {
    val cacheBytes get() = avatarBytes + imageBytes
    val totalBytes get() = maxOf(appBytes, historyBytes + cacheBytes + resourceBytes)
}

/** One private cache per login. Disk operations run on Dispatchers.IO. */
internal class MediaCache(private val root: File) {
    private val memory = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val originals = object : LruCache<String, ByteArray>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    fun trimMemory() { memory.evictAll(); originals.evictAll() }

    private val locks = Array(16) { Mutex() }
    private val revision = AtomicInteger()
    private val disk = Any()
    @Volatile private var disposed = false

    private fun folder(kind: MediaKind) = File(root, kind.folder)

    fun size(kind: MediaKind): Long = synchronized(disk) {
        folder(kind).listFiles()?.sumOf { it.length() } ?: 0L
    }

    fun clear(kind: MediaKind): Boolean = synchronized(disk) {
        revision.incrementAndGet()
        memory.snapshot().keys.filter { it.startsWith(kind.folder + "/") }.forEach { memory.remove(it) }
        if (kind == MediaKind.IMAGE) originals.evictAll()
        folder(kind).deleteRecursively()
    }

    fun dispose() = synchronized(disk) {
        revision.incrementAndGet()
        disposed = true
        trimMemory()
        root.deleteRecursively()
    }

    private fun fileFor(kind: MediaKind, key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        val flags = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        return File(folder(kind), Base64.encodeToString(digest, flags))
    }

    fun saveUpload(url: String, bytes: ByteArray, kind: MediaKind = MediaKind.IMAGE) = synchronized(disk) {
        if (!disposed && !url.startsWith("secure:")) {
            try {
                store(fileFor(kind, "${kind.folder}/0/$url"), bytes, kind.maxMiB * 1024L * 1024L)
            } catch (_: IOException) {
                // Cache pressure must not turn a successful upload into a failed message.
            }
        }
    }

    // Secure entries contain only the encrypted transport bytes. Never persist cleartext.
    suspend fun original(url: String, fetch: suspend () -> ByteArray?): ByteArray? {
        val version = revision.get()
        val key = memoryKey(url, MediaKind.IMAGE, null)
        return locks[key.hashCode() and 15].withLock {
            originals.get(key)?.let { return@withLock it }
            val file = fileFor(MediaKind.IMAGE, key)
            val local = try { if (file.isFile) file.readBytes() else null } catch (_: IOException) { null }
            val bytes = local ?: fetch() ?: return@withLock null
            synchronized(disk) {
                if (!disposed && version == revision.get()) {
                    if (bytes.size <= originals.maxSize()) originals.put(key, bytes)
                    if (local != null) file.setLastModified(System.currentTimeMillis())
                    else try {
                        store(file, bytes, MediaKind.IMAGE.maxMiB * 1024L * 1024)
                    } catch (_: IOException) { /* Still serve the in-memory result. */ }
                }
            }
            bytes
        }
    }

    private fun memoryKey(url: String, kind: MediaKind, pixels: Int?) = "${kind.folder}/${pixels ?: 0}/$url"

    fun cached(url: String, kind: MediaKind, pixels: Int?): ImageBitmap? =
        memory.get(memoryKey(url, kind, pixels))

    suspend fun load(
        url: String, kind: MediaKind, pixels: Int?,
        fetch: suspend () -> ByteArray?, decode: (ByteArray) -> ImageBitmap?
    ): ImageBitmap? {
        val version = revision.get()
        val key = memoryKey(url, kind, pixels)
        memory.get(key)?.let { return it }
        return locks[key.hashCode() and 15].withLock {
            memory.get(key)?.let { return@withLock it }
            val file = fileFor(kind, key)
            val source = if (!file.exists() && pixels != null)
                fileFor(kind, "${kind.folder}/0/$url") else file
            val cached = try {
                if (!url.startsWith("secure:") && source.isFile) decode(source.readBytes()) else null
            } catch (_: IOException) { null }
            val bytes = if (cached == null) fetch() ?: return@withLock null else null
            val bitmap = cached ?: decode(requireNotNull(bytes)) ?: return@withLock null
            synchronized(disk) {
                if (!disposed && revision.get() == version) {
                    memory.put(key, bitmap)
                    if (bytes == null) source.setLastModified(System.currentTimeMillis())
                    else if (!url.startsWith("secure:")) try {
                        store(file, bytes, kind.maxMiB * 1024L * 1024L)
                    } catch (_: IOException) {
                        // A full or evicted cache must not prevent displaying the downloaded bitmap.
                    }
                }
            }
            bitmap
        }
    }

    private fun store(file: File, bytes: ByteArray, limit: Long) {
        if (bytes.size > limit) return
        val dir = requireNotNull(file.parentFile)
        dir.mkdirs()
        val temp = File(dir, file.name + ".tmp")
        try {
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) return
        } finally {
            temp.delete()
        }
        val files = dir.listFiles() ?: return
        var size = files.sumOf { it.length() }
        if (size <= limit) return
        for (old in files.sortedBy { it.lastModified() }) {
            val length = old.length()
            if (old.delete()) size -= length
            if (size <= limit) break
        }
    }
}
