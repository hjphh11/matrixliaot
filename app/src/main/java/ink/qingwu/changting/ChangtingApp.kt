package ink.qingwu.changting

import android.app.Application
import ink.qingwu.changting.data.ChatRepository

class ChangtingApp : Application() {
    val updates by lazy { AppUpdates(this) }
    lateinit var repo: ChatRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repo = ChatRepository(this)
        repo.bootstrap()
    }
}
