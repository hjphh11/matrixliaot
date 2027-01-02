package ink.qingwu.changting

import android.app.Application
import ink.qingwu.changting.data.ChatRepository

class ChangtingApp : Application(), coil.ImageLoaderFactory {
    override fun newImageLoader() = coil.ImageLoader.Builder(this)
        .memoryCache {
            coil.memory.MemoryCache.Builder(this@ChangtingApp).maxSizeBytes(8 * 1024 * 1024).build()
        }
        .components {
            if (android.os.Build.VERSION.SDK_INT >= 28) add(coil.decode.ImageDecoderDecoder.Factory())
            else add(coil.decode.GifDecoder.Factory())
        }
        .diskCachePolicy(coil.request.CachePolicy.DISABLED)
        .build()

    val updates by lazy { AppUpdates(this) }
    lateinit var repo: ChatRepository
        private set

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN && ::repo.isInitialized) repo.trimMediaMemory()
    }

    override fun onCreate() {
        super.onCreate()
        repo = ChatRepository(this)
        repo.bootstrap()
    }
}
