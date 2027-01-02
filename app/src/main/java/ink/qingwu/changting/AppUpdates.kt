package ink.qingwu.changting

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.content.edit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

enum class UpdateSource(val title: String, val base: String) {
    GITHUB("GitHub", "https://github.com/hjphh11/matrixliaot/releases"),
    RAIN("雨云", "https://cn-nb1.rains3.com/qingwu/changting");

    val manifest get() = if (this == GITHUB) "$base/latest/download/latest.json" else "$base/latest.json"
    fun apk(version: String, abi: String?): String {
        val dir = if (this == GITHUB) "$base/download/v$version" else base
        return "$dir/changting-$version-${abi ?: "debug"}.apk"
    }
}

data class Release(val version: String, val code: Long, val size: Long, val sha256: String, val notes: String, val abi: String? = null)
data class UpdateState(
    val source: UpdateSource,
    val release: Release? = null,
    val busy: Boolean = false,
    val received: Long = 0,
    val ready: File? = null,
    val error: String? = null
)

// The application owns the transfer so navigation and the install permission screen do not restart it.
class AppUpdates(private val context: Context) {
    private val prefs = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    val state = MutableStateFlow(UpdateState(if (prefs.getBoolean("rain", false)) UpdateSource.RAIN else UpdateSource.GITHUB))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = OkHttpClient.Builder().followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private var active: Call? = null
    private val folder get() = File(context.cacheDir, "updates")
    private class Failure(message: String) : Exception(message)

    fun cancel() { active?.cancel() }

    val startupPrompt = MutableStateFlow(false)

    private var lastLaunchCheck: Long? = null

    fun checkOnLaunch() {
        if (active != null || startupPrompt.value) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastLaunchCheck?.let { now - it < 30_000 } == true) return
        lastLaunchCheck = now
        val preferred = if (prefs.getBoolean("rain", false)) UpdateSource.RAIN else UpdateSource.GITHUB
        check(preferred, automatic = true)
    }

    fun check(source: UpdateSource = state.value.source, automatic: Boolean = false, retry: Boolean = true) {
        if (active != null) return
        if (!automatic) prefs.edit { putBoolean("rain", source == UpdateSource.RAIN) }
        val start = UpdateState(source)
        runRequest(start, source.manifest, finished = { result ->
            if (automatic && result.release != null && result.release.code > BuildConfig.VERSION_CODE) {
                startupPrompt.value = true
            } else if (automatic && retry && (result.error != null || (result.release?.code ?: 0) < BuildConfig.VERSION_CODE)) {
                check(UpdateSource.entries.first { it != source }, automatic = true, retry = false)
            }
        }) { call ->
            val release = call.execute().use { response ->
                if (!response.isSuccessful) throw Failure("暂时无法获取版本信息，请切换下载源或稍后重试")
                val body = response.peekBody(65537).bytes()
                if (body.size > 65536) throw Failure("版本信息过大")
                val json = JSONObject(body.toString(Charsets.UTF_8))
                val abi = Build.SUPPORTED_ABIS.firstOrNull()
                    ?.takeIf { json.optJSONObject("variants")?.has(it) == true }
                val artifact = if (abi == null) json else json.getJSONObject("variants").getJSONObject(abi)
                Release(json.getString("versionName"), json.getLong("versionCode"), artifact.getLong("size"),
                    artifact.getString("sha256"), json.optString("notes"), abi).also {
                    if (!it.version.matches(Regex("""[0-9]{1,5}\.[0-9]{1,5}\.[0-9]{1,5}""")) ||
                        it.code < 1 || it.size !in 1L..200_000_000L || !it.sha256.matches(Regex("[a-f0-9]{64}")))
                        throw Failure("版本信息格式错误")
                }
            }
            val file = File(folder, "${release.sha256}.apk")
            folder.listFiles()?.filter { it != file || release.code <= BuildConfig.VERSION_CODE }?.forEach { it.delete() }
            val ready = file.takeIf { it.isFile && it.length() == release.size && release.code > BuildConfig.VERSION_CODE }
            if (ready != null) {
                try {
                    verify(ready, release)
                } catch (_: Exception) {
                    ready.delete()
                    return@runRequest start.copy(release = release, error = "缓存安装包校验失败，请重新下载")
                }
            }
            start.copy(release = release, ready = ready)
        }
    }

    fun download() {
        val start = state.value.copy(error = null, received = 0, ready = null)
        val release = start.release ?: return
        if (active != null || release.code <= BuildConfig.VERSION_CODE) return
        runRequest(start, start.source.apk(release.version, release.abi)) { call ->
            folder.mkdirs()
            val temp = File(folder, "download.part.apk")
            val dest = File(folder, "${release.sha256}.apk")
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw Failure("下载失败，请切换下载源或重试")
                    val input = response.body?.byteStream() ?: throw Failure("安装包为空")
                    val buffer = ByteArray(65536)
                    var count = 0L
                    var last = 0L
                    temp.outputStream().buffered().use { out ->
                        while (true) {
                            val n = input.read(buffer)
                            if (n == -1) break
                            count += n
                            if (count > release.size) throw Failure("安装包大小不符")
                            out.write(buffer, 0, n)
                            if (count - last >= 128 * 1024 || count == release.size) {
                                state.value = start.copy(busy = true, received = count)
                                last = count
                            }
                        }
                    }
                }
                verify(temp, release)
                if (!temp.renameTo(dest)) throw Failure("无法保存安装包，请检查存储空间")
                start.copy(ready = dest)
            } finally {
                temp.delete()
            }
        }
    }

    private fun runRequest(start: UpdateState, url: String, finished: (UpdateState) -> Unit = {}, work: (Call) -> UpdateState) {
        val call = client.newCall(Request.Builder().url(url).header("Cache-Control", "no-cache").build())
        active = call
        state.value = start.copy(busy = true)
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { work(call) }
                state.value = if (call.isCanceled()) start else result
            } catch (e: Exception) {
                state.value = when {
                    call.isCanceled() -> start
                    e is Failure -> start.copy(error = e.message)
                    e is org.json.JSONException -> start.copy(error = "更新清单无效，请切换下载源")
                    else -> start.copy(error = "无法完成请求，请检查网络和存储空间，或切换下载源")
                }
            } finally {
                active = null
            }
            if (!call.isCanceled()) finished(state.value)
        }
    }

    suspend fun verifiedFile(): File? {
        val current = state.value
        val file = current.ready ?: return null
        val release = current.release ?: return null
        return try {
            withContext(Dispatchers.IO) { verify(file, release) }
            file.takeIf { state.value == current }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            state.compareAndSet(current, current.copy(ready = null, error = "安装包校验失败，请重新下载"))
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun verify(file: File, release: Release) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                digest.update(buf, 0, n)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (file.length() != release.size || hash != release.sha256) throw Failure("安装包不完整或内容不符，请重新下载")
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        fun signers(info: PackageInfo) = if (Build.VERSION.SDK_INT >= 28)
            info.signingInfo?.apkContentsSigners.orEmpty().toSet() else info.signatures.orEmpty().toSet()
        val installed = pm.getPackageInfo(context.packageName, flags)
        val apk = pm.getPackageArchiveInfo(file.path, flags) ?: throw Failure("无法识别安装包")
        val trusted = signers(installed)
        if (apk.packageName != context.packageName || apk.versionName != release.version ||
            PackageInfoCompat.getLongVersionCode(apk) != release.code ||
            release.code <= PackageInfoCompat.getLongVersionCode(installed) ||
            trusted.isEmpty() || signers(apk) != trusted) throw Failure("包名、版本或签名不匹配，已阻止安装")
    }
}
