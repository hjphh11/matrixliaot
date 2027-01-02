package ink.qingwu.changting.data

import kotlinx.serialization.json.JsonArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private fun networkFailure(error: Exception) = MatrixException.local(when (error) {
    is UnknownHostException -> "无法解析服务器地址，请检查地址和网络"
    is SocketTimeoutException -> "服务器响应超时，请稍后重试"
    is SSLException -> "无法建立安全连接，请检查服务器证书和设备时间"
    is ConnectException -> "无法连接服务器，请检查网络或服务器地址"
    else -> "网络连接中断，请稍后重试"
})

/**
 * 薄的 Matrix Client-Server API 客户端。
 *
 * 所有路径都按 [ServerProfile] 协商出来的前缀拼接：
 *  - 现代服务器：/_matrix/client/v3
 *  - 只有 r0.x 的老服务器：/_matrix/client/r0
 *  - 媒体：v1.11+ 走认证媒体 /_matrix/client/v1/media，否则 /_matrix/media/v3
 *
 * 另外统一处理：Bearer 鉴权、M_UNKNOWN_TOKEN 时用 refresh_token 自动续期一次、429/错误文案归一化。
 */
class MatrixApi(
    val profile: ServerProfile,
    var session: Session?,
    var onSessionUpdated: ((Session) -> Unit)? = null
) {
    private val base = profile.baseUrl.trimEnd('/')
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private var lastRefreshAt = 0L
    private var refreshCount = 0

    private data class Raw(val code: Int, val bytes: ByteArray)

    private fun cs(path: String) = base + profile.apiPrefix + path
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun errorFrom(raw: Raw): MatrixException {
        val text = String(raw.bytes)
        val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
        val errcode = obj?.str("errcode")
        val serverMsg = obj?.str("error")
        return MatrixException(
            errcode, raw.code,
            MatrixException.friendly(errcode, serverMsg, raw.code),
            obj?.long("retry_after_ms")
        )
    }

    private fun send(
        method: String,
        url: String,
        jsonBody: String? = null,
        auth: Boolean = true,
        rawBody: RequestBody? = null,
        headers: Map<String, String> = emptyMap(),
        accept: String = "application/json",
        retryAuth: Boolean = true
    ): Raw {
        val reqBody: RequestBody? = rawBody ?: when (method) {
            "GET", "HEAD", "DELETE" -> null
            else -> (jsonBody ?: "{}").toRequestBody(jsonMediaType)
        }
        val builder = Request.Builder().url(url).header("Accept", accept)
        if (auth) session?.accessToken?.let { builder.header("Authorization", "Bearer $it") }
        headers.forEach { (k, v) -> builder.header(k, v) }
        try {
            builder.method(method, reqBody)
        } catch (e: IllegalArgumentException) {
            throw MatrixException.local("请求构造失败：${e.message}")
        }
        val raw: Raw = try {
            client.newCall(builder.build()).execute().use { resp ->
                Raw(resp.code, resp.body?.bytes() ?: ByteArray(0))
            }
        } catch (e: Exception) {
            throw networkFailure(e)
        }
        if (raw.code == 401 && auth && retryAuth) {
            val errcode = runCatching {
                Json.parseToJsonElement(String(raw.bytes)).jsonObject.str("errcode")
            }.getOrNull()
            if (errcode == "M_UNKNOWN_TOKEN" && session?.refreshToken != null && refresh()) {
                return send(method, url, jsonBody, auth, rawBody, headers, accept, retryAuth = false)
            }
        }
        return raw
    }

    /** 用 refresh_token 换新的 access_token；失败返回 false（调用方会收到原始的 401）。 */
    @Synchronized
    private fun refresh(): Boolean {
        val s = session ?: return false
        // 并发请求同时撞 401 时只真正刷新一次
        if (refreshCount > 0 && System.currentTimeMillis() - lastRefreshAt < 3000) return true
        val rt = s.refreshToken ?: return false
        val body = buildJsonObject { put("refresh_token", rt) }.toString()
        val raw = try {
            send("POST", cs("/refresh"), jsonBody = body, auth = false, retryAuth = false)
        } catch (e: Exception) {
            return false
        }
        if (raw.code !in 200..299) return false
        val obj = runCatching { Json.parseToJsonElement(String(raw.bytes)).jsonObject }.getOrNull() ?: return false
        val newToken = obj.str("access_token") ?: return false
        val updated = s.copy(
            accessToken = newToken,
            refreshToken = obj.str("refresh_token") ?: rt,
            expiresAt = obj.long("expires_in_ms")?.let { System.currentTimeMillis() + it } ?: 0L
        )
        session = updated
        lastRefreshAt = System.currentTimeMillis()
        refreshCount++
        onSessionUpdated?.invoke(updated)
        return true
    }

    // ---------------------------------------------------------------- 登录 / 登出

    suspend fun login(username: String, password: String): Session = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("type", "m.login.password")
            put("identifier", buildJsonObject {
                put("type", "m.id.user")
                put("user", username)
            })
            put("password", password)
            put("initial_device_display_name", "长亭 Android")
            if (profile.specAtLeast(1, 3)) put("refresh_token", true)
        }
        val raw = send("POST", cs("/login"), jsonBody = payload.toString(), auth = false)
        if (raw.code !in 200..299) {
            val bodyObj = runCatching { Json.parseToJsonElement(String(raw.bytes)).jsonObject }.getOrNull()
            if (raw.code == 401 && (bodyObj?.arr("flows") != null || bodyObj?.str("session") != null)) {
                throw MatrixException("M_ADDITIONAL_AUTH", raw.code, "该服务器要求额外验证步骤（如 SSO / 验证码），当前版本仅支持账号密码登录")
            }
            throw errorFrom(raw)
        }
        val obj = Json.parseToJsonElement(String(raw.bytes)).jsonObject
        val userId = obj.str("user_id") ?: throw MatrixException("M_BAD_JSON", raw.code, "服务器未返回 user_id")
        val token = obj.str("access_token") ?: throw MatrixException("M_BAD_JSON", raw.code, "服务器未返回 access_token")
        val sess = Session(
            userId = userId,
            deviceId = obj.str("device_id") ?: "",
            accessToken = token,
            refreshToken = obj.str("refresh_token"),
            expiresAt = obj.long("expires_in_ms")?.let { System.currentTimeMillis() + it } ?: 0L,
            profile = profile
        )
        session = sess
        sess
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        runCatching { send("POST", cs("/logout"), jsonBody = "{}") }
        Unit
    }

    // ---------------------------------------------------------------- 同步

    suspend fun olderMessages(roomId: String, from: String?): JsonObject = withContext(Dispatchers.IO) {
        val url = cs("/rooms/${enc(roomId)}/messages").toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("dir", "b")
            ?.addQueryParameter("limit", "100")
            ?.apply { if (from != null) addQueryParameter("from", from) }
            ?.build() ?: throw MatrixException.local("服务器地址无效")
        val raw = getCancellable(url.toString())
        if (raw.code !in 200..299) throw errorFrom(raw)
        Json.parseToJsonElement(String(raw.bytes)).jsonObject
    }

    suspend fun changeName(user: String, name: String) = withContext(Dispatchers.IO) {
        val raw = send("PUT", cs("/profile/${enc(user)}/displayname"),
            jsonBody = buildJsonObject { put("displayname", name) }.toString())
        if (raw.code !in 200..299) throw errorFrom(raw)
    }

    suspend fun access(room: String) = withContext(Dispatchers.IO) {
        val raw = send("GET", cs("/rooms/${enc(room)}/state"))
        if (raw.code !in 200..299) throw errorFrom(raw)
        val events = (Json.parseToJsonElement(String(raw.bytes)) as JsonArray).mapNotNull { it as? JsonObject }
        fun state(type: String) = events.firstOrNull { it.str("type") == type && it.str("state_key") == "" }
        val create = state("m.room.create") ?: error("未取得房间创建信息")
        val info = create.obj("content") ?: error("缺少房间信息")
        val permanent = (info.str("room_version")?.toIntOrNull() ?: 1) >= 12
        val owners = buildSet {
            create.str("sender")?.let { add(it) }
            if (permanent) (info["additional_creators"] as? JsonArray)?.forEach { it.strOrNull()?.let { id -> add(id) } }
        }
        RoomAccess(owners, state("m.room.power_levels")?.obj("content"),
            permanent, events.filter { it.str("type") == "m.room.member" }.associate {
                it.str("state_key").orEmpty() to it.obj("content")?.str("membership").orEmpty()
            })
    }

    suspend fun invite(room: String, user: String) = withContext(Dispatchers.IO) {
        val raw = send("POST", cs("/rooms/${enc(room)}/invite"),
            jsonBody = buildJsonObject { put("user_id", user) }.toString())
        if (raw.code !in 200..299) throw errorFrom(raw)
    }

    suspend fun putState(room: String, type: String, content: JsonObject) = withContext(Dispatchers.IO) {
        val raw = send("PUT", cs("/rooms/${enc(room)}/state/$type/"), jsonBody = content.toString())
        if (raw.code !in 200..299) throw errorFrom(raw)
    }

    suspend fun setAvatar(userId: String, mxc: String) = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("avatar_url", mxc) }
        val raw = send("PUT", cs("/profile/${enc(userId)}/avatar_url"), jsonBody = body.toString())
        if (raw.code !in 200..299) throw errorFrom(raw)
    }

    suspend fun sync(since: String?, timeoutMs: Int, filter: String): JsonObject = withContext(Dispatchers.IO) {
        val url = cs("/sync").toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("timeout", timeoutMs.toString())
            ?.addQueryParameter("filter", filter)
            ?.apply { if (since != null) addQueryParameter("since", since) }
            ?.build()?.toString() ?: throw MatrixException.local("服务器地址无效：$base")
        val raw = getCancellable(url)
        if (raw.code !in 200..299) throw errorFrom(raw)
        Json.parseToJsonElement(String(raw.bytes)).jsonObject
    }

    private fun buildGet(url: String): Request {
        val builder = Request.Builder().url(url).header("Accept", "application/json").get()
        session?.accessToken?.let { builder.header("Authorization", "Bearer $it") }
        return builder.build()
    }

    /** GET 的可取消版本：协程被取消时立即 cancel OkHttp Call，避免旧的长轮询连接占着不放（同步加速用）。 */
    private suspend fun getCancellable(url: String): Raw {
        var raw = executeAsync(buildGet(url))
        if (raw.code == 401 && session?.refreshToken != null) {
            val errcode = runCatching {
                Json.parseToJsonElement(String(raw.bytes)).jsonObject.str("errcode")
            }.getOrNull()
            if (errcode == "M_UNKNOWN_TOKEN" && refresh()) {
                raw = executeAsync(buildGet(url))
            }
        }
        return raw
    }

    private suspend fun executeAsync(request: Request): Raw = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { runCatching { call.cancel() } }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isCancelled) return
                cont.resumeWithException(networkFailure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val raw = try {
                    response.use { Raw(it.code, it.body?.bytes() ?: ByteArray(0)) }
                } catch (e: IOException) {
                    if (!cont.isCancelled) cont.resumeWithException(networkFailure(e))
                    return
                }
                if (cont.isActive) cont.resume(raw)
            }
        })
    }

    // ---------------------------------------------------------------- 发消息 / 状态

    internal fun backupVersion(): JsonObject? {
        val raw = send("GET", cs("/room_keys/version"))
        if (raw.code == 404 && errorFrom(raw).errcode == "M_NOT_FOUND") return null
        if (raw.code !in 200..299) throw errorFrom(raw)
        return Json.parseToJsonElement(String(raw.bytes)).jsonObject
    }

    internal fun backupSession(version: String, room: String, id: String): JsonObject? {
        val raw = send("GET", cs("/room_keys/keys/${enc(room)}/${enc(id)}?version=${enc(version)}"))
        if (raw.code == 404 && errorFrom(raw).errcode == "M_NOT_FOUND") return null
        if (raw.code !in 200..299) throw errorFrom(raw)
        return Json.parseToJsonElement(String(raw.bytes)).jsonObject
    }

    internal fun backupKeys(version: String, upload: String? = null): JsonObject {
        val raw = send(if (upload == null) "GET" else "PUT", cs("/room_keys/keys?version=${enc(version)}"), upload)
        if (raw.code !in 200..299) throw errorFrom(raw)
        return Json.parseToJsonElement(String(raw.bytes)).jsonObject
    }

    internal fun uploadIdentity(keys: JsonObject, password: String) {
        val url = cs("/keys/device_signing/upload")
        var raw = send("POST", url, keys.toString())
        if (raw.code == 401) {
            val challenge = Json.parseToJsonElement(String(raw.bytes)).jsonObject
            check(challenge.arr("flows").orEmpty().any {
                it.objOrNull()?.arr("stages")?.map { stage -> stage.strOrNull() } == listOf("m.login.password")
            }) { "服务器不支持密码验证，请先在其他客户端设置身份" }
            val auth = buildJsonObject {
                put("type", "m.login.password")
                put("session", requireNotNull(challenge.str("session")))
                put("identifier", buildJsonObject {
                    put("type", "m.id.user")
                    put("user", checkNotNull(session).userId)
                })
                put("password", password)
            }
            raw = send("POST", url, JsonObject(keys + ("auth" to auth)).toString())
        }
        if (raw.code !in 200..299) throw errorFrom(raw)
    }

    internal fun loginDevices(): JsonArray {
        val raw = send("GET", cs("/devices"))
        if (raw.code !in 200..299) throw errorFrom(raw)
        return requireNotNull(Json.parseToJsonElement(String(raw.bytes)).jsonObject.arr("devices"))
    }

    internal fun uploadSignatures(body: String): String {
        val response = keyRequest("/keys/signatures/upload", body, false)
        check(Json.parseToJsonElement(response).jsonObject.obj("failures").isNullOrEmpty())
        return response
    }

    internal fun keyRequest(path: String, body: String, put: Boolean): String {
        val raw = send(if (put) "PUT" else "POST", cs(path), jsonBody = body)
        if (raw.code !in 200..299) throw errorFrom(raw)
        return String(raw.bytes)
    }

    suspend fun stateContent(room: String, type: String): JsonObject? = withContext(Dispatchers.IO) {
        val raw = send("GET", cs("/rooms/${enc(room)}/state/${enc(type)}/"))
        if (raw.code == 404 && runCatching { Json.parseToJsonElement(String(raw.bytes)).jsonObject.str("errcode") }.getOrNull() == "M_NOT_FOUND")
            return@withContext null
        if (raw.code !in 200..299) throw errorFrom(raw)
        Json.parseToJsonElement(String(raw.bytes)).jsonObject
    }

    suspend fun sendMessage(roomId: String, txnId: String, content: JsonObject, encrypted: Boolean = false, eventType: String = "m.room.message"): String = withContext(Dispatchers.IO) {
        val type = if (encrypted) "m.room.encrypted" else enc(eventType)
        val url = cs("/rooms/${enc(roomId)}/send/$type/${enc(txnId)}")
        val raw = send("PUT", url, jsonBody = content.toString())
        if (raw.code !in 200..299) throw errorFrom(raw)
        Json.parseToJsonElement(String(raw.bytes)).jsonObject.str("event_id")
            ?: throw MatrixException("M_BAD_JSON", raw.code, "服务器未返回 event_id")
    }

    suspend fun redact(room: String, id: String, txn: String) = withContext(Dispatchers.IO) {
        val raw = send("PUT", cs("/rooms/${enc(room)}/redact/${enc(id)}/${enc(txn)}"), jsonBody = "{}")
        if (raw.code !in 200..299) throw errorFrom(raw)
        if (Json.parseToJsonElement(String(raw.bytes)).jsonObject.str("event_id") == null)
            throw MatrixException.local("服务器未确认撤回")
    }

    suspend fun roomEvent(room: String, id: String): JsonObject = withContext(Dispatchers.IO) {
        val raw = send("GET", cs("/rooms/${enc(room)}/event/${enc(id)}"))
        if (raw.code !in 200..299) throw errorFrom(raw)
        Json.parseToJsonElement(String(raw.bytes)).jsonObject
    }

    suspend fun sendTyping(roomId: String, userId: String, typing: Boolean, timeoutMs: Int = 4000) = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("typing", typing)
            put("timeout", timeoutMs)
        }.toString()
        runCatching { send("PUT", cs("/rooms/${enc(roomId)}/typing/${enc(userId)}"), jsonBody = body) }
        Unit
    }

    suspend fun sendReadReceipt(roomId: String, eventId: String) = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("m.read", eventId) }.toString()
        var raw = send("POST", cs("/rooms/${enc(roomId)}/read_markers"), jsonBody = body)
        if (raw.code !in 200..299) {
            raw = send("POST", cs("/rooms/${enc(roomId)}/receipt/m.read/${enc(eventId)}"), jsonBody = "{}")
        }
        if (raw.code !in 200..299) throw errorFrom(raw)
    }

    // ---------------------------------------------------------------- 推送（UnifiedPush / pushers）

    /**
     * 校验 UnifiedPush 端点所在服务器是否提供 Matrix 推送网关：
     * GET <gateway> 应返回 {"unifiedpush":{"gateway":"matrix"}}（ntfy 等支持 Matrix 网关的推送服务器）。
     */
    suspend fun checkUnifiedPushGateway(gatewayUrl: String): Boolean = withContext(Dispatchers.IO) {
        val raw = runCatching { send("GET", gatewayUrl, auth = false) }.getOrNull() ?: return@withContext false
        if (raw.code !in 200..299) return@withContext false
        val obj = runCatching { Json.parseToJsonElement(String(raw.bytes)).jsonObject }.getOrNull() ?: return@withContext false
        obj.obj("unifiedpush")?.str("gateway") == "matrix"
    }

    /** 注册 HTTP pusher：pushkey = UnifiedPush 端点，data.url = Matrix 推送网关。 */
    suspend fun setPusher(endpoint: String, gatewayUrl: String, appId: String) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("pushers", buildJsonArray {
                add(buildJsonObject {
                    put("pushkey", endpoint)
                    put("kind", "http")
                    put("app_id", appId)
                    put("app_display_name", "长亭")
                    put("device_display_name", "长亭 Android")
                    put("lang", "zh-CN")
                    put("data", buildJsonObject { put("url", gatewayUrl) })
                })
            })
        }
        val raw = send("POST", cs("/pushers/set"), jsonBody = payload.toString())
        if (raw.code !in 200..299) throw errorFrom(raw)
    }

    /** 删除 pusher（kind = null）。 */
    suspend fun removePusher(endpoint: String, appId: String) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("pushers", buildJsonArray {
                add(buildJsonObject {
                    put("pushkey", endpoint)
                    put("kind", JsonNull)
                    put("app_id", appId)
                })
            })
        }
        val raw = send("POST", cs("/pushers/set"), jsonBody = payload.toString())
        if (raw.code !in 200..299) throw errorFrom(raw)
    }

    // ---------------------------------------------------------------- 房间

    suspend fun joinRoom(roomIdOrAlias: String, via: List<String> = emptyList()): String = withContext(Dispatchers.IO) {
        val url = cs("/join/${enc(roomIdOrAlias)}").toHttpUrlOrNull()?.newBuilder()
            ?.apply { via.forEach { addQueryParameter("server_name", it) } }
            ?.build()?.toString() ?: cs("/join/${enc(roomIdOrAlias)}")
        val raw = send("POST", url, jsonBody = "{}")
        if (raw.code !in 200..299) throw errorFrom(raw)
        Json.parseToJsonElement(String(raw.bytes)).jsonObject.str("room_id")
            ?: throw MatrixException("M_BAD_JSON", raw.code, "服务器未返回 room_id")
    }

    suspend fun leaveRoom(roomId: String) = withContext(Dispatchers.IO) {
        val raw = send("POST", cs("/rooms/${enc(roomId)}/leave"), jsonBody = "{}")
        if (raw.code !in 200..299) throw errorFrom(raw)
    }

    suspend fun createDirectRoom(userId: String): String = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("is_direct", true)
            put("preset", "trusted_private_chat")
            putJsonArray("invite") { add(kotlinx.serialization.json.JsonPrimitive(userId)) }
        }.toString()
        createRoom(body)
    }

    suspend fun createGroup(name: String, invitees: List<String>): String = withContext(Dispatchers.IO) {
        createRoom(buildJsonObject {
            put("name", name)
            put("preset", "private_chat")
            put("visibility", "private")
            put("is_direct", false)
            putJsonArray("invite") {
                invitees.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            }
        }.toString())
    }

    private fun createRoom(body: String): String {
        val raw = send("POST", cs("/createRoom"), jsonBody = body)
        if (raw.code !in 200..299) throw errorFrom(raw)
        return Json.parseToJsonElement(String(raw.bytes)).jsonObject.str("room_id")
            ?: throw MatrixException("M_BAD_JSON", raw.code, "服务器未返回 room_id")
    }

    suspend fun joinedMembers(roomId: String): List<Member> = withContext(Dispatchers.IO) {
        val raw = send("GET", cs("/rooms/${enc(roomId)}/joined_members"))
        if (raw.code !in 200..299) throw errorFrom(raw)
        val joined = Json.parseToJsonElement(String(raw.bytes)).jsonObject.obj("joined") ?: return@withContext emptyList()
        joined.map { (userId, el) ->
            val o = el.jsonObject
            Member(roomId, userId, o.str("display_name") ?: "", o.str("avatar_url"), "join")
        }
    }

    suspend fun getProfile(userId: String): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val raw = runCatching { send("GET", cs("/profile/${enc(userId)}")) }.getOrNull()
        if (raw != null && raw.code in 200..299) {
            val o = runCatching { Json.parseToJsonElement(String(raw.bytes)).jsonObject }.getOrNull()
            return@withContext Pair(o?.str("displayname"), o?.str("avatar_url"))
        }
        // 老服务器兜底：分别取 displayname / avatar_url
        val dn = runCatching { send("GET", cs("/profile/${enc(userId)}/displayname")) }.getOrNull()
            ?.takeIf { it.code in 200..299 }
            ?.let { runCatching { Json.parseToJsonElement(String(it.bytes)).jsonObject.str("displayname") }.getOrNull() }
        val av = runCatching { send("GET", cs("/profile/${enc(userId)}/avatar_url")) }.getOrNull()
            ?.takeIf { it.code in 200..299 }
            ?.let { runCatching { Json.parseToJsonElement(String(it.bytes)).jsonObject.str("avatar_url") }.getOrNull() }
        Pair(dn, av)
    }

    // ---------------------------------------------------------------- 公开房间目录

    suspend fun publicRooms(limit: Int = 40, since: String? = null, search: String? = null): PublicRoomsPage = withContext(Dispatchers.IO) {
        val url = cs("/publicRooms").toHttpUrlOrNull()?.newBuilder()
            ?.addQueryParameter("limit", limit.toString())
            ?.apply {
                if (!since.isNullOrBlank()) addQueryParameter("since", since)
                if (!search.isNullOrBlank()) addQueryParameter("filter", buildJsonObject {
                    put("generic_search_term", search)
                }.toString())
            }
            ?.build()?.toString() ?: cs("/publicRooms")
        var raw = send("GET", url)
        if (raw.code !in 200..299) {
            // 老服务器只支持 POST /publicRooms
            val body = buildJsonObject {
                put("limit", limit)
                if (!since.isNullOrBlank()) put("since", since)
                if (!search.isNullOrBlank()) put("filter", buildJsonObject { put("generic_search_term", search) })
            }.toString()
            raw = send("POST", cs("/publicRooms"), jsonBody = body)
        }
        if (raw.code !in 200..299) throw errorFrom(raw)
        val obj = Json.parseToJsonElement(String(raw.bytes)).jsonObject
        val chunk = obj["chunk"]?.let { it as? kotlinx.serialization.json.JsonArray }?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            PublicRoom(
                roomId = o.str("room_id") ?: return@mapNotNull null,
                name = o.str("name") ?: o.str("canonical_alias") ?: o.str("room_id") ?: "",
                topic = o.str("topic") ?: "",
                members = o.int("num_joined_members") ?: 0,
                avatarUrl = o.str("avatar_url"),
                alias = o.str("canonical_alias")
            )
        } ?: emptyList()
        PublicRoomsPage(chunk, obj.str("next_batch"))
    }

    // ---------------------------------------------------------------- 媒体

    suspend fun uploadMedia(bytes: ByteArray, filename: String, mime: String): String = withContext(Dispatchers.IO) {
        val mt = (mime.ifBlank { "application/octet-stream" }).toMediaType()
        val body = bytes.toRequestBody(mt)
        var raw = send("POST", base + "/_matrix/media/v3/upload?filename=" + enc(filename), rawBody = body)
        if (raw.code == 404 || raw.code == 405) {
            raw = send("POST", base + "/_matrix/client/v1/media/upload?filename=" + enc(filename), rawBody = body)
        }
        if (raw.code !in 200..299) throw errorFrom(raw)
        Json.parseToJsonElement(String(raw.bytes)).jsonObject.str("content_uri")
            ?: throw MatrixException("M_BAD_JSON", raw.code, "服务器未返回 content_uri")
    }

    /** 下载 mxc:// 媒体；thumbPx 非空时按正方形缩略图取。失败返回 null（UI 显示占位）。 */
    suspend fun downloadMedia(mxc: String, thumbPx: Int? = null): ByteArray? = withContext(Dispatchers.IO) {
        val m = Regex("^mxc://([^/]+)/(.+)$").find(mxc) ?: return@withContext null
        val server = enc(m.groupValues[1])
        val id = enc(m.groupValues[2])
        val authed = profile.mediaMode == "authenticated"
        fun legacyPath(kind: String) = if (kind == "thumb") {
            "/_matrix/media/v3/thumbnail/$server/$id?width=${thumbPx ?: 320}&height=${thumbPx ?: 320}&method=scale"
        } else {
            "/_matrix/media/v3/download/$server/$id?allow_redirect=true"
        }
        fun authedPath(kind: String) = if (kind == "thumb") {
            "/_matrix/client/v1/media/thumbnail/$server/$id?width=${thumbPx ?: 320}&height=${thumbPx ?: 320}&method=scale"
        } else {
            "/_matrix/client/v1/media/download/$server/$id?allow_redirect=true"
        }

        var raw: Raw
        if (authed) {
            raw = send("GET", base + authedPath(if (thumbPx != null) "thumb" else "full"), auth = true, accept = "*/*")
            if (raw.code !in 200..299) {
                // 有些服务器版本号报得新，但认证媒体还没开；回退到旧接口（仍带 token）
                raw = send("GET", base + legacyPath(if (thumbPx != null) "thumb" else "full"), auth = true, accept = "*/*")
            }
        } else {
            raw = send("GET", base + legacyPath(if (thumbPx != null) "thumb" else "full"), auth = true, accept = "*/*")
        }
        if (raw.code in 200..299) raw.bytes else null
    }
}

data class RoomAccess(val owners: Set<String>, val power: JsonObject?, val permanent: Boolean,
    val memberships: Map<String, String> = emptyMap()) {
    fun canInvite(me: String) = memberships[me] == "join" && level(me) >= (power?.int("invite") ?: 0)
    fun level(id: String): Int = when {
        id in owners && permanent -> Int.MAX_VALUE
        id in owners && power == null -> 100
        else -> power?.obj("users")?.int(id) ?: power?.int("users_default") ?: 0
    }
    fun allowed(id: String, type: String) = level(id) >=
        (power?.obj("events")?.int(type) ?: power?.int("state_default") ?: 50)
    fun role(id: String) = when {
        id in owners -> "房主"
        level(id) >= 50 -> "管理员"
        level(id) != 0 -> "权限 ${level(id)}"
        else -> "成员"
    }
    fun manage(me: String, id: String) = me != id && id !in owners &&
        allowed(me, "m.room.power_levels") && level(me) > maxOf(50, level(id)) &&
        (power?.int("users_default") ?: 0) < 50
}
