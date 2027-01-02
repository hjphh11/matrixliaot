package ink.qingwu.changting.data

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

internal data class Story(
    val title: String, val url: String, val published: Long, val excerpt: String, val cover: String?
)
internal data class Subscription(val name: String, val stories: List<Story>)

internal fun webAddress(raw: String, base: HttpUrl? = null): HttpUrl? {
    val value = raw.trim()
    if (value.isEmpty() || value.length > 4096 || value.any { it.isISOControl() || it == '\\' }) return null
    val url = if (base == null) value.toHttpUrlOrNull() else base.resolve(value)
    return url?.takeIf { it.username.isEmpty() && it.password.isEmpty() && it.port != 0 }
        ?.newBuilder()?.fragment(null)?.build()
}

private val feedClient = OkHttpClient.Builder()
    .callTimeout(15, TimeUnit.SECONDS)
    .followRedirects(false)
    .build()

// Only an explicitly entered host may resolve to a local network address.
private fun restrictedDns(allowed: Set<String>) = object : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = Dns.SYSTEM.lookup(hostname)
        if (hostname in allowed) return addresses
        return addresses.filterNot {
            it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress ||
                it.isSiteLocalAddress || it.isMulticastAddress ||
                (it.address.size == 16 && (it.address[0].toInt() and 0xfe) == 0xfc)
        }.ifEmpty { throw UnknownHostException() }
    }
}

internal fun coverClient(sources: List<String>) = feedClient.newBuilder()
    .dns(restrictedDns(sources.mapNotNull { webAddress(it)?.host }.toSet()))
    .followRedirects(true)
    .followSslRedirects(false)
    .addNetworkInterceptor { chain ->
        if (webAddress(chain.request().url.toString()) == null) throw IOException()
        chain.proceed(chain.request())
    }
    .addInterceptor { chain ->
        val response = chain.proceed(chain.request())
        try {
            val body = response.body ?: throw IOException()
            val type = body.contentType()
            if (!response.isSuccessful || (type != null && type.type != "image" && type.subtype != "octet-stream") ||
                body.source().request(6L * 1024 * 1024 + 1)) throw IOException()
            response
        } catch (e: Exception) {
            response.close()
            throw e
        }
    }.build()

// Never pass Matrix credentials or cookies to subscriptions. Check each redirect independently.
internal suspend fun readSubscription(address: String): Subscription = withContext(Dispatchers.IO) {
    var url = requireNotNull(webAddress(address))
    val client = feedClient.newBuilder().dns(restrictedDns(setOf(url.host))).build()
    repeat(5) {
        val request = Request.Builder().url(url).build()
        client.newCall(request).execute().use { response ->
            if (response.isRedirect) {
                val next = requireNotNull(webAddress(response.header("Location").orEmpty(), url))
                require(!url.isHttps || next.isHttps)
                url = next
            } else {
                if (!response.isSuccessful) throw IOException()
                val source = requireNotNull(response.body).source()
                require(!source.request(3L * 1024 * 1024 + 1))
                return@withContext parseSubscription(source.readByteArray(), url)
            }
        }
    }
    throw IOException()
}

private fun timestamp(value: String): Long {
    return runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
        ?: runCatching { ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrDefault(0)
}

private class Entry(val base: HttpUrl) {
    var title = ""
    var link: HttpUrl? = null
    var guid: HttpUrl? = null
    var date = 0L
    var summary = ""
    var cover: HttpUrl? = null
    var inline: HttpUrl? = null
    var imagePath = ""

    fun body(html: String) {
        val doc = Jsoup.parseBodyFragment(html.take(65536))
        if (summary.isBlank()) summary = doc.text().take(180)
        if (imagePath.isBlank()) {
            imagePath = doc.select("img").asSequence().flatMap { sequenceOf(it.attr("data-src"), it.attr("src")) }
                .firstOrNull { webAddress(it, base) != null }.orEmpty()
        }
    }

    fun story(): Story? {
        val article = link ?: guid ?: return null
        if (title.isBlank() && summary.isBlank()) return null
        val image = cover ?: inline ?: webAddress(imagePath, article)
        return Story(title.ifBlank { summary.take(60) }, article.toString(), date, summary, image?.toString())
    }
}

internal fun parseSubscription(bytes: ByteArray, url: HttpUrl): Subscription {
    val xml = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        setInput(bytes.inputStream(), null)
    }
    fun attr(name: String) = xml.getAttributeValue(null, name).orEmpty()
    val bases = mutableListOf(url)
    val stories = mutableListOf<Story>()
    var name = ""
    var root = ""
    var channel = false
    var entry: Entry? = null
    var entryDepth = 0
    val field = StringBuilder()
    var nodes = 0
    while (true) {
        val token = xml.nextToken()
        if (token == XmlPullParser.END_DOCUMENT) break
        require(++nodes <= 150000 && xml.depth <= 48)
        when (token) {
            XmlPullParser.DOCDECL -> error("DTD")
            XmlPullParser.START_TAG -> {
                val tag = xml.name.lowercase()
                val base = webAddress(xml.getAttributeValue("http://www.w3.org/XML/1998/namespace", "base").orEmpty(), bases.last()) ?: bases.last()
                bases.add(base)
                if (xml.depth == 1) {
                    root = tag
                    require(tag in setOf("rss", "rdf", "feed"))
                }
                if (xml.depth == 2 && tag == "channel") channel = true
                if ((tag == "item" && root != "feed" && xml.depth in 2..3) ||
                    (tag == "entry" && root == "feed" && xml.depth == 2)) {
                    entry = Entry(base)
                    entryDepth = xml.depth
                }
                if (entry == null || xml.depth == entryDepth + 1) field.clear()
                entry?.let { item ->
                    val type = attr("type").lowercase()
                    val media = webAddress(attr("url"), base)
                    when {
                        tag == "link" && xml.depth == entryDepth + 1 && attr("rel") in listOf("", "alternate") ->
                            item.link = item.link ?: webAddress(attr("href"), base)
                        tag == "link" && attr("rel") == "enclosure" && type.startsWith("image/") ->
                            item.cover = item.cover ?: webAddress(attr("href"), base)
                        tag == "thumbnail" || (tag in listOf("enclosure", "content") &&
                            (type.startsWith("image/") || attr("medium") == "image" ||
                                (type.isBlank() && attr("medium").isBlank()))) -> item.cover = item.cover ?: media
                        tag == "img" -> item.inline = item.inline ?: webAddress(attr("src"), base)
                    }
                }
            }
            XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF ->
                if (field.length < 65536) field.append(xml.text.orEmpty().take(65536 - field.length))
            XmlPullParser.END_TAG -> {
                val tag = xml.name.lowercase()
                val base = bases.removeAt(bases.lastIndex)
                val item = entry
                if (item == null && tag == "title" && xml.depth == (if (root == "feed") 2 else 3)) {
                    name = field.toString().trim().take(80)
                } else if (item != null && xml.depth == entryDepth) {
                    item.story()?.let(stories::add)
                    entry = null
                    if (stories.size >= 100) break
                } else if (item != null && xml.depth == entryDepth + 1) {
                    val text = field.toString().trim()
                    when (tag) {
                        "title" -> item.title = Jsoup.parseBodyFragment(text.take(1024)).text().take(240)
                        "link" -> item.link = item.link ?: webAddress(text, base)
                        "guid" -> item.guid = webAddress(text)
                        "published", "pubdate", "date" -> item.date = timestamp(text)
                        "updated" -> if (item.date == 0L) item.date = timestamp(text)
                        "description", "summary", "encoded", "content" -> if (text.isNotBlank()) item.body(text)
                    }
                }
            }
        }
    }
    require(root == "feed" || channel)
    return Subscription(name.ifBlank { url.host }, stories)
}
