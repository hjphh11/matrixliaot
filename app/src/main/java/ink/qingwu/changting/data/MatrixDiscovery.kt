package ink.qingwu.changting.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 服务器发现与协议自动适配。
 *
 * 顺序：
 *  1. https://<输入>/.well-known/matrix/client  → m.homeserver.base_url（域名委派，例如 qingwu.ink → matrix.qingwu.ink）
 *  2. GET <base>/_matrix/client/versions       → 可选协议版本 + unstable_features（没走通再试 :8448）
 *  3. GET <base>/login                         → 登录流程（判断是否支持 m.login.password）
 *  4. GET <origin>/_matrix/federation/v1/version → 服务端实现与版本（仅展示）
 *
 * 协商结果落到 [ServerProfile]：API 前缀（v3 / r0）、媒体模式（认证媒体 v1.11+ / 旧版 _matrix/media/v3）。
 */
object MatrixDiscovery {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    fun looksLikeUserId(text: String): Boolean = text.startsWith("@") && text.contains(":")

    /** 决定用哪台服务器：用户名写成完整 @user:server 时以它的域名为准，否则用「服务器」输入框。 */
    fun serverFromInput(rawServer: String, rawUser: String): String {
        val user = rawUser.trim()
        if (looksLikeUserId(user)) return user.substringAfterLast(":")
        val address = rawServer.trim()
        return if (address.equals("martix", ignoreCase = true)) "matrix.qingwu.ink" else address
    }

    suspend fun discover(rawInput: String): ServerProfile = withContext(Dispatchers.IO) {
        val input = rawInput.trim()
        if (input.isEmpty()) throw MatrixException.local("请填写服务器地址")
        val explicitScheme = input.startsWith("http://") || input.startsWith("https://")
        var base = if (explicitScheme) input.trimEnd('/') else "https://" + input.trim('/')
        val parsed = base.toHttpUrlOrNull() ?: throw MatrixException.local("服务器地址格式不正确：$input")

        // 1) .well-known 发现
        val wellKnown = runCatching { getJson(base + "/.well-known/matrix/client") }.getOrNull()
        val delegated = wellKnown?.obj("m.homeserver")?.str("base_url")
        if (!delegated.isNullOrBlank() && (delegated.startsWith("https://") || delegated.startsWith("http://"))) {
            base = delegated.trimEnd('/')
        }

        // 2) /versions 协议版本探测
        var versionsObj: JsonObject? = null
        val candidates = mutableListOf(base)
        val b = base.toHttpUrlOrNull()
        if (b != null && !explicitScheme && b.port == 443) candidates.add("https://${b.host}:8448")
        var lastErr: String? = null
        for (cand in candidates) {
            try {
                versionsObj = getJson(cand + "/_matrix/client/versions").jsonObject
                base = cand
                break
            } catch (e: Exception) {
                lastErr = e.message
            }
        }
        val vObj = versionsObj ?: throw MatrixException.local(
            "无法连接到该 Matrix 服务器（${lastErr ?: "请检查地址或网络"}）。已尝试：$base" +
                if (candidates.size > 1) " 与 :8448 端口" else ""
        )
        val versionsList = vObj.arr("versions")?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()
        if (versionsList.isEmpty()) throw MatrixException.local("服务器没有返回任何 Matrix 协议版本，可能不是 Matrix 服务器")
        val unstable = vObj.obj("unstable_features")?.entries
            ?.filter { (it.value as? JsonPrimitive)?.booleanOrNull == true }
            ?.map { it.key } ?: emptyList()

        fun atLeast(major: Int, minor: Int) = versionsList.any { v ->
            val m = Regex("""^v?(\d+)\.(\d+)""").find(v) ?: return@any false
            val maj = m.groupValues[1].toInt()
            maj > major || (maj == major && m.groupValues[2].toInt() >= minor)
        }

        val hasModern = versionsList.any { !it.startsWith("r") }
        val apiPrefix = if (hasModern) "/_matrix/client/v3" else "/_matrix/client/r0"
        val authenticatedMedia = atLeast(1, 11) || unstable.contains("org.matrix.msc3916.stable")

        // 3) 登录方式
        var loginFlows = emptyList<String>()
        for (prefix in listOf(apiPrefix, "/_matrix/client/r0")) {
            val login = runCatching { getJson(base + prefix + "/login") }.getOrNull() ?: continue
            loginFlows = login.arr("flows")?.mapNotNull { it.jsonObject.str("type") } ?: emptyList()
            if (loginFlows.isNotEmpty()) break
        }

        // 4) 服务端实现（联邦版本接口，公开可读）
        val finalUrl = base.toHttpUrlOrNull()
        val origin = buildString {
            append(finalUrl?.scheme ?: "https").append("://").append(finalUrl?.host ?: parsed.host)
            val port = finalUrl?.port ?: parsed.port
            if (port != 80 && port != 443) append(":").append(port)
        }
        val serverVersion = runCatching {
            getJson(origin + "/_matrix/federation/v1/version").obj("server")?.let { s ->
                listOfNotNull(s.str("name"), s.str("version")).joinToString(" ").ifBlank { null }
            }
        }.getOrNull()

        ServerProfile(
            serverName = base.toHttpUrlOrNull()?.host ?: parsed.host,
            baseUrl = base,
            inputServer = input,
            specVersions = versionsList,
            apiPrefix = apiPrefix,
            mediaMode = if (authenticatedMedia) "authenticated" else "legacy",
            serverVersion = serverVersion,
            loginFlows = loginFlows,
            unstableFeatures = unstable
        )
    }

    private fun getJson(url: String): JsonObject {
        val req = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return Json.parseToJsonElement(text).jsonObject
        }
    }
}
