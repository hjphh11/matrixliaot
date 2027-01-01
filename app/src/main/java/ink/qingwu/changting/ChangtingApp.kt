package ink.qingwu.changting

import android.app.Application
import ink.qingwu.changting.data.ChatRepository

class ChangtingApp : Application(), coil.ImageLoaderFactory {
    override fun newImageLoader() = coil.ImageLoader.Builder(this)
        .components {
            if (android.os.Build.VERSION.SDK_INT >= 28) add(coil.decode.ImageDecoderDecoder.Factory())
            else add(coil.decode.GifDecoder.Factory())
        }
        .diskCachePolicy(coil.request.CachePolicy.DISABLED)
        .build()

    val updates by lazy { AppUpdates(this) }
    lateinit var repo: ChatRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repo = ChatRepository(this)
        repo.bootstrap()
    }
}
