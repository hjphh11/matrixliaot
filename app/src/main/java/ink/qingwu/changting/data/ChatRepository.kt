package ink.qingwu.changting.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.PowerManager
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import ink.qingwu.changting.push.PushController
import ink.qingwu.changting.push.PushNotifier
import java.io.File
import java.util.Random
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.unifiedpush.android.connector.UnifiedPush

/**
 * 长亭的业务层：登录/退出、sync 长轮询、把 Matrix 事件落进本地 SQLite、以及聊天里会用到的一切动作。
 * UI 只读这里的 StateFlow。
 */
class ChatRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("changting", Context.MODE_PRIVATE)
    private val db = ChatDb(appContext)
    @Volatile private var media: MediaCache? = null

    internal fun trimMediaMemory() { media?.trimMemory() }

    private fun startMediaCache() {
        val id = prefs.getString("media_id", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("media_id", it).apply()
        }
        media = MediaCache(File(appContext.cacheDir, "media/$id"))
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private var api: MatrixApi? = null
    @Volatile private var crypto: MatrixCrypto? = null
    val pinnedEvents = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    private val pinLock = Mutex()
    private fun rememberPins(room: String, state: JsonObject) {
        val ids = state.arr("pinned").orEmpty().mapNotNull { it.strOrNull() }.distinct()
        db.putMeta("pins:$room", state.toString())
        pinnedEvents.update { it + (room to ids) }
    }

    suspend fun refreshPins(room: String) {
        val client = api ?: return
        db.getMeta("pins:$room")?.let {
            if (room !in pinnedEvents.value) rememberPins(room, Json.parseToJsonElement(it).jsonObject)
        }
        pinLock.withLock {
            val current = client.stateContent(room, "m.room.pinned_events") ?: buildJsonObject {}
            if (api === client) rememberPins(room, current)
        }
    }

    suspend fun pinEvent(room: String, id: String, pin: Boolean) = pinLock.withLock {
        val client = api ?: error("请重新登录")
        val state = client.stateContent(room, "m.room.pinned_events") ?: buildJsonObject {}
        val ids = state.arr("pinned").orEmpty().mapNotNull { it.strOrNull() }.filter { it != id }
        val next = JsonObject(state + ("pinned" to JsonArray((if (pin) ids + id else ids).map { JsonPrimitive(it) })))
        client.putState(room, "m.room.pinned_events", next)
        if (api === client) rememberPins(room, next)
    }

    suspend fun enableEncryption(room: String) {
        val client = api ?: error("请重新登录")
        val config = buildJsonObject { put("algorithm", MEGOLM) }
        if (client.stateContent(room, "m.room.encryption") == null) client.putState(room, "m.room.encryption", config)
        if (api === client) { db.setEncrypted(room); refreshFromDb() }
    }

    private suspend fun encryption(client: MatrixApi, room: String): JsonObject? {
        check(api === client)
        val config = client.stateContent(room, "m.room.encryption")
        check(api === client && db.getRoom(room)?.membership == "join")
        if (config == null) {
            check(db.getRoom(room)?.encrypted == false) { "无法确认加密状态，已停止发送" }
        } else {
            db.setEncrypted(room)
            check(config.str("algorithm") == MEGOLM) { "不支持此加密算法" }
        }
        return config
    }

    private fun encryptedContent(content: JsonObject): JsonObject {
        val url = content.str("url") ?: return content
        check(url.startsWith("secure:")) { "请重新发送加密附件" }
        val descriptor = Json.parseToJsonElement(requireNotNull(db.getMeta(url)))
        val fields = (content - "url").toMutableMap()
        fields["file"] = descriptor
        content.obj("m.new_content")?.let { fields["m.new_content"] = encryptedContent(it) }
        return JsonObject(fields)
    }

    private suspend fun sendEvent(client: MatrixApi, room: String, txn: String, content: JsonObject): String {
        val config = encryption(client, room)
        val sticker = content.str("msgtype") == "m.sticker"
        val eventType = if (sticker) "m.sticker" else "m.room.message"
        val payload = if (sticker) JsonObject(content - "msgtype") else content
        val url = content.str("url")
        if (config == null) {
            check(url?.startsWith("secure:") != true && content.obj("file") == null)
            return client.sendMessage(room, txn, payload, eventType = eventType)
        }
        val clear = encryptedContent(payload)
        val encrypted = try {
            checkNotNull(crypto).encrypt(client, room, clear, config, eventType)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (api === client) actionMessage.value = when {
                e.message?.contains("unsigned devices", ignoreCase = true) == true ->
                    "存在未签名的设备。请先在聊天信息中的端到端加密页面核对设备。"
                else -> "无法安全加密，消息未发送。请检查网络和设备验证状态后重试。"
            }
            throw e
        }
        check(api === client)
        return client.sendMessage(room, txn, encrypted, encrypted = true)
    }

    private fun storeFile(file: JsonObject): String {
        val value = file.toString()
        val key = "secure:" + java.util.Base64.getUrlEncoder().encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))
        db.putMeta(key, value)
        return key
    }

    private suspend fun upload(client: MatrixApi, room: String, bytes: ByteArray, name: String, mime: String) =
        if (encryption(client, room) == null) client.uploadMedia(bytes, name, mime)
        else storeFile(EncryptedMedia.upload(client, bytes))

    private suspend fun download(client: MatrixApi, url: String, thumb: Int? = null): ByteArray? {
        val cache = media?.takeIf { client === api }
        if (!url.startsWith("secure:")) {
            return if (thumb != null || cache == null) client.downloadMedia(url, thumb)
            else cache.original(url) { client.downloadMedia(url) }
        }
        val file = Json.parseToJsonElement(db.getMeta(url) ?: return null).jsonObject
        val uri = file.str("url") ?: return null
        val bytes = (if (cache == null) client.downloadMedia(uri)
            else cache.original("cipher/$url") { client.downloadMedia(uri) }) ?: return null
        return EncryptedMedia.decrypt(file, bytes)
    }
    private var syncJob: Job? = null
    /** 下一轮 sync 是否走 timeout=0 的立即请求（下拉刷新 / 回到前台 / 手动重同步）。 */
    @Volatile
    private var kickImmediate = false
    private val notifier = PushNotifier(appContext)

    /** 增量同步里攒下来的待提醒事件（只在 sync 线程里读写，processSync 末尾统一发出）。 */
    private val pendingNotices = ArrayList<IncomingNotice>()
    /** 已提醒过的 event_id（防止并发/重放同步导致同一事件重复弹通知）。 */
    private val notifiedEventIds = LinkedHashSet<String>()

    @Volatile
    private var activeRoomId: String? = null
    private val typingSentAt = HashMap<String, Long>()
    private var directMap: MutableMap<String, MutableList<String>> = HashMap()

    val session = MutableStateFlow<Session?>(null)
    val library = LocalLibrary(appContext) { session.value?.userId }

    val messageRevision = MutableStateFlow(0L)
    val rooms = MutableStateFlow<List<RoomSummary>>(emptyList())
    val contacts = MutableStateFlow<List<Contact>>(emptyList())
    val messages = MutableStateFlow<Map<String, List<Message>>>(emptyMap())
    val typing = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val roomMembers = MutableStateFlow<Map<String, List<Member>>>(emptyMap())
    val syncState = MutableStateFlow(SyncState())
    val loginProgress = MutableStateFlow("")
    val directory = MutableStateFlow(DirectoryState())
    val actionMessage = MutableStateFlow<String?>(null)
    val pushEnabled = MutableStateFlow(prefs.getBoolean("push_enabled", true))
    val notificationsAllowed = MutableStateFlow(true)
    val batteryOptimizationIgnored = MutableStateFlow(false)
    val unifiedPush = MutableStateFlow(
        UnifiedPushState(
            distributor = prefs.getString("up_distributor", null),
            endpoint = prefs.getString("up_endpoint", null),
            gateway = prefs.getString("up_gateway", null),
            connected = prefs.getBoolean("up_connected", false),
            lastPushAt = prefs.getLong("up_last_push_at", 0L)
        )
    )

    init {
        notifier.ensureChannels()
        refreshNotificationPermission()
        refreshBatteryOptimization()
    }

    private data class IncomingNotice(
        val roomId: String,
        val sender: String,
        val preview: String,
        val ts: Long,
        val eventId: String,
        val mentioned: Boolean = false
    )

    // ------------------------------------------------------------------ 会话生命周期

    fun bootstrap() {
        if (session.value != null) return
        val saved = prefs.getString("session", null) ?: return
        val s = runCatching { json.decodeFromString<Session>(saved) }.getOrNull() ?: return
        val mApi = MatrixApi(s.profile, s)
        mApi.onSessionUpdated = { updated -> saveSession(updated) }
        db.setSelf(s.userId)
        crypto = MatrixCrypto(appContext, s.userId, s.deviceId) { db.getRoom(it)?.encrypted == true }
        api = mApi
        startMediaCache()
        session.value = s
        loadDirectMap()
        loadRoomsFromDb()
        startSync()
        if (pushEnabled.value) {
            refreshNotificationPermission()
            setupUnifiedPush()
        }
        // 异步刷新自己的昵称/头像
        scope.launch {
            runCatching {
                val (dn, av) = mApi.getProfile(s.userId)
                if (dn != null || av != null) {
                    val cur = session.value ?: return@launch
                    if (api !== mApi || cur.userId != s.userId || cur.avatarUrl != s.avatarUrl || cur.displayName != s.displayName) return@launch
                    val updated = cur.copy(displayName = dn ?: cur.displayName, avatarUrl = av ?: cur.avatarUrl)
                    mApi.session = updated
                    saveSession(updated)
                }
            }
        }
    }

    private fun saveSession(s: Session) {
        prefs.edit().putString("session", json.encodeToString(s)).apply()
        if (session.value?.userId == s.userId) session.value = s
    }

    suspend fun login(rawServer: String, rawUser: String, rawPassword: String): Result<Session> {
        return try {
            val user = rawUser.trim()
            if (user.isEmpty()) throw MatrixException.local("请输入用户名")
            if (rawPassword.isEmpty()) throw MatrixException.local("请输入密码")
            val serverInput = MatrixDiscovery.serverFromInput(rawServer, user)
            if (serverInput.isBlank()) throw MatrixException.local("请填写服务器地址")

            loginProgress.value = "正在检测服务器并协商协议…"
            val profile = MatrixDiscovery.discover(serverInput)
            loginProgress.value = "已适配 ${profile.serverVersion ?: profile.serverName} · 规范 ${profile.maxVersion} · " +
                (if (profile.mediaMode == "authenticated") "认证媒体" else "旧版媒体")
            if (profile.loginFlows.isNotEmpty() && "m.login.password" !in profile.loginFlows) {
                throw MatrixException(
                    "M_UNSUPPORTED_LOGIN", 0,
                    "该服务器不支持账号密码登录（提供的方式：${profile.loginFlows.joinToString("、")}）"
                )
            }
            loginProgress.value = "正在登录…"
            syncJob?.cancel()
            syncJob = null
            val newApi = MatrixApi(profile, null)
            val sess = newApi.login(user, rawPassword)
            newApi.session = sess
            val (dn, av) = runCatching { newApi.getProfile(sess.userId) }.getOrDefault(Pair(null, null))
            val full = sess.copy(displayName = dn, avatarUrl = av)
            newApi.session = full
            newApi.onSessionUpdated = { updated -> saveSession(updated) }

            saveSession(full)
            db.clearAll()
            db.setSelf(full.userId)
            prefs.edit().remove("sync_since_${full.userId}").apply()
            directMap = HashMap()
            crypto = MatrixCrypto(appContext, full.userId, full.deviceId) { db.getRoom(it)?.encrypted == true }
            api = newApi
            startMediaCache()
            messages.value = emptyMap()
            typing.value = emptyMap()
            roomMembers.value = emptyMap()
            rooms.value = emptyList()
            contacts.value = emptyList()
            directory.value = DirectoryState()
            session.value = full
            // Cache the profile even if the user never opens the settings tab.
            if (full.avatarUrl != null) scope.launch {
                if (api === newApi) loadImage(full.avatarUrl, 160, MediaKind.AVATAR)
            }
            loginProgress.value = ""
            syncState.value = SyncState()
            startSync()
            if (pushEnabled.value) {
                refreshNotificationPermission()
                setupUnifiedPush()
            }
            Result.success(full)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loginProgress.value = ""
            Result.failure(e)
        }
    }

    fun logout() {
        syncJob?.cancel()
        syncJob = null
        teardownUnifiedPush(notifyServer = true)
        PushController.disable(appContext)
        notifier.cancelAll()
        pendingNotices.clear()
        synchronized(notifiedEventIds) { notifiedEventIds.clear() }
        val old = api
        val oldSession = session.value
        library.clearSession()
        api = null
        val previousCrypto = crypto
        crypto = null
        verification.value = null
        verificationEvents.clear()
        pinnedEvents.value = emptyMap()
        scope.launch { previousCrypto?.dispose() }
        val previous = media
        media = null
        prefs.edit().remove("media_id").apply()
        val pending = appContext.cacheDir.listFiles { file ->
            file.name.startsWith("pending_") && file.name.endsWith(".img")
        }
        scope.launch {
            previous?.dispose()
            File(appContext.cacheDir, "clipboard").deleteRecursively()
            pending?.forEach { it.delete() }
        }
        activeRoomId = null
        if (old != null) scope.launch { runCatching { old.logout() } }
        if (oldSession != null) prefs.edit().remove("sync_since_${oldSession.userId}").apply()
        prefs.edit().remove("session").remove("notif_asked").remove("battery_asked").apply()
        db.clearAll()
        directMap = HashMap()
        session.value = null
        rooms.value = emptyList()
        contacts.value = emptyList()
        messages.value = emptyMap()
        typing.value = emptyMap()
        roomMembers.value = emptyMap()
        directory.value = DirectoryState()
        syncState.value = SyncState()
        loginProgress.value = ""
    }

    fun resync() {
        val s = session.value ?: return
        prefs.edit().remove("sync_since_${s.userId}").apply()
        syncState.value = SyncState()
        startSync()
        actionMessage.value = "正在重新同步…"
    }

    /**
     * 立即拉一轮增量同步（不等待结果）：回到前台、下拉刷新、网络恢复时调用。
     * 会取消当前挂着的长轮询（OkHttp Call 随之 cancel），新循环用 timeout=0 立刻向服务器要数据。
     */
    fun requestSyncNow() {
        if (session.value == null) return
        startSync(immediate = true)
    }

    /**
     * 下拉刷新 / 手动刷新：立即同步一轮并等待结果（默认最多 8 秒）。
     * 返回 true 表示这一轮同步成功（已拿到服务器最新数据并写入本地）。
     */
    suspend fun refreshNow(timeoutMs: Long = 8_000): Boolean {
        if (session.value == null) return false
        val client = api ?: return false
        val previous = syncState.value.attempt
        startSync(immediate = true)
        val result = withTimeoutOrNull(timeoutMs) {
            syncState.first { it.attempt > previous || api !== client }
        }
        return api === client && result?.connected == true && result.error == null
    }

    // ------------------------------------------------------------------ 消息通知（本机直出 + UnifiedPush）

    /** 开关「新消息通知」：开启时优先 UnifiedPush 离线推送（无分发器则用内置后台连接）；关闭时全部停掉。 */
    val notificationPreviews = MutableStateFlow(prefs.getBoolean("notification_previews", true))
    fun setNotificationPreviews(show: Boolean) {
        prefs.edit().putBoolean("notification_previews", show).apply()
        notificationPreviews.value = show
        notifier.cancelAll()
    }

    fun setPushEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("push_enabled", enabled).apply()
        pushEnabled.value = enabled
        refreshNotificationPermission()
        if (!enabled) {
            notifier.cancelAll()
            teardownUnifiedPush(notifyServer = true)
            PushController.disable(appContext)
        } else if (session.value != null) {
            setupUnifiedPush()
        }
    }

    fun refreshNotificationPermission() {
        notificationsAllowed.value = notifier.areNotificationsEnabled()
    }

    /** 是否已加入系统「电池优化」白名单（未限制后台运行）。 */
    fun refreshBatteryOptimization() {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        batteryOptimizationIgnored.value = pm?.isIgnoringBatteryOptimizations(appContext.packageName) ?: false
    }

    /** 开机 / 应用更新后由 [ink.qingwu.changting.push.BootReceiver] 调用：无需打开界面即恢复后台连接。 */
    fun onSystemBoot() {
        if (session.value == null || !pushEnabled.value) return
        refreshNotificationPermission()
        refreshBatteryOptimization()
        applyPushMode()
        Log.i(TAG, "background connection restored after boot, unifiedPushConnected=${unifiedPush.value.connected}")
    }

    /** 刚授予系统通知权限 / 状态变化后调用：重新应用当前后台策略（心跳 + 兜底，或交给 UnifiedPush）。 */
    fun reapplyPush() {
        if (pushEnabled.value && session.value != null) {
            refreshNotificationPermission()
            applyPushMode()
        }
    }

    fun shouldAskNotificationPermission(): Boolean = !prefs.getBoolean("notif_asked", false)

    fun markNotificationPermissionAsked() {
        prefs.edit().putBoolean("notif_asked", true).apply()
    }

    /** 首次进入首页时引导一次「加入电池优化白名单」（没有前台服务后，白名单决定后台进程能否持续在线）。 */
    fun shouldAskBatteryWhitelist(): Boolean = !prefs.getBoolean("battery_asked", false)

    fun markBatteryWhitelistAsked() {
        prefs.edit().putBoolean("battery_asked", true).apply()
    }

    /** 后台心跳（[ink.qingwu.changting.push.SyncAlarmReceiver]）触发：确保 sync 循环在跑。 */
    fun onAlarmPulse() {
        if (session.value == null || !pushEnabled.value) return
        refreshNotificationPermission()
        if (syncJob?.isActive != true) startSync()
    }

    /**
     * WorkManager 定期兜底任务调用：进程被拉起后 Application.onCreate 已经恢复会话并启动 sync，
     * 这里等待至少一次新的成功同步落地（新消息会在 processSync 里直接弹通知）。
     */
    suspend fun awaitFreshSync(timeoutMs: Long = 40_000): Boolean {
        if (session.value == null) return false
        val now = System.currentTimeMillis()
        val st = syncState.value
        if (st.connected && now - st.lastSyncAt < 20_000) return true
        if (syncJob?.isActive != true) startSync()
        return withTimeoutOrNull(timeoutMs) {
            syncState.first { it.connected && it.lastSyncAt >= now }
            true
        } ?: false
    }

    // ------------------------------------------------------------------ UnifiedPush（真·离线推送）

    /**
     * 初始化 / 重试离线推送：发现设备上的 UnifiedPush 分发器（如 ntfy）→ 选中并注册，
     * 分发器随后回调 [onUnifiedPushEndpoint] 分配端点；没有分发器或注册失败则回退本机保活。
     */
    fun setupUnifiedPush() {
        if (!pushEnabled.value || session.value == null) return
        val distributors = runCatching { UnifiedPush.getDistributors(appContext) }.getOrDefault(emptyList())
        if (distributors.isEmpty()) {
            // 分发器被卸载 / 不可用：撤掉服务端残留的 pusher，回到本机保活
            val oldEp = unifiedPush.value.endpoint ?: prefs.getString("up_endpoint", null)
            if (!oldEp.isNullOrBlank()) {
                val mApi = api
                if (mApi != null) scope.launch { runCatching { mApi.removePusher(oldEp, UP_APP_ID) } }
            }
            runCatching { UnifiedPush.unregister(appContext) }
            prefs.edit().remove("up_endpoint").remove("up_gateway").remove("up_connected").apply()
            unifiedPush.update {
                it.copy(
                    distributor = null, endpoint = null, gateway = null,
                    connected = false, busy = false, error = null
                )
            }
            applyPushMode()
            return
        }
        val dist = unifiedPush.value.distributor?.takeIf { it in distributors } ?: distributors.first()
        prefs.edit().putString("up_distributor", dist).apply()
        unifiedPush.update { it.copy(distributor = dist, busy = !it.connected, error = null) }
        try {
            UnifiedPush.saveDistributor(appContext, dist)
            UnifiedPush.register(appContext)
        } catch (e: Exception) {
            unifiedPush.update { it.copy(busy = false, error = "注册分发器失败：${e.message}") }
        }
        applyPushMode()
    }

    /** 分发器分配了新的推送端点（UnifiedPushReceiver.onNewEndpoint）：校验网关并到 Matrix 服务器注册 pusher。 */
    fun onUnifiedPushEndpoint(endpointUrl: String) {
        prefs.edit().putString("up_endpoint", endpointUrl).apply()
        unifiedPush.update { it.copy(endpoint = endpointUrl, busy = true, error = null) }
        scope.launch { registerPusher(endpointUrl) }
    }

    private suspend fun registerPusher(endpointUrl: String) {
        val mApi = api ?: return
        if (session.value == null) return
        try {
            val gateway = gatewayFromEndpoint(endpointUrl)
            if (!mApi.checkUnifiedPushGateway(gateway)) {
                throw MatrixException.local("推送服务器未提供 Matrix 网关")
            }
            mApi.setPusher(endpointUrl, gateway, UP_APP_ID)
            prefs.edit().putString("up_gateway", gateway).putBoolean("up_connected", true).apply()
            unifiedPush.update {
                it.copy(endpoint = endpointUrl, gateway = gateway, connected = true, busy = false, error = null)
            }
            Log.i(TAG, "UnifiedPush connected: $endpointUrl -> $gateway")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            prefs.edit().putBoolean("up_connected", false).apply()
            unifiedPush.update { it.copy(connected = false, busy = false, error = e.message ?: "注册推送失败") }
            Log.w(TAG, "UnifiedPush pusher registration failed: ${e.message}")
        }
        applyPushMode()
    }

    fun onUnifiedPushRegistrationFailed(reason: String) {
        unifiedPush.update { it.copy(busy = false, connected = false, error = "分发器注册失败：$reason") }
        applyPushMode()
    }

    fun onUnifiedPushUnregistered() {
        prefs.edit().putBoolean("up_connected", false).apply()
        unifiedPush.update {
            it.copy(connected = false, endpoint = null, gateway = null, busy = false, error = "推送注册已被分发器取消")
        }
        applyPushMode()
    }

    /**
     * 收到一条 UnifiedPush 推送（进程可能是被它冷启动的）。
     * 推送内容为 Matrix 推送网关格式 JSON：带 content 时直接弹通知（不依赖随后能否同步完）；
     * 不带 content（event_id_only）或非消息事件则交给 sync 循环拉取后再提醒。
     */
    fun onUnifiedPushMessage(bytes: ByteArray) {
        val text = String(bytes, Charsets.UTF_8)
        Log.i(TAG, "UnifiedPush message received (${bytes.size}B)")
        prefs.edit().putLong("up_last_push_at", System.currentTimeMillis()).apply()
        unifiedPush.update { it.copy(lastPushAt = System.currentTimeMillis()) }
        runCatching { notifyFromPushPayload(text) }
            .onFailure { Log.w(TAG, "notifyFromPushPayload failed: ${it.message}") }
        // 兜底：若同步循环没在跑（冷启动时序异常），拉起一次让消息落库 / 更新未读
        if (session.value != null && syncJob?.isActive != true) startSync()
    }

    /** 直接从推送 payload 弹通知；同一 event_id 只会提醒一次（与同步路径共用去重集合）。 */
    private fun notifyFromPushPayload(text: String) {
        val s = session.value ?: return pushSkip("no-session")
        if (!pushEnabled.value) return pushSkip("push-disabled")
        refreshNotificationPermission()
        if (!notificationsAllowed.value) return pushSkip("notifications-not-allowed")
        val n = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?.obj("notification") ?: return pushSkip("payload-not-matrix-json")
        val roomId = n.str("room_id") ?: return pushSkip("no-room-id")
        val eventId = n.str("event_id") ?: return pushSkip("no-event-id")
        val sender = n.str("sender") ?: ""
        if (sender == s.userId) return pushSkip("own-message")
        if (activeRoomId == roomId) return pushSkip("room-is-active")
        if (db.getMessage(eventId) != null) return pushSkip("already-synced")
        val room = db.getRoom(roomId) ?: return pushSkip("room-not-in-db")
        if (room.isSpace) return pushSkip("space")
        if (room.membership != "join" && room.membership != "invite") return pushSkip("membership-${room.membership}")
        val type = n.str("type") ?: "m.room.message"
        val who = db.memberName(roomId, sender).ifBlank { mxidLocalpart(sender) }
        if (room.membership == "invite" || type == "m.room.member") {
            if (!markNotified(eventId)) return pushSkip("duplicate-$eventId")
            notifier.notifyInvite(roomId, room.name.ifBlank { "群聊邀请" }, "$who 邀请你加入群聊")
            return
        }
        val preview: String = when (type) {
            "m.room.message" -> {
                // 服务端 event_id_only / 未开 include_content 时推送不带正文，交给随后的 sync 拉取后提醒
                val content = n.obj("content") ?: return pushSkip("no-content-fallback-sync")
                val msgtype = content.str("msgtype") ?: return pushSkip("no-msgtype-fallback-sync")
                val body = content.str("body") ?: content.str("filename") ?: ""
                if (body.isBlank()) "你有一条新消息" else previewFor(kindOf(msgtype), body, content.str("filename"))
            }
            "m.sticker" -> "[表情包]"
            "m.room.encrypted" -> return pushSkip("decrypt-before-notification")
            else -> return pushSkip("type-$type-fallback-sync")
        }
        if (!markNotified(eventId)) return pushSkip("duplicate-$eventId")
        val isGroup = !room.isDirect && (room.memberCount > 2 || room.memberCount == 0)
        val line = (if (n.obj("content")?.mentions(s.userId) == true) "[有人@我] " else "") +
            if (isGroup) "$who：$preview" else preview
        notifier.notifyMessages(roomId, room.name.ifBlank { "新聊天" }, listOf(eventId to line))
        Log.i(TAG, "notification posted from push: room=$roomId event=$eventId")
    }

    private fun pushSkip(reason: String) {
        Log.i(TAG, "push direct notify skipped: $reason")
    }

    /** UnifiedPush 就绪时停用本机心跳与周期任务（省电、由分发器唤醒）；否则用内置后台连接（心跳 + 周期兜底）。 */
    private fun applyPushMode() {
        val localKeepAlive = pushEnabled.value && session.value != null && !unifiedPush.value.connected
        if (localKeepAlive) PushController.enable(appContext) else PushController.disable(appContext)
    }

    /** 由 UnifiedPush 端点推导 Matrix 推送网关：保留 scheme 与 host，路径固定 /_matrix/push/v1/notify。 */
    private fun gatewayFromEndpoint(endpoint: String): String {
        val uri = runCatching { java.net.URI(endpoint) }.getOrNull() ?: throw MatrixException.local("推送端点无效：$endpoint")
        val scheme = uri.scheme ?: throw MatrixException.local("推送端点无效：$endpoint")
        val authority = uri.rawAuthority ?: throw MatrixException.local("推送端点无效：$endpoint")
        return "$scheme://$authority/_matrix/push/v1/notify"
    }

    private fun teardownUnifiedPush(notifyServer: Boolean) {
        val ep = unifiedPush.value.endpoint ?: prefs.getString("up_endpoint", null)
        if (notifyServer && !ep.isNullOrBlank()) {
            val mApi = api
            if (mApi != null && session.value != null) {
                scope.launch { runCatching { mApi.removePusher(ep, UP_APP_ID) } }
            }
        }
        runCatching { UnifiedPush.unregister(appContext) }
        prefs.edit()
            .remove("up_endpoint").remove("up_gateway").remove("up_connected").remove("up_last_push_at")
            .apply()
        unifiedPush.value = UnifiedPushState(distributor = unifiedPush.value.distributor)
    }

    /** 记录已提醒事件，返回 true 表示首次（需要弹通知）；同步路径与推送路径共用。 */
    private fun markNotified(eventId: String): Boolean {
        synchronized(notifiedEventIds) {
            if (!notifiedEventIds.add(eventId)) return false
            while (notifiedEventIds.size > 600) {
                val it = notifiedEventIds.iterator()
                it.next()
                it.remove()
            }
        }
        return true
    }

    // ------------------------------------------------------------------ 同步循环

    internal suspend fun trustedOnly(enabled: Boolean? = null) = withContext(Dispatchers.IO) {
        checkNotNull(crypto).trustedOnly(enabled)
    }

    internal suspend fun devices(onLogin: suspend (List<LoginDevice>) -> Unit) = withContext(Dispatchers.IO) {
        val account = checkNotNull(session.value) { "请先登录" }
        val client = checkNotNull(api) { "登录会话尚未就绪，请稍后重试" }
        val login = client.loginDevices()
        val basic = DeviceSecurity(account.userId, account.deviceId).devices(login, null)
        withContext(Dispatchers.Main) {
            check(client === api) { "账号已切换，请重新打开聊天安全" }
            onLogin(basic)
        }
        val result = if (basic.isEmpty()) basic else checkNotNull(crypto).devices(client, login)
        check(client === api) { "账号已切换，请重新打开聊天安全" }
        result
    }

    internal suspend fun recoveryKey(new: Boolean) = withContext(Dispatchers.IO) {
        checkNotNull(crypto).recoveryKey(new)
    }

    internal suspend fun cloud(action: String, secret: String? = null) = withContext(Dispatchers.IO) {
        val current = checkNotNull(crypto)
        val client = checkNotNull(api)
        val status = current.cloud(client, action, secret)
        check(current === crypto)
        if (action == "restore") {
            retryDecryption(checkNotNull(session.value).userId)
            refreshFromDb()
        }
        status
    }

    internal suspend fun identity(peer: String, password: String? = null) = withContext(Dispatchers.IO) {
        val client = checkNotNull(api)
        if (password != null) check(client.profile.baseUrl.startsWith("https://")) { "设置身份需要 HTTPS 连接" }
        checkNotNull(crypto).identity(client, peer, password)
    }

    internal suspend fun verifyContact(peer: String) = withContext(Dispatchers.IO) {
        verificationLock.withLock {
            val current = checkNotNull(crypto)
            val client = checkNotNull(api)
            check(current.identity(client, peer) != "未设置") { "对方尚未设置跨设备身份" }
            check(current.canSignContacts()) { "请先在已验证的设备上确认本机，并等待身份密钥同步" }
            val room = openDirect(peer).getOrThrow()
            check(current === crypto)
            val next = current.contact(client, peer, room)
            if (current === crypto) verification.value = next
        }
    }

    private val verificationEvents = java.util.concurrent.ConcurrentLinkedQueue<Pair<String, JsonObject>>()
    private suspend fun processSecurity(client: MatrixApi) {
        val current = crypto ?: return
        while (current === crypto && api === client) {
            val (room, event) = verificationEvents.poll() ?: break
            try {
                verificationLock.withLock {
                    if (current !== crypto) return
                    val next = current.receiveVerification(client, room, event)
                    if (current === crypto && next != null) verification.value = next
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { actionMessage.value = "验证消息处理失败，请重新发起" }
        }
        if (current !== crypto || api !== client) return
        try { current.automaticBackup(client) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { Log.w(TAG, "Automatic key backup pending") }
    }

    internal val verification = MutableStateFlow<VerificationFlow?>(null)
    private val verificationLock = Mutex()

    internal suspend fun verify(action: String, target: String? = null, code: String? = null) = withContext(Dispatchers.IO) {
        verificationLock.withLock {
            val current = checkNotNull(crypto)
            val next = current.verify(checkNotNull(api), action, target, code)
            if (current === crypto) verification.value = next
        }
    }

    internal suspend fun transferKeys(uri: Uri, password: String, export: Boolean) = withContext(Dispatchers.IO) {
        val current = checkNotNull(crypto)
        val user = checkNotNull(session.value).userId
        val resolver = appContext.contentResolver
        if (export) {
            val data = current.exportKeys(password)
            checkNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(data) }
            "密钥已加密导出"
        } else {
            val data = checkNotNull(resolver.openInputStream(uri)).use { it.readAttachment().decodeToString() }
            val count = current.importKeys(data, password)
            check(crypto === current)
            retryDecryption(user)
            refreshFromDb()
            "已导入 $count 条密钥"
        }
    }

    internal suspend fun recoverMessage(message: Message, retry: Boolean = false) = withContext(Dispatchers.IO) {
        val current = crypto ?: return@withContext false
        val client = api ?: return@withContext false
        val self = session.value?.userId ?: return@withContext false
        val raw = db.getMeta("cipher:${message.eventId}") ?: return@withContext false
        val event = Json.parseToJsonElement(raw).jsonObject
        val id = event.obj("content")?.str("session_id") ?: return@withContext false
        val restored = current.recoverSession(client, message.roomId, id, retry)
        if (current !== crypto || api !== client) return@withContext false
        if (restored || retry) {
            retryDecryption(self, message.roomId)
            refreshFromDb()
        }
        db.getMessage(message.eventId)?.kind?.let { it != "encrypted" } == true
    }

    private fun retryDecryption(selfUserId: String, onlyRoom: String? = null) {
        for (pending in db.pendingEncrypted(onlyRoom)) {
            val room = pending.roomId
            val event = Json.parseToJsonElement(pending.body).jsonObject
            var shield: String? = null
            var verificationEvent: JsonObject? = null
            val clear = crypto?.decrypt(room, event, { verificationEvent = it }) { shield = it }
            verificationEvent?.let {
                if (pending.sender != selfUserId && pending.ts >= System.currentTimeMillis() - 600000)
                    verificationEvents.add(room to it)
                db.deleteMessage(pending)
                db.removeMeta("cipher:${pending.eventId}")
            }
            if (clear != null && db.getMessage(pending.eventId)?.kind == "encrypted" && !db.deleted(room, pending.eventId)) {
                handleMessageEvent(room, event, clear, pending.eventId, pending.sender, pending.ts, true, selfUserId, true, shield)
                db.removeMeta("cipher:${pending.eventId}")
                messageRevision.update { it + 1 }
            }
        }
    }

    private fun startSync(immediate: Boolean = false) {
        val s = session.value ?: return
        val mApi = api ?: return
        kickImmediate = immediate
        syncJob?.cancel()
        syncJob = scope.launch { runSyncLoop(mApi, s.userId) }
    }

    private suspend fun runSyncLoop(mApi: MatrixApi, selfUserId: String) {
        var since = prefs.getString("sync_since_$selfUserId", null)
        var initial = since == null
        var failures = 0
        while (currentCoroutineContext().isActive) {
            try {
                // 首轮全量 / 下拉刷新 / 回到前台：timeout=0 立即请求；平时挂着 25s 长轮询，服务器一有事件立刻返回
                val immediate = initial || kickImmediate
                kickImmediate = false
                val resp = mApi.sync(since = since, timeoutMs = if (immediate) 0 else 25000, filter = SYNC_FILTER)
                val next = resp.str("next_batch")
                if (api !== mApi) return
                val currentCrypto = crypto
                if (currentCrypto?.needsSync(resp, rooms.value.any { it.encrypted }) == true) {
                    try {
                        currentCrypto.sync(mApi, resp)
                        if (api === mApi && !resp.obj("to_device")?.arr("events").isNullOrEmpty()) {
                            // A failed verification response must not replay an already processed sync batch.
                            try { verify("poll") }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { actionMessage.value = "设备验证暂时中断，请检查网络" }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        if (!resp.obj("to_device")?.arr("events").isNullOrEmpty()) throw e
                        Log.w(TAG, "Device synchronization failed: ${e.javaClass.simpleName}")
                    }
                }
                if (api !== mApi) return
                processSync(resp, initial, selfUserId)
                if (!resp.obj("to_device")?.arr("events").isNullOrEmpty()) {
                    retryDecryption(selfUserId)
                    refreshFromDb()
                }
                processSecurity(mApi)
                if (!next.isNullOrBlank()) {
                    since = next
                    prefs.edit().putString("sync_since_$selfUserId", next).apply()
                }
                initial = false
                failures = 0
                syncState.value = SyncState(connected = true, attempt = syncState.value.attempt + 1, lastSyncAt = System.currentTimeMillis(), error = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is MatrixException && e.errcode == "M_UNKNOWN_TOKEN") {
                    syncState.value = SyncState(connected = false, attempt = syncState.value.attempt + 1, lastSyncAt = syncState.value.lastSyncAt, error = "登录已失效，请重新登录")
                    return
                }
                failures++
                syncState.value = SyncState(connected = false, attempt = syncState.value.attempt + 1, lastSyncAt = syncState.value.lastSyncAt, error = e.message ?: "同步失败")
                // 断线重连更快：1s → 2s → 4s → 8s 封顶（原为 2s 起、30s 封顶）
                val backoff = (e as? MatrixException)?.retryAfterMs
                    ?: minOf(8000L, 500L * (1L shl minOf(failures, 4)))
                delay(backoff)
            }
        }
    }

    private fun processSync(resp: JsonObject, initial: Boolean, selfUserId: String) {
        pendingNotices.clear()
        // 账号数据：m.direct（私聊映射）
        resp.obj("account_data")?.arr("events")?.forEach { el ->
            val ev = el.jsonObject
            if (ev.str("type") == "m.direct") {
                ev.obj("content")?.let { content ->
                    db.putMeta("m_direct", content.toString())
                    loadDirectMap()
                }
            }
        }
        val roomsObj = resp.obj("rooms")
        roomsObj?.obj("join")?.forEach { (roomId, el) ->
            try {
                processJoinedRoom(roomId, el.jsonObject, initial, selfUserId)
            } catch (e: Exception) {
                Log.w(TAG, "processJoinedRoom $roomId failed: ${e.message}")
            }
        }
        roomsObj?.obj("invite")?.forEach { (roomId, el) ->
            try {
                processInvite(roomId, el.jsonObject, selfUserId, initial)
            } catch (e: Exception) {
                Log.w(TAG, "processInvite $roomId failed: ${e.message}")
            }
        }
        roomsObj?.obj("leave")?.forEach { (roomId, _) ->
            db.deleteRoom(roomId)
            notifier.clearRoom(roomId)
            typing.update { it - roomId }
            roomMembers.update { it - roomId }
        }
        refreshFromDb()
        flushNotifications(selfUserId)
    }

    /** 把本轮增量同步里收集到的新消息 / 新邀请，按房间聚合成微信式通知。 */
    private fun flushNotifications(selfUserId: String) {
        val list = pendingNotices.toList()
        pendingNotices.clear()
        if (list.isEmpty()) return
        if (!pushEnabled.value) return
        refreshNotificationPermission()
        if (!notificationsAllowed.value) return
        val fresh = list.filter { it.sender != selfUserId && markNotified(it.eventId) }
        if (fresh.isEmpty()) return
        fresh.groupBy { it.roomId }.forEach { (roomId, items) ->
            // 正在看的房间不打扰，列表里已经有未读提示
            if (activeRoomId == roomId) return@forEach
            val room = db.getRoom(roomId) ?: return@forEach
            if (room.isSpace) return@forEach
            if (room.membership != "join" && room.membership != "invite") return@forEach
            val sorted = items.sortedBy { it.ts }
            if (room.membership == "invite") {
                notifier.notifyInvite(roomId, room.name.ifBlank { "群聊邀请" }, sorted.last().preview)
                return@forEach
            }
            val isGroup = !room.isDirect && (room.memberCount > 2 || room.memberCount == 0)
            val lines = sorted.map { n ->
                n.eventId to if (isGroup) {
                    val who = db.memberName(roomId, n.sender).ifBlank { mxidLocalpart(n.sender) }
                    "$who：${n.preview}"
                } else {
                    n.preview
                }
            }
            notifier.notifyMessages(roomId, room.name.ifBlank { "新聊天" }, lines)
        }
    }

    private fun processJoinedRoom(roomId: String, obj: JsonObject, initial: Boolean, selfUserId: String) {
        db.ensureRoom(roomId)
        val before = db.getRoom(roomId)
        db.setMembership(roomId, "join")
        if (before?.membership == "invite") {
            // 从邀请转为正式加入：去掉邀请文案
            db.updateRoomLastBody(roomId, "")
        }

        obj.obj("state")?.arr("events")?.forEach { el ->
            try {
                applyStateEvent(roomId, el.jsonObject)
            } catch (e: Exception) {
                Log.w(TAG, "state event failed in $roomId: ${e.message}")
            }
        }
        val batch = obj.obj("timeline")
        val timeline = batch?.arr("events")
        batch?.str("prev_batch")?.takeIf { it.isNotBlank() }?.let { token ->
            val key = "older:$roomId"
            // A limited incremental sync can introduce a gap in an already cached timeline.
            if (db.getMeta(key) == null || (!initial && batch.bool("limited") == true)) {
                db.putMeta(key, token)
            }
        }
        // A full resync can replay the timeline that was just cleared locally.
        val cleared = if (initial) db.getMeta("cleared:$roomId")?.toLongOrNull() else null
        val arrivals = mutableSetOf<String>()
        timeline?.forEach { el ->
            try {
                val event = el.jsonObject
                if (cleared != null && (event.long("origin_server_ts") ?: Long.MAX_VALUE) <= cleared &&
                    event.str("type") in setOf("m.room.message", "m.room.encrypted", "m.sticker", "m.reaction")) return@forEach
                val id = event.str("event_id")
                val newIncoming = !initial && id != null && event.str("sender") != selfUserId &&
                    event.str("type") in setOf("m.room.message", "m.room.encrypted", "m.sticker") && db.getMessage(id) == null
                applyTimelineEvent(roomId, event, initial, selfUserId)
                if (newIncoming && db.getMessage(id)?.let { !it.redacted && it.kind !in setOf("reaction", "system") } == true)
                    arrivals.add(id)
            } catch (e: Exception) {
                Log.w(TAG, "timeline event failed in $roomId: ${e.message}")
            }
        }

        // 成员数 & 名字
        val summaryCount = obj.obj("summary")?.int("m.joined_member_count")
        db.updateMemberCount(roomId, summaryCount ?: db.countJoinedMembers(roomId))
        db.recomputeName(roomId)

        // 未读
        val unreadObj = obj.obj("unread_notifications")
        val notif = unreadObj?.int("notification_count") ?: before?.unread ?: 0
        val highlight = unreadObj?.int("highlight_count") ?: before?.highlight ?: 0
        if (unreadObj != null || arrivals.isNotEmpty()) {
            val count = if (arrivals.isEmpty()) notif else maxOf(notif, (before?.unread ?: 0) + arrivals.size)
            if (count > 0 && before?.unread == 0 && !before.isDirect) {
                // Never count pre-gap cache rows as part of a limited incremental sync.
                val previous = before.lastEventId.takeUnless { initial }
                if (previous == null) db.removeMeta("readBoundary:$roomId")
                else db.putMeta("readBoundary:$roomId", previous)
            }
            db.updateUnread(roomId, count, highlight)
            if (count == 0 && (before?.unread ?: 0) > 0) notifier.clearRoom(roomId)
            if (initial && notif > 0 && timeline.orEmpty().takeLast(notif).any { entry ->
                val id = entry.jsonObject.str("event_id") ?: return@any false
                db.getMessage(id)?.let { it.sender != selfUserId && selfUserId in it.mentionIds } == true
            }) db.markMentioned(roomId)
        }

        // 正在输入
        val typingEvent = obj.obj("ephemeral")?.arr("events")?.map { it.jsonObject }?.firstOrNull { it.str("type") == "m.typing" }
        if (typingEvent != null) {
            val ids = typingEvent.obj("content")?.arr("user_ids")
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                ?.filter { it != selfUserId } ?: emptyList()
            typing.update { it + (roomId to ids) }
        }
    }

    private fun processInvite(roomId: String, obj: JsonObject, selfUserId: String, initial: Boolean) {
        val events = obj.obj("invite_state")?.arr("events") ?: return
        var explicitName = ""
        var topic = ""
        var avatar: String? = null
        var inviter: String? = null
        var alias: String? = null
        var encrypted = false
        var isSpace = false
        val namesByUser = HashMap<String, String>()
        for (el in events) {
            val ev = el.jsonObject
            val type = ev.str("type") ?: continue
            val c = ev.obj("content") ?: continue
            when (type) {
                "m.room.name" -> explicitName = c.str("name")?.trim() ?: ""
                "m.room.topic" -> topic = c.str("topic") ?: ""
                "m.room.avatar" -> avatar = c.str("url")
                "m.room.canonical_alias" -> alias = c.str("alias")
                "m.room.encryption" -> encrypted = true
                "m.room.create" -> if (c.str("type") == "m.space") isSpace = true
                "m.room.member" -> {
                    val stateKey = ev.str("state_key")
                    if (stateKey != null) {
                        c.str("displayname")?.takeIf { it.isNotBlank() }?.let { namesByUser[stateKey] = it }
                    }
                    if (stateKey == selfUserId && c.str("membership") == "invite") {
                        inviter = ev.str("sender")
                    }
                }
            }
        }
        if (isSpace) return
        val inviterName = namesByUser[inviter] ?: inviter?.let { mxidLocalpart(it) }
        val existing = db.getRoom(roomId)
        val keepTs = existing?.takeIf { it.membership == "invite" && it.lastTs > 0 }?.lastTs
        db.upsertRoom(
            RoomSummary(
                roomId = roomId,
                name = explicitName.ifBlank { inviterName ?: "新聊天" },
                explicitName = explicitName,
                avatarUrl = avatar,
                topic = topic,
                alias = alias,
                encrypted = encrypted,
                isSpace = isSpace,
                membership = "invite",
                inviter = inviter,
                inviterName = inviterName,
                lastTs = keepTs ?: System.currentTimeMillis(),
                lastBody = "邀请你加入群聊，等待你接受",
                lastSender = inviter,
                memberCount = existing?.memberCount ?: 0
            )
        )
        if (existing?.membership != "invite" && !initial) {
            pendingNotices.add(
                IncomingNotice(
                    roomId, inviter ?: "", "${inviterName ?: "有人"} 邀请你加入群聊",
                    System.currentTimeMillis(), "invite:$roomId"
                )
            )
        }
    }

    // ------------------------------------------------------------------ 事件解析

    private fun rememberEmojiPack(room: String, state: String, content: JsonObject) {
        val key = "emoji:${room.length}:$room"
        val packs = db.getMeta(key)?.let { Json.parseToJsonElement(it).jsonObject }.orEmpty().toMutableMap()
        packs.remove(state)
        val images = content.obj("images").orEmpty().entries.take(512).mapNotNull { (name, entry) ->
            val uri = (entry as? JsonObject)?.str("url") ?: return@mapNotNull null
            if (name.length > 64 || uri.length > 512 || !uri.startsWith("mxc://")) null
            else ":${name.trim(':')}:" to JsonPrimitive(uri)
        }.toMap()
        if (images.isNotEmpty() && packs.size < 32) packs[state] = JsonObject(images)
        db.putMeta(key, JsonObject(packs).toString())
    }

    internal fun emojiAliases(room: String): Map<String, String> {
        val raw = db.getMeta("emoji:${room.length}:$room") ?: return emptyMap()
        return Json.parseToJsonElement(raw).jsonObject.values.flatMap { it.jsonObject.entries }
            .associate { it.key to it.value.jsonPrimitive.content }
    }

    private fun applyStateEvent(roomId: String, ev: JsonObject) {
        val type = ev.str("type") ?: return
        val content = ev.obj("content") ?: return
        when (type) {
            "im.ponies.room_emotes", "m.room.emotes" -> rememberEmojiPack(roomId, ev.str("state_key").orEmpty(), content)
            "m.room.name" -> db.updateExplicitName(roomId, content.str("name")?.trim() ?: "")
            "m.room.avatar" -> db.setAvatar(roomId, content.str("url"))
            "m.room.pinned_events" -> rememberPins(roomId, content)
            "m.room.topic" -> db.setTopic(roomId, content.str("topic") ?: "")
            "m.room.canonical_alias" -> db.setAlias(roomId, content.str("alias"))
            "m.room.encryption" -> db.setEncrypted(roomId)
            "m.room.create" -> if (content.str("type") == "m.space") db.setSpace(roomId)
            "m.room.member" -> {
                val userId = ev.str("state_key") ?: return
                val membership = content.str("membership") ?: "leave"
                db.upsertMember(
                    Member(
                        roomId = roomId, userId = userId,
                        displayName = content.str("displayname") ?: "",
                        avatarUrl = content.str("avatar_url"),
                        membership = membership
                    )
                )
            }
        }
    }

    private fun applyTimelineEvent(roomId: String, ev: JsonObject, initial: Boolean, selfUserId: String, historical: Boolean = false) {
        val type = ev.str("type") ?: return
        val eventId = ev.str("event_id") ?: return
        val sender = ev.str("sender") ?: ""
        val ts = ev.long("origin_server_ts") ?: System.currentTimeMillis()
        val content = ev.obj("content") ?: JsonObject(emptyMap())

        if (db.deleted(roomId, eventId)) return
        if (ev.isVerification()) {
            if (!historical && sender != selfUserId && db.getRoom(roomId)?.encrypted != true &&
                ts >= System.currentTimeMillis() - 600000) verificationEvents.add(roomId to ev)
            return
        }
        if (type in setOf("m.room.message", "m.sticker", "m.room.encrypted") && (ev.obj("unsigned")?.obj("redacted_because") != null ||
                db.getMessage(eventId)?.redacted == true)) {
            db.upsertMessage(Message(eventId, roomId, sender, db.memberName(roomId, sender), ts, "text", "", redacted = true))
            if (!historical) updatePreview(roomId, ts, "撤回了一条消息", sender, eventId)
            return
        }
        // 本设备发出的消息：先清掉本地回声（~local:txn），真实事件随后写入
        if (!historical) ev.obj("unsigned")?.str("transaction_id")?.let { txn -> db.deleteLocalEcho(txn) }

        when (type) {
            "im.ponies.room_emotes", "m.room.emotes" -> if (!historical) applyStateEvent(roomId, ev)
            "m.room.avatar" -> if (!historical) db.setAvatar(roomId, content.str("url"))
            "m.room.pinned_events" -> if (!historical) rememberPins(roomId, content)
            "m.room.member" -> handleMemberEvent(roomId, ev, content, eventId, sender, ts, initial, selfUserId)
            "m.room.name" -> {
                val newName = content.str("name")?.trim() ?: ""
                db.updateExplicitName(roomId, newName)
                if (!initial) {
                    val actor = db.memberName(roomId, sender)
                    val text = if (newName.isBlank()) "$actor 清除了群名" else "$actor 修改群名为「$newName」"
                    insertSystem(roomId, eventId, sender, ts, text)
                }
            }
            "m.room.topic" -> {
                db.setTopic(roomId, content.str("topic") ?: "")
                if (!initial) insertSystem(roomId, eventId, sender, ts, "${db.memberName(roomId, sender)} 修改了群公告")
            }
            "m.room.canonical_alias" -> db.setAlias(roomId, content.str("alias"))
            "m.room.encryption" -> db.setEncrypted(roomId)
            "m.room.create" -> if (content.str("type") == "m.space") db.setSpace(roomId)
            "m.room.message" -> handleMessageEvent(roomId, ev, content, eventId, sender, ts, initial, selfUserId, historical)
            "m.sticker" -> handleMessageEvent(roomId, ev, content.asSticker(), eventId, sender, ts, initial, selfUserId, historical)
            "m.room.encrypted" -> {
                db.setEncrypted(roomId)
                var shield: String? = null
                var verificationEvent: JsonObject? = null
                val clear = crypto?.decrypt(roomId, ev, { verificationEvent = it }) { shield = it }
                verificationEvent?.let {
                    if (!historical && sender != selfUserId && ts >= System.currentTimeMillis() - 600000)
                        verificationEvents.add(roomId to it)
                    return
                }
                if (clear != null) {
                    handleMessageEvent(roomId, ev, clear, eventId, sender, ts, initial, selfUserId, historical, shield)
                    db.removeMeta("cipher:$eventId")
                    return
                }
                if (db.getMessage(eventId)?.kind?.let { it != "encrypted" } == true) return
                db.putMeta("cipher:$eventId", ev.toString())
                val msg = Message(eventId, roomId, sender, db.memberName(roomId, sender), ts, "encrypted", "🔒 等待解密密钥", status = "sent")
                db.upsertMessage(msg)
                if (!historical) updatePreview(roomId, ts, "[加密消息]", sender, eventId)
                if (!initial && sender != selfUserId) {
                    pendingNotices.add(IncomingNotice(roomId, sender, "[加密消息]", ts, eventId))
                }
            }
            "m.reaction" -> {
                val rel = content.obj("m.relates_to")
                val target = rel?.str("event_id")
                val key = rel?.str("key")
                if (target != null && key != null) {
                    db.upsertMessage(
                        Message(
                            eventId, roomId, sender, db.memberName(roomId, sender), ts, "reaction", key,
                            relatesTo = target, reactionKey = key, status = "sent"
                        )
                    )
                }
            }
            "m.room.redaction" -> {
                val target = ev.str("redacts") ?: content.str("redacts")
                if (target != null && db.getMessage(target)?.roomId == roomId) {
                    db.redactMessage(target)
                    messageRevision.update { it + 1 }
                    if (db.getRoom(roomId)?.lastEventId == target) db.updateRoomLastBody(roomId, "撤回了一条消息")
                }
            }
        }
    }

    private fun handleMemberEvent(roomId: String, ev: JsonObject, content: JsonObject, eventId: String, sender: String, ts: Long, initial: Boolean, selfUserId: String) {
        val target = ev.str("state_key") ?: return
        val membership = content.str("membership") ?: "leave"
        val prev = db.memberMembership(roomId, target)
        db.upsertMember(
            Member(
                roomId = roomId, userId = target,
                displayName = content.str("displayname") ?: "",
                avatarUrl = content.str("avatar_url"),
                membership = membership
            )
        )
        // 首次同步不回放历史进出群；仅改昵称/头像也不提示
        if (initial && prev == null) return
        if (membership == prev) return
        val targetName = content.str("displayname")?.takeIf { it.isNotBlank() } ?: mxidLocalpart(target)
        val actor = db.memberName(roomId, sender)
        val self = target == selfUserId
        val text = when (membership) {
            "join" -> if (target == sender) {
                if (self) "你加入了群聊" else "$targetName 加入了群聊"
            } else {
                "$actor 邀请 $targetName 加入了群聊"
            }
            "invite" -> "$actor 邀请 $targetName 加入了群聊"
            "leave" -> when {
                self -> "你退出了群聊"
                target == sender -> "$targetName 退出了群聊"
                else -> "$actor 将 $targetName 移出了群聊"
            }
            "ban" -> "$actor 已将 $targetName 移出群聊（封禁）"
            else -> return
        }
        insertSystem(roomId, eventId, sender, ts, text)
    }

    private fun insertSystem(roomId: String, eventId: String, sender: String, ts: Long, text: String) {
        db.upsertMessage(Message(eventId, roomId, sender, db.memberName(roomId, sender), ts, "system", text, status = "sent"))
        updatePreview(roomId, ts, text, sender, eventId)
    }

    private fun handleMessageEvent(roomId: String, ev: JsonObject, content: JsonObject, eventId: String, sender: String, ts: Long, initial: Boolean, selfUserId: String, historical: Boolean, shield: String? = null) {
        val relates = content.obj("m.relates_to")
        val relType = relates?.str("rel_type")
        if (relType == "m.replace") {
            val target = relates.str("event_id") ?: return
            val newContent = content.obj("m.new_content") ?: return
            val body = newContent.str("body") ?: return
            val kind = kindOf(newContent.str("msgtype") ?: "m.text")
            val original = db.getMessage(target) ?: return
            if (original.roomId != roomId || original.sender != sender || original.redacted) return
            if (kind != original.kind || (historical && original.edited)) return
            db.updateMessageContent(target, body, kind, html = newContent.richBody())
            messageRevision.update { it + 1 }
            if (db.getRoom(roomId)?.lastEventId == target) {
                db.updateRoomLastBody(roomId, previewFor(kind, body, null))
            }
            return
        }
        val msgtype = content.str("msgtype") ?: "m.text"
        val kind = kindOf(msgtype)
        val body = content.str("body") ?: content.str("filename") ?: ""
        val info = content.obj("info")
        val mediaUrl = content.obj("file")?.let { storeFile(it) } ?: content.str("url")?.takeIf { it.startsWith("mxc://") }
        val filename = content.str("filename") ?: if (kind in setOf("image", "sticker", "video", "file", "audio")) body else null
        if (kind == "audio" || kind == "video") info?.long("duration")?.takeIf { it > 0 }?.let { db.putMeta("duration:$eventId", it.toString()) }
        val message = Message(
            eventId = eventId, roomId = roomId, sender = sender, senderName = db.memberName(roomId, sender),
            ts = ts, kind = kind, body = body, mediaUrl = mediaUrl, mime = info?.str("mimetype"),
            width = info?.int("w") ?: 0, height = info?.int("h") ?: 0, size = info?.long("size") ?: 0L,
            filename = filename, relatesTo = relates?.obj("m.in_reply_to")?.str("event_id"),
            shield = shield, html = content.richBody(),
            mentionIds = content.obj("m.mentions")?.arr("user_ids")?.mapNotNull { it.strOrNull() }.orEmpty(),
            bundle = if (kind == "text") content.arr("ink.qingwu.forward")?.toString() else null,
            status = "sent", txnId = ev.obj("unsigned")?.str("transaction_id")
        )
        db.upsertMessage(message)
        if (historical) return
        val preview = previewFor(kind, message.withoutReplyFallback().body, filename)
        updatePreview(roomId, ts, preview, sender, eventId)
        // 增量同步里别人的新消息 → 攒起来，本轮同步结束后统一提醒
        if (!initial && sender != selfUserId) {
            val mentioned = selfUserId in message.mentionIds
            if (mentioned) db.markMentioned(roomId)
            pendingNotices.add(IncomingNotice(roomId, sender, if (mentioned) "[有人@我] $preview" else preview, ts, eventId, mentioned))
        }
    }

    private fun kindOf(msgtype: String): String = when (msgtype) {
        "m.text" -> "text"
        "m.notice" -> "notice"
        "m.emote" -> "emote"
        "m.image" -> "image"
        "m.sticker" -> "sticker"
        "m.video" -> "video"
        "m.audio" -> "audio"
        "m.file" -> "file"
        "m.location" -> "text"
        else -> "unsupported"
    }

    private fun previewFor(kind: String, body: String, filename: String?): String = when (kind) {
        "text", "notice", "emote" -> plainPreview(body)
        "image" -> "[图片]"
        "video" -> "[视频]"
        "audio" -> "[语音]"
        "file" -> "[文件] ${filename ?: body}".trim()
        "encrypted" -> "[加密消息]"
        "sticker" -> "[表情包]"
        else -> body.ifBlank { "[不支持的消息]" }
    }

    private fun updatePreview(roomId: String, ts: Long, preview: String, sender: String, eventId: String) {
        val room = db.getRoom(roomId) ?: return
        if (ts >= room.lastTs) {
            db.updateRoomLast(roomId, ts, preview, sender, eventId)
        } else if (room.lastEventId == null || room.lastEventId.startsWith("~local:") || room.lastEventId == eventId) {
            db.updateRoomLastEventId(roomId, eventId)
        }
    }

    // ------------------------------------------------------------------ 本地缓存刷新

    private fun loadRoomsFromDb() {
        refreshFromDb()
    }

    private fun refreshFromDb() {
        val self = session.value?.userId ?: return
        // Existing DMs may be marked only in the account's m.direct event.
        val directIds = directMap.values.flatten().toSet()
        val list = db.listRooms().map { room ->
            val preview = if (room.lastBody.startsWith("> <@")) {
                room.lastEventId?.let(db::getMessage)?.body?.replace("\n", " ")?.take(60)
            } else null
            room.copy(isDirect = room.isDirect || room.roomId in directIds, lastBody = preview ?: room.lastBody)
        }
        rooms.value = list
        val existingIds = list.filter { it.membership == "join" }.map { it.roomId }.toSet()
        contacts.value = db.listContacts(self).map { c ->
            val candidates = directMap[c.userId]
            c.copy(directRoomId = candidates?.lastOrNull { it in existingIds })
        }
        // Unopened conversations stay in SQLite, keeping the live window bounded.
        val active = activeRoomId
        if (active != null) {
            val recent = db.listMessages(active)
            if (activeRoomId == active) messages.value = mapOf(active to recent)
        }
    }

    private fun loadDirectMap() {
        directMap = HashMap()
        val raw = db.getMeta("m_direct") ?: return
        runCatching {
            val o = Json.parseToJsonElement(raw).jsonObject
            o.forEach { (k, v) ->
                directMap[k] = (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }?.toMutableList()
                    ?: ArrayList()
            }
        }
    }

    // ------------------------------------------------------------------ 房间打开 / 已读 / 输入中

    fun groupEntry(roomId: String): GroupEntry? {
        val room = rooms.value.firstOrNull { it.roomId == roomId && !it.isDirect } ?: return null
        return GroupEntry(roomId, room.unread, room.lastEventId.orEmpty(), db.getMeta("readBoundary:$roomId"))
    }

    suspend fun firstUnread(entry: GroupEntry): String = withContext(Dispatchers.IO) {
        val self = session.value?.userId ?: error("请重新登录")
        val seen = hashSetOf<String>()
        var more = true
        while (true) {
            db.unreadStart(entry, self)?.let { return@withContext it }
            if (!more) break
            more = loadOlderMessages(entry.roomId, seen)
        }
        error("未找到未读起点")
    }

    fun openRoom(roomId: String) {
        activeRoomId = roomId
        db.removeMeta("hidden:$roomId")
        refreshFromDb()
    }

    fun readVisible(roomId: String, eventId: String?) {
        if (activeRoomId != roomId) return
        db.transaction {
            if (activeRoomId == roomId && db.getRoom(roomId)?.lastEventId == eventId)
                markRoomRead(roomId)
        }
    }

    fun setPinned(roomId: String, pinned: Boolean) {
        if (pinned) db.putMeta("pinned:$roomId", "1") else db.removeMeta("pinned:$roomId")
        refreshFromDb()
    }

    fun hideRoom(roomId: String, clearHistory: Boolean = false) {
        db.transaction {
            if (clearHistory) {
                db.putMeta("cleared:$roomId", (db.getRoom(roomId)?.lastTs ?: 0L).toString())
                db.clearRoomHistory(roomId)
            }
            db.putMeta("hidden:$roomId", "1")
        }
        notifier.clearRoom(roomId)
        if (clearHistory) messages.update { it - roomId }
        refreshFromDb()
    }

    fun markRoomUnread(roomId: String) {
        db.putMeta("unread:$roomId", "1")
        refreshFromDb()
    }

    fun markRoomRead(roomId: String) {
        notifier.clearRoom(roomId)
        db.markRead(roomId)
        refreshFromDb()
        val last = db.getRoom(roomId)?.lastEventId
        if (last != null && !last.startsWith("~local:")) {
            val mApi = api
            scope.launch { runCatching { mApi?.sendReadReceipt(roomId, last) } }
        }
    }

    fun closeRoom(roomId: String) {
        if (activeRoomId == roomId) activeRoomId = null
    }

    fun memberAvatar(roomId: String, userId: String): String? = db.memberAvatar(roomId, userId)

    fun memberName(roomId: String, userId: String): String = db.memberName(roomId, userId)

    fun notifyTyping(roomId: String) {
        val s = session.value ?: return
        val mApi = api ?: return
        val now = System.currentTimeMillis()
        synchronized(typingSentAt) {
            val last = typingSentAt[roomId] ?: 0L
            if (now - last < 4000) return
            typingSentAt[roomId] = now
        }
        scope.launch { runCatching { mApi.sendTyping(roomId, s.userId, true, 5000) } }
    }

    // ------------------------------------------------------------------ 发送

    // Before 1.7 the reply ID was discarded. Repair visible legacy replies on demand.
    suspend fun restoreLegacyReply(room: String, event: String): String? = withContext(Dispatchers.IO) {
        val client = api ?: return@withContext null
        val original = db.getMessage(event) ?: return@withContext null
        if (original.roomId != room || original.redacted || original.status != "sent") return@withContext null
        original.relatesTo?.let { return@withContext it }
        try {
            val response = client.roomEvent(room, event)
            if (response.str("event_id") != event || response.str("room_id")?.let { it != room } == true ||
                client !== api) return@withContext null
            val id = response.obj("content")?.obj("m.relates_to")?.obj("m.in_reply_to")?.str("event_id")
            if (id != null) db.restoreReply(room, event, id)
            id
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun resolveQuote(room: String, id: String, fallback: Quote?): Quote = withContext(Dispatchers.IO) {
        val missing = Quote("回复", "原消息不可用")
        if (db.deleted(room, id)) return@withContext Quote("回复", "原消息已从本机删除")
        db.getMessage(id)?.let { return@withContext if (it.roomId == room) it.quote() else missing }
        val client = api ?: return@withContext missing
        try {
            val event = client.roomEvent(room, id)
            if (event.str("event_id") != id || event.str("room_id")?.let { it != room } == true || client !== api)
                return@withContext missing
            val decoded = if (event.str("type") == "m.room.encrypted") crypto?.decrypt(room, event) else null
            val content = decoded ?: event.obj("content") ?: return@withContext missing
            if (event.obj("unsigned")?.obj("redacted_because") != null || content.isEmpty())
                return@withContext Quote("回复", "原消息已撤回")
            val sender = event.str("sender") ?: return@withContext missing
            val name = db.memberName(room, sender)
            when {
                event.str("type") == "m.room.encrypted" && decoded == null -> Quote(name, "[加密消息]")
                content.str("msgtype") == "m.image" -> Quote(name, "[图片]", content.str("url")?.takeIf { it.startsWith("mxc://") })
                else -> Message(id, room, sender, name, 0, "text", content.str("body") ?: "").withoutReplyFallback().quote()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            fallback ?: missing
        }
    }

    suspend fun changeMessage(message: Message, action: String, text: String = "") = withContext(Dispatchers.IO) {
        val client = api ?: throw MatrixException.local("请重新登录")
        val room = message.roomId
        val id = message.eventId
        val current = db.getMessage(id) ?: throw MatrixException.local("消息已不存在")
        if (current.roomId != room || current.redacted) throw MatrixException.local("消息已失效")
        if (action != "删除" && (current.sender != session.value?.userId || current.status != "sent"))
            throw MatrixException.local("只能操作自己已发送的消息")
        when (action) {
            "编辑" -> {
                if (text.isBlank() || current.kind !in setOf("text", "image", "notice", "emote"))
                    throw MatrixException.local("无法编辑此消息")
                sendEvent(client, room, newTxnId(), current.replacement(text))
            }
            "撤回" -> client.redact(room, id, newTxnId())
            "删除" -> if (current.status !in setOf("failed", "sent")) throw MatrixException.local("消息正在发送")
            else -> throw MatrixException.local("不支持的操作")
        }
        db.transaction {
            if (api !== client || db.getMessage(id)?.redacted != false) return@transaction
            when (action) {
                "编辑" -> db.updateMessageContent(id, text, current.kind)
                "撤回" -> db.redactMessage(id)
                "删除" -> db.deleteMessage(current)
            }
            val last = db.lastVisible(room)
            val preview = when {
                last == null -> ""
                last.redacted -> "撤回了一条消息"
                else -> previewFor(last.kind, last.body, last.filename)
            }
            db.updateRoomLast(room, last?.ts ?: 0L, preview, last?.sender, last?.eventId)
            if (last == null) db.updateRoomLastEventId(room, null)
        }
        if (action == "删除" && current.status == "failed" && current.kind == "image")
            current.txnId?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]+")) }?.let { File(appContext.cacheDir, "pending_$it.img").delete() }
        refreshFromDb()
        messageRevision.update { it + 1 }
    }

    suspend fun clipboardImage(message: Message): Uri = withContext(Dispatchers.IO) {
        val bitmap = loadImage(message.mediaUrl) ?: throw MatrixException.local("图片未加载，请联网后重试")
        val folder = File(appContext.cacheDir, "clipboard").apply { mkdirs() }
        folder.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 3600000 }?.forEach { it.delete() }
        val file = File(folder, "${UUID.randomUUID()}.png")
        file.outputStream().use {
            if (!bitmap.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                throw MatrixException.local("图片复制失败")
        }
        androidx.core.content.FileProvider.getUriForFile(appContext, appContext.packageName + ".updates", file)
    }

    suspend fun locateMessage(room: String, id: String): Int = withContext(Dispatchers.IO) {
        val seen = hashSetOf<String>()
        var more = true
        while (true) {
            if (db.deleted(room, id)) error("原消息已从本机删除")
            val m = db.getMessage(id)
            if (m != null && m.roomId == room) {
                if (m.redacted) error("原消息已撤回")
                return@withContext db.historyDepth(room, m.ts)
            }
            if (!more) break
            more = loadOlderMessages(room, seen)
        }
        error("未找到原消息")
    }

    suspend fun forward(room: String, source: Message) = withContext(Dispatchers.IO) {
        val client = api ?: error("请重新登录")
        val target = db.getRoom(room)
        check(target?.membership == "join") { "无法向此聊天转发" }
        val m = db.getMessage(source.eventId)
        check(m != null && m.copy(relatesTo = source.relatesTo) == source && m.canForward()) { "原消息已变化，请重新选择" }
        deliver(client, room, messageContent(m, m.mediaUrl))
    }

    private fun messageContent(m: Message, url: String?) = buildJsonObject {
            val media = m.kind in setOf("image", "file", "audio", "video", "sticker")
            put("msgtype", if (!media) "m.text" else "m.${m.kind}")
            put("body", m.body)
            m.html?.let { put("format", "org.matrix.custom.html"); put("formatted_body", it) }
            m.bundle?.let { put("ink.qingwu.forward", Json.parseToJsonElement(it)) }
            if (media) {
                put("url", requireNotNull(url))
                m.filename?.let { put("filename", it) }
                putJsonObject("info") {
                    m.mime?.let { put("mimetype", it) }
                    if (m.width > 0) put("w", m.width)
                    if (m.height > 0) put("h", m.height)
                    if (m.size > 0) put("size", m.size)
                }
            }
        }


    suspend fun forwardTogether(room: String, batch: List<Message>) = withContext(Dispatchers.IO) {
        val client = api ?: error("请重新登录")
        val text = batch.joinToString("\n", prefix = "聊天记录（${batch.size} 条）\n") { "${it.senderName}：${it.body}" }
        val content = buildJsonObject {
            put("msgtype", "m.text")
            put("body", text)
            putJsonArray("ink.qingwu.forward") {
                batch.forEach { msg ->
                    check(msg.canForward() && db.getMessage(msg.eventId) == msg) { "原消息已变化，请重新选择" }
                    add(buildJsonObject {
                        put("sender", msg.senderName)
                        put("ts", msg.ts)
                        put("body", msg.body)
                        msg.html?.let { put("html", it) }
                        put("kind", msg.kind)
                        msg.mediaUrl?.let { put("url", it) }
                    })
                }
            }
        }
        check(content.toString().toByteArray().size < 60000) { "合并内容过长，请分批转发" }
        deliver(client, room, content)
    }

    fun duration(id: String) = db.getMeta("duration:$id")?.toLongOrNull()

    suspend fun voiceBytes(url: String): ByteArray {
        require(url.startsWith("mxc://") || url.startsWith("secure:"))
        return api?.let { download(it, url) } ?: error("无法下载语音")
    }

    fun sendVoice(room: String, bytes: ByteArray, duration: Long, reply: String?) {
        val client = api ?: return
        scope.launch(Dispatchers.IO) {
            try {
                val url = upload(client, room, bytes, "voice.m4a", "audio/mp4")
                deliver(client, room, buildJsonObject {
                    put("msgtype", "m.audio")
                    put("body", "语音 ${(duration + 999) / 1000}″")
                    put("filename", "voice.m4a")
                    put("url", url)
                    putJsonObject("info") {
                        put("duration", duration)
                        put("size", bytes.size)
                        put("mimetype", "audio/mp4")
                    }
                }.withReply(reply))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { actionMessage.value = "语音发送失败：${e.message}" }
        }
    }

    private suspend fun deliver(client: MatrixApi, room: String, content: JsonObject) {
        val target = db.getRoom(room)
        check(api === client && target?.membership == "join") { "当前无法发送" }
        val me = session.value?.userId ?: error("请重新登录")
        val eventId = sendEvent(client, room, newTxnId(), content)
        // Keep the destination visible even when sync is delayed.
        db.transaction {
            if (api === client && db.getMessage(eventId) == null && !db.deleted(room, eventId)) {
                val local = if (content.str("url")?.startsWith("secure:") == true) encryptedContent(content) else content
                handleMessageEvent(room, buildJsonObject {}, local, eventId, me,
                    System.currentTimeMillis(), initial = true, selfUserId = me, historical = false)
            }
        }
        if (api === client) refreshFromDb()
    }

    suspend fun attachmentBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
        when {
            url.startsWith("mxc://") || url.startsWith("secure:") -> api?.let { download(it, url) }
            url.startsWith("file://") -> readLocalBytes(url)
            else -> null
        } ?: error("无法下载附件")
    }

    suspend fun saveDocument(url: String, destination: Uri) = withContext(Dispatchers.IO) {
        val bytes = attachmentBytes(url)
        checkNotNull(appContext.contentResolver.openOutputStream(destination)).use { it.write(bytes) }
    }

    suspend fun collectMessage(message: Message, sticker: Boolean) = withContext(Dispatchers.IO) {
        val account = library.current()
        val bytes = message.mediaUrl?.let { attachmentBytes(it) }
        library.store(account, message, sticker, bytes)
    }

    suspend fun sendSaved(room: String, item: SavedItem) = withContext(Dispatchers.IO) {
        val client = api ?: error("请重新登录")
        val m = item.message
        check(library.exists(item)) { "收藏已移除" }
        val url = if (m.mediaUrl != null) {
            val bytes = library.attachment(item).readBytes()
            check(api === client)
            upload(client, room, bytes, m.filename ?: "attachment", m.mime ?: "application/octet-stream")
        } else null
        deliver(client, room, messageContent(if (item.sticker) m.copy(kind = "sticker") else m, url))
    }

    suspend fun saveImage(url: String, destination: Uri?) = withContext(Dispatchers.IO) {
        val bytes = when {
            url.startsWith("mxc://") || url.startsWith("secure:") -> api?.let { download(it, url) }
            url.startsWith("file://") -> readLocalBytes(url)
            else -> null
        } ?: error("无法读取图片")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val mime = bounds.outMimeType ?: error("图片格式无效")
        val resolver = appContext.contentResolver
        if (destination != null) {
            checkNotNull(resolver.openOutputStream(destination)).use { it.write(bytes) }
        } else {
            check(android.os.Build.VERSION.SDK_INT >= 29)
            val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "jpg"
            val values = android.content.ContentValues().apply {
                put("_display_name", "Changting_${System.currentTimeMillis()}.$ext")
                put("mime_type", mime)
                put("relative_path", "Pictures/Changting")
                put("is_pending", 1)
            }
            val uri = checkNotNull(resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            try {
                checkNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
                values.clear()
                values.put("is_pending", 0)
                check(resolver.update(uri, values, null, null) == 1)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
    }

    fun sendText(roomId: String, text: String, reply: String? = null, mentions: Set<String> = emptySet()) {
        val s = session.value ?: return
        val mApi = api ?: return
        val body = text.trim()
        if (body.isEmpty()) return
        val txn = newTxnId()
        val localId = "~local:$txn"
        val now = System.currentTimeMillis()
        val me = db.memberName(roomId, s.userId)
        db.upsertMessage(Message(localId, roomId, s.userId, me, now, "text", body, mentionIds = mentions.toList(), relatesTo = reply, status = "sending", txnId = txn))
        db.updateRoomLast(roomId, now, plainPreview(body), s.userId, null)
        refreshFromDb()
        scope.launch {
            try {
                val eventId = sendEvent(mApi, roomId, txn, buildJsonObject {
                    put("msgtype", "m.text")
                    put("body", body)
                    putMarkdown(body)
                    if (mentions.isNotEmpty()) putJsonObject("m.mentions") {
                        putJsonArray("user_ids") { mentions.forEach { add(JsonPrimitive(it)) } }
                    }
                }.withReply(reply))
                db.confirmLocalEcho(localId, eventId)
                runCatching { mApi.sendTyping(roomId, s.userId, false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                db.markMessageStatus(localId, "failed")
            }
            refreshFromDb()
        }
    }

    fun sendImage(roomId: String, uri: Uri, reply: String? = null, captured: File? = null) {
        sendAttachment(roomId, uri, reply, true, captured)
    }

    fun sendFile(roomId: String, uri: Uri, reply: String? = null) {
        sendAttachment(roomId, uri, reply, false, null)
    }

    private fun sendAttachment(roomId: String, uri: Uri, reply: String?, image: Boolean, captured: File?) {
        var kind = if (image) "image" else "file"
        val cache = media
        val s = session.value ?: return
        val mApi = api ?: return
        val txn = newTxnId()
        val localId = "~local:$txn"
        val now = System.currentTimeMillis()
        val me = db.memberName(roomId, s.userId)
        scope.launch {
            val localFile = File(appContext.cacheDir, "pending_${txn}.img")
            var mime = if (image) "image/jpeg" else "application/octet-stream"
            var name = if (image) "photo_${now}.jpg" else "文件"
            var w = 0
            var h = 0
            var size = 0L
            var duration = 0L
            try {
                val resolver = appContext.contentResolver
                mime = resolver.getType(uri) ?: mime
                if (!image) {
                    if (mime.startsWith("video/")) kind = "video"
                    val column = android.provider.OpenableColumns.DISPLAY_NAME
                    val label = resolver.query(uri, arrayOf(column), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                    name = label?.substringAfterLast('/')?.filterNot { it.isISOControl() }?.take(180)?.ifBlank { "文件" } ?: "文件"
                }
                val bytes = resolver.openInputStream(uri)?.use { it.readAttachment() } ?: error("无法读取附件")
                if (image) {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    check(opts.outWidth > 0 && opts.outHeight > 0) { "无法识别图片" }
                    mime = opts.outMimeType ?: mime
                    name = "photo_${now}.${extFor(mime)}"
                    w = opts.outWidth
                    h = opts.outHeight
                }
                check(api === mApi)
                localFile.writeBytes(bytes)
                if (kind == "video") {
                    val metadata = android.media.MediaMetadataRetriever()
                    try {
                        metadata.setDataSource(localFile.path)
                        w = metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                        h = metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                        duration = metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                    } catch (_: RuntimeException) {
                        // Send the original even when this device has no decoder for it.
                    } finally { metadata.release() }
                }
                size = bytes.size.toLong()
                db.upsertMessage(
                    Message(
                        localId, roomId, s.userId, me, now, kind, name,
                        mediaUrl = Uri.fromFile(localFile).toString(), mime = mime, width = w, height = h,
                        size = size, filename = name, relatesTo = reply, status = "uploading", txnId = txn
                    )
                )
                db.updateRoomLast(roomId, now, previewFor(kind, name, name), s.userId, null)
                refreshFromDb()

                val mxc = upload(mApi, roomId, bytes, name, mime)
                if (image) cache?.saveUpload(mxc, bytes)
                db.updateLocalMedia(localId, mxc)
                refreshFromDb()
                val content = buildJsonObject {
                    put("msgtype", "m.$kind")
                    put("body", name)
                    put("filename", name)
                    put("url", mxc)
                    put("info", buildJsonObject {
                        put("mimetype", mime)
                        put("size", size)
                        if (w > 0 && h > 0) { put("w", w); put("h", h) }
                        if (duration > 0) put("duration", duration)
                    })
                }
                val eventId = sendEvent(mApi, roomId, txn, content.withReply(reply))
                db.confirmLocalEcho(localId, eventId)
                localFile.delete()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (api !== mApi) return@launch
                if (!localFile.exists()) {
                    actionMessage.value = e.message ?: "附件读取失败"
                    return@launch
                }
                if (db.getMessage(localId) == null) {
                    db.upsertMessage(
                        Message(
                            localId, roomId, s.userId, me, now, kind, name,
                            mediaUrl = "file://${localFile.absolutePath}", mime = mime, width = w, height = h,
                            size = size, filename = name, relatesTo = reply, status = "failed", txnId = txn
                        )
                    )
                } else {
                    db.markMessageStatus(localId, "failed")
                }
            } finally {
                if (captured?.parentFile == File(appContext.cacheDir, "camera")) captured?.delete()
            }
            refreshFromDb()
        }
    }

    /** 失败重试：文字直接重发；图片若已上传过就复用 mxc，否则重传本地文件。 */
    fun retryMessage(roomId: String, eventId: String) {
        val cache = media
        val m = db.getMessage(eventId) ?: return
        if (m.status != "failed") return
        val mApi = api ?: return
        val txn = m.txnId ?: newTxnId()
        db.markMessageStatus(eventId, "sending")
        refreshFromDb()
        scope.launch {
            try {
                val content: JsonObject = when (m.kind) {
                    "text", "notice", "emote" -> buildJsonObject {
                        put("msgtype", if (m.kind == "text") "m.text" else if (m.kind == "notice") "m.notice" else "m.emote")
                        put("body", m.body)
                        putMarkdown(m.body)
                        if (m.mentionIds.isNotEmpty()) putJsonObject("m.mentions") {
                            put("user_ids", Json.encodeToJsonElement(m.mentionIds))
                        }
                    }
                    "image", "video", "file" -> {
                        var mxc = m.mediaUrl
                        if (mxc == null || (!mxc.startsWith("mxc://") && !mxc.startsWith("secure:"))) {
                            val bytes = readLocalBytes(mxc) ?: throw MatrixException.local("本地附件已失效")
                            mxc = upload(mApi, roomId, bytes, m.filename ?: "photo.jpg", m.mime ?: "image/jpeg")
                            if (m.kind == "image") cache?.saveUpload(mxc, bytes)
                            db.updateLocalMedia(eventId, mxc)
                        }
                        buildJsonObject {
                            put("msgtype", "m.${m.kind}")
                            put("body", m.filename ?: "图片")
                            put("filename", m.filename ?: "photo.jpg")
                            put("url", mxc)
                            put("info", buildJsonObject {
                                put("mimetype", m.mime ?: "image/jpeg")
                                put("size", m.size)
                                put("w", m.width)
                                put("h", m.height)
                            })
                        }
                    }
                    else -> throw MatrixException.local("暂不支持重试该类型消息")
                }
                val realId = sendEvent(mApi, roomId, txn, content.withReply(m.relatesTo))
                db.confirmLocalEcho(eventId, realId)
                if (m.kind in setOf("image", "video", "file")) File(appContext.cacheDir, "pending_${txn}.img").delete()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                db.markMessageStatus(eventId, "failed")
            }
            refreshFromDb()
        }
    }

    private fun newTxnId(): String = "ct${System.currentTimeMillis()}${Random().nextInt(9000) + 1000}"

    private fun extFor(mime: String): String = when {
        mime.contains("png") -> "png"
        mime.contains("gif") -> "gif"
        mime.contains("webp") -> "webp"
        else -> "jpg"
    }

    private fun readLocalBytes(url: String?): ByteArray? {
        if (url == null) return null
        val path = when {
            url.startsWith("file://") -> Uri.parse(url).path
            else -> null
        } ?: return null
        val f = File(path)
        return if (f.parentFile == appContext.cacheDir && f.name.startsWith("pending_") &&
            f.name.endsWith(".img") && f.isFile) f.readBytes() else null
    }

    // ------------------------------------------------------------------ 邀请 / 加入 / 退出 / 公开房间 / 私聊

    suspend fun acceptInvite(roomId: String): Result<String> = runCatching {
        val mApi = api ?: throw MatrixException.local("未登录")
        val realId = mApi.joinRoom(roomId)
        db.ensureRoom(realId)
        db.setMembership(realId, "join")
        db.recomputeName(realId)
        notifier.clearRoom(realId)
        refreshFromDb()
        actionMessage.value = "已加入聊天"
        realId
    }

    suspend fun declineInvite(roomId: String): Result<Unit> = runCatching {
        val mApi = api ?: throw MatrixException.local("未登录")
        mApi.leaveRoom(roomId)
        db.deleteRoom(roomId)
        notifier.clearRoom(roomId)
        refreshFromDb()
    }

    suspend fun joinRoomById(raw: String): Result<String> = runCatching {
        val mApi = api ?: throw MatrixException.local("未登录")
        val text = raw.trim()
        if (text.isEmpty()) throw MatrixException.local("请输入房间 ID 或别名，例如 #room:server")
        val id = mApi.joinRoom(text)
        db.ensureRoom(id)
        db.setMembership(id, "join")
        notifier.clearRoom(id)
        refreshFromDb()
        id
    }

    suspend fun leaveRoom(roomId: String): Result<Unit> = runCatching {
        val mApi = api ?: throw MatrixException.local("未登录")
        mApi.leaveRoom(roomId)
        db.deleteRoom(roomId)
        notifier.clearRoom(roomId)
        if (activeRoomId == roomId) activeRoomId = null
        roomMembers.update { it - roomId }
        refreshFromDb()
    }

    suspend fun loadDirectory(loadMore: Boolean = false): Result<Unit> {
        val mApi = api ?: return Result.failure(MatrixException.local("未登录"))
        val cur = directory.value
        if (cur.loading || cur.loadingMore) return Result.success(Unit)
        directory.value = if (loadMore) cur.copy(loadingMore = true) else DirectoryState(loading = true)
        return try {
            val page = mApi.publicRooms(limit = 30, since = if (loadMore) cur.nextBatch else null)
            directory.value = DirectoryState(
                loading = false,
                rooms = if (loadMore) cur.rooms + page.rooms else page.rooms,
                nextBatch = page.nextBatch,
                error = null
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            if (api === mApi) directory.value = cur.copy(loading = false, loadingMore = false)
            throw e
        } catch (e: Exception) {
            directory.value = if (loadMore) cur.copy(loadingMore = false, error = e.message)
            else DirectoryState(loading = false, error = e.message)
            Result.failure(e)
        }
    }

    suspend fun joinPublicRoom(roomId: String): Result<String> = runCatching {
        val mApi = api ?: throw MatrixException.local("未登录")
        val id = mApi.joinRoom(roomId)
        db.ensureRoom(id)
        db.setMembership(id, "join")
        directory.value.rooms.firstOrNull { it.roomId == id }?.name?.takeIf { it.isNotBlank() }?.let {
            if (db.getRoom(id)?.name.isNullOrBlank()) db.updateExplicitName(id, it)
        }
        notifier.clearRoom(id)
        refreshFromDb()
        id
    }

    suspend fun createGroup(name: String, invitees: List<String>): Result<String> = runCatching {
        val client = api ?: throw MatrixException.local("未登录")
        val title = name.trim()
        if (title.isEmpty()) throw MatrixException.local("请输入房间名称")
        val users = invitees.distinct().filterNot { it == session.value?.userId }
        val id = client.createGroup(title, users)
        if (client !== api) throw CancellationException()
        db.transaction {
            db.ensureRoom(id)
            db.setMembership(id, "join")
            db.updateExplicitName(id, title)
            if (db.getRoom(id)?.lastTs == 0L) db.updateRoomLast(id, System.currentTimeMillis(), "", null, null)
        }
        refreshFromDb()
        requestSyncNow()
        id
    }

    suspend fun openDirect(userId: String): Result<String> = runCatching {
        val s = session.value ?: throw MatrixException.local("未登录")
        if (userId == s.userId) throw MatrixException.local("不能和自己私聊")
        val existing = directMap[userId]?.lastOrNull { rid -> rooms.value.any { it.roomId == rid && it.membership == "join" } }
        if (existing != null) return@runCatching existing
        val mApi = api ?: throw MatrixException.local("未登录")
        val roomId = mApi.createDirectRoom(userId)
        directMap.getOrPut(userId) { ArrayList() }.add(roomId)
        val mapJson = buildJsonObject {
            directMap.forEach { (k, v) -> putJsonArray(k) { v.forEach { add(JsonPrimitive(it)) } } }
        }
        db.putMeta("m_direct", mapJson.toString())
        db.ensureRoom(roomId)
        db.setDirect(roomId, true)
        db.setMembership(roomId, "join")
        db.recomputeName(roomId)
        refreshFromDb()
        roomId
    }

    suspend fun loadRoomMembers(roomId: String): Result<List<Member>> = runCatching {
        val mApi = api ?: throw MatrixException.local("未登录")
        val list = mApi.joinedMembers(roomId)
        list.forEach { db.upsertMember(it) }
        db.updateMemberCount(roomId, list.size)
        db.recomputeName(roomId)
        roomMembers.update { it + (roomId to list) }
        refreshFromDb()
        list
    }

    // ------------------------------------------------------------------ 服务端历史记录

    private val historyLock = Mutex()

    suspend fun hasOlderMessages(roomId: String) = withContext(Dispatchers.IO) {
        db.getMeta("older:$roomId") != ""
    }

    // A missing token is valid for rooms cached by versions predating server pagination.
    // An empty token is our persistent end marker. Never advance it without the corresponding rows.
    suspend fun backfillRoom(roomId: String, onPage: (Int) -> Unit) {
        val seen = hashSetOf<String>()
        var count = 0
        while (true) {
            val next = loadOlderMessages(roomId, seen)
            onPage(++count)
            if (!next) return
            delay(200)
        }
    }

    suspend fun loadOlderMessages(roomId: String, seen: MutableSet<String>? = null): Boolean = withContext(Dispatchers.IO) {
        val client = api ?: throw MatrixException.local("请重新登录")
        val me = session.value?.userId ?: throw MatrixException.local("请重新登录")
        historyLock.withLock {
            val key = "older:$roomId"
            val from = db.getMeta(key)
            if (from == "") return@withLock false
            if (from != null && seen?.add(from) == false) throw MatrixException.local("历史分页重复，请稍后重试")
            val page = try {
                client.olderMessages(roomId, from)
            } catch (e: MatrixException) {
                if (e.httpStatus == 403) throw MatrixException.local("没有权限读取此聊天的历史消息")
                if (e.httpStatus != 429 || e.retryAfterMs == null) throw e
                delay(e.retryAfterMs.coerceAtLeast(500))
                client.olderMessages(roomId, from)
            }
            val events = page.arr("chunk") ?: throw MatrixException.local("服务器未返回历史消息列表")
            val next = page.str("end").orEmpty()
            if (next.isNotEmpty() && next == from) throw MatrixException.local("服务器未推进历史记录，请稍后重试")
            db.transaction {
                if (api !== client || db.getRoom(roomId)?.membership != "join") {
                    throw CancellationException("已离开会话")
                }
                if (db.getMeta(key) != from) throw MatrixException.local("同步进度已更新，请重试")
                for (event in events) {
                    applyHistoryEvent(roomId, event as? JsonObject ?: continue, me)
                }
                db.putMeta(key, next)
            }
            if (api === client && activeRoomId == roomId) refreshFromDb()
            next.isNotEmpty()
        }
    }

    private fun applyHistoryEvent(roomId: String, event: JsonObject, me: String) {
        val id = event.str("event_id") ?: return
        val type = event.str("type") ?: return
        if (event.str("room_id")?.let { it != roomId } == true) return
        val content = event.obj("content") ?: return
        val prefix = "history:${roomId.length}:$roomId:"
        val relation = content.obj("m.relates_to")
        // /messages returns newest first. A redaction or edit can precede its target by many pages.
        if (type == "m.room.redaction") {
            val target = event.str("redacts") ?: content.str("redacts") ?: return
            val original = db.getMessage(target)
            if (original == null) db.putMeta(prefix + target, "redacted")
            else if (original.roomId == roomId) db.redactMessage(target)
            return
        }
        if (type == "m.room.message" && relation?.str("rel_type") == "m.replace") {
            val target = relation.str("event_id") ?: return
            if (db.deleted(roomId, target)) return
            if (db.getMessage(target) == null) {
                if (db.getMeta(prefix + target) == null) db.putMeta(prefix + target, event.toString())
            } else applyTimelineEvent(roomId, event, true, me, historical = true)
            return
        }
        if (type !in setOf("m.room.message", "m.sticker", "m.room.encrypted", "m.reaction")) return
        val existing = db.getMessage(id)
        if (existing != null && existing.roomId != roomId) return
        val pending = db.getMeta(prefix + id)
        if (existing == null) applyTimelineEvent(roomId, event, true, me, historical = true)
        if (pending == "redacted" || event.obj("unsigned")?.obj("redacted_because") != null) {
            db.redactMessage(id)
        } else if (pending != null) {
            applyTimelineEvent(roomId, Json.parseToJsonElement(pending).jsonObject, true, me, historical = true)
        }
        if (pending != null) db.removeMeta(prefix + id)
    }

    suspend fun searchHistory(room: String, query: String, category: String, start: Long, end: Long) = withContext(Dispatchers.IO) {
        db.searchHistory(room, query, category, start, end)
    }

    suspend fun historyCounts() = withContext(Dispatchers.IO) { db.historyCounts() }

    suspend fun clearHistories(ids: Set<String>) = withContext(Dispatchers.IO) {
        historyLock.withLock {
            db.transaction {
                ids.forEach { room ->
                    db.clearRoomHistory(room, keepPinned = true, sentOnly = true)
                    db.lastVisible(room)?.let { last ->
                        db.updateRoomLast(room, last.ts, previewFor(last.kind, last.body, last.filename), last.sender, last.eventId)
                    }
                }
            }
            messageRevision.update { it + 1 }
            refreshFromDb()
        }
    }

    suspend fun access(room: String) = (api ?: error("请重新登录")).access(room)

    suspend fun inviteMembers(room: String, ids: List<String>): Map<String, String> {
        val client = api ?: error("请重新登录")
        val me = session.value?.userId ?: error("请重新登录")
        val current = client.access(room)
        check(current.canInvite(me)) { "没有邀请权限，请联系管理员" }
        return ids.distinct().associateWith { id ->
            check(client === api) { "登录已变化" }
            when {
                id == me -> "不能邀请自己"
                !id.startsWith("@") || id.indexOf(':') < 2 || id.endsWith(':') -> "用户 ID 格式错误"
                current.memberships[id] == "join" -> "已在群内"
                current.memberships[id] == "invite" -> "已邀请"
                current.memberships[id] == "ban" -> "已被封禁"
                else -> try {
                    client.invite(room, id)
                    "已邀请"
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: MatrixException) {
                    when (e.httpStatus) {
                        403 -> "失败 · 服务器拒绝邀请，请检查权限或对方的邀请设置"
                        429 -> "失败 · 请求频繁，请稍后重试"
                        else -> "失败 · ${e.message ?: "请重试"}"
                    }
                } catch (e: Exception) { "失败 · 网络连接异常，请重试" }
            }
        }
    }

    suspend fun setAdmin(room: String, user: String, enable: Boolean) {
        val client = api ?: error("请重新登录")
        val current = client.access(room)
        check(current.manage(session.value?.userId.orEmpty(), user) && (current.level(user) < 50) == enable) {
            "权限已变化，请刷新后重试"
        }
        val power = current.power ?: buildJsonObject {
            putJsonObject("users") { if (!current.permanent) current.owners.forEach { put(it, 100) } }
        }
        val users = power.obj("users").orEmpty().toMutableMap()
        if (enable) users[user] = JsonPrimitive(50) else users.remove(user)
        client.putState(room, "m.room.power_levels", JsonObject(power + ("users" to JsonObject(users))))
    }

    suspend fun changeTopic(room: String, topic: String) = withContext(Dispatchers.IO) {
        val client = api ?: error("请重新登录")
        client.putState(room, "m.room.topic", buildJsonObject { put("topic", topic) })
        if (client === api) { db.setTopic(room, topic); refreshFromDb() }
    }

    suspend fun rename(name: String, room: String?) = withContext(Dispatchers.IO) {
        val client = api ?: error("请重新登录")
        if (room == null) {
            val user = session.value?.userId ?: error("请重新登录")
            client.changeName(user, name)
            if (api !== client) return@withContext
            val updated = session.value?.copy(displayName = name) ?: return@withContext
            client.session = updated
            saveSession(updated)
        } else {
            client.putState(room, "m.room.name", buildJsonObject { put("name", name) })
            if (api === client) { db.updateExplicitName(room, name); refreshFromDb() }
        }
    }

    suspend fun updateAvatar(jpeg: ByteArray, room: String? = null) = withContext(Dispatchers.IO) {
        val client = api ?: throw MatrixException.local("请重新登录")
        val user = session.value?.userId ?: throw MatrixException.local("请重新登录")
        val cache = media
        val uri = client.uploadMedia(jpeg, "avatar.jpg", "image/jpeg")
        if (api !== client) return@withContext
        if (room != null) {
            client.putState(room, "m.room.avatar", buildJsonObject { put("url", uri) })
            if (api === client) {
                cache?.saveUpload(uri, jpeg, MediaKind.AVATAR)
                db.setAvatar(room, uri)
                refreshFromDb()
            }
            return@withContext
        }
        client.setAvatar(user, uri)
        val current = session.value ?: return@withContext
        if (api !== client || current.userId != user) return@withContext
        cache?.saveUpload(uri, jpeg, MediaKind.AVATAR)
        val updated = current.copy(avatarUrl = uri)
        client.session = updated
        saveSession(updated)
    }

    suspend fun localHistory(roomId: String, limit: Int): List<Message> =
        withContext(Dispatchers.IO) { db.listMessages(roomId, limit) }

    // ------------------------------------------------------------------ 本地存储和媒体

    suspend fun storageUsage(): StorageUsage = withContext(Dispatchers.IO) {
        val cache = media
        val path = appContext.getDatabasePath(db.databaseName).path
        val count = db.messageCount()
        val disk = android.os.StatFs(appContext.dataDir.path)
        val app = runCatching {
            val manager = appContext.getSystemService(android.app.usage.StorageStatsManager::class.java)
            val stats = manager.queryStatsForUid(android.os.storage.StorageManager.UUID_DEFAULT, android.os.Process.myUid())
            stats.appBytes + stats.dataBytes
        }.getOrElse {
            File(appContext.applicationInfo.sourceDir).length() +
                appContext.dataDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        StorageUsage(
            listOf("", "-wal", "-journal").sumOf { File(path + it).length() },
            count, cache?.size(MediaKind.AVATAR) ?: 0L, cache?.size(MediaKind.IMAGE) ?: 0L,
            appContext.noBackupFilesDir.listFiles().orEmpty().filter { it.name.startsWith("library-") }
                .sumOf { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } },
            app, disk.totalBytes, disk.availableBytes
        )
    }

    suspend fun clearMedia(kind: MediaKind): Boolean = withContext(Dispatchers.IO) {
        media?.clear(kind) == true
    }

    internal fun cachedImage(url: String?, thumbPx: Int?, kind: MediaKind): ImageBitmap? =
        url?.let { media?.cached(it, kind, thumbPx) }

    suspend fun loadImage(url: String?, thumbPx: Int? = null, kind: MediaKind = MediaKind.IMAGE): ImageBitmap? {
        if (url.isNullOrBlank()) return null
        val cache = media ?: return null
        val client = api ?: return null
        return withContext(Dispatchers.IO) {
            val maxDim = if (thumbPx != null) 360 else 1440
            try {
                when {
                    url.startsWith("file://") -> readLocalBytes(url)?.let { decodeImage(it, maxDim) }
                    url.startsWith("secure:") || (url.startsWith("mxc://") && thumbPx == null) ->
                        download(client, url)?.let { decodeImage(it, maxDim) }
                    url.startsWith("mxc://") -> cache.load(url, kind, thumbPx,
                        fetch = { download(client, url, thumbPx) },
                        decode = { decodeImage(it, maxDim) })
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun decodeImage(bytes: ByteArray, maxDim: Int): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val larger = maxOf(bounds.outWidth, bounds.outHeight)
        while (larger / sample > maxDim * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        return bmp.asImageBitmap()
    }

    companion object {
        private const val TAG = "Changting"

        /** 注册到 Matrix 服务器的 pusher app_id（反向域名）。 */
        private const val UP_APP_ID = "ink.qingwu.changting"

        private val SYNC_FILTER = buildJsonObject {
            put("room", buildJsonObject {
                put("timeline", buildJsonObject { put("limit", 40) })
            })
            put("presence", buildJsonObject {
                putJsonArray("not_types") { add(JsonPrimitive("*")) }
            })
            put("account_data", buildJsonObject {
                putJsonArray("types") { add(JsonPrimitive("m.direct")) }
            })
        }.toString()
    }
}
