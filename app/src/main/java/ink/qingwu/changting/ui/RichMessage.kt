package ink.qingwu.changting.ui

import androidx.compose.material3.Text
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import ink.qingwu.changting.R
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import ink.qingwu.changting.data.markdownHtml
import kotlinx.coroutines.*
import org.jsoup.Jsoup
import org.jsoup.nodes.*

@Composable
internal fun RichMessage(body: String, html: String?, room: String? = null, linkColor: Color = Color.Unspecified) {
    val repo = LocalRepo.current
    val parsed by produceState(AnnotatedString(body) to emptyMap<String, String>(), body, html, room, linkColor) {
        value = withContext(Dispatchers.Default) {
            val sources = mutableMapOf<String, String>()
            val aliases = if (room != null && shortcode.containsMatchIn(body)) repo.emojiAliases(room) else emptyMap()
            styledMessage(body, html, sources, aliases, linkColor) to sources
        }
    }
    var unavailable by remember(parsed) { mutableStateOf(emptySet<String>()) }
    val inline = remember(parsed, repo, unavailable) {
        parsed.second.filterKeys { it !in unavailable }.mapValues { (id, source) ->
            InlineTextContent(Placeholder(1.35.em, 1.35.em, PlaceholderVerticalAlign.TextCenter)) { alt ->
                val data by produceState<ByteArray?>(null, source) {
                    if (source.isNotEmpty()) {
                        value = try { repo.attachmentBytes(source) } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { null }
                        if (value == null && alt != ":qq_caigou:") unavailable = unavailable + id
                    }
                }
                var failed by remember(source) { mutableStateOf(false) }
                if (data != null && !failed) coil.compose.AsyncImage(data, alt, Modifier.fillMaxSize(),
                    onError = { failed = true; if (alt != ":qq_caigou:") unavailable = unavailable + id })
                else if (alt == ":qq_caigou:") Image(painterResource(R.drawable.qq_caigou), alt, Modifier.fillMaxSize())
                else Text(if (alt.length <= 2) alt else "□", fontSize = 14.sp)
            }
        }
    }
    Text(parsed.first, inlineContent = inline, fontSize = 16.sp, lineHeight = 24.sp)
}

private val shortcode = Regex(":[a-zA-Z0-9_+-]{1,64}:")
private val matrixImage = Regex("""mxc://[A-Za-z0-9.\[\]:-]+/[A-Za-z0-9_-]{1,255}""")

internal fun styledMessage(body: String, html: String?, sources: MutableMap<String, String>? = null,
                           roomAliases: Map<String, String> = emptyMap(), linkColor: Color = Color.Unspecified): AnnotatedString {
    val linkStyles = if (linkColor == Color.Unspecified) null else TextLinkStyles(style = SpanStyle(color = linkColor))
    val source = html ?: markdownHtml(body) ?: if (sources != null && shortcode.containsMatchIn(body))
        org.jsoup.nodes.Entities.escape(body) else return AnnotatedString(body)
    val root = Jsoup.parseBodyFragment(source).body()
    root.select("mx-reply, script, style, iframe, object, svg").remove()
    val aliases = root.select("img[src]").mapNotNull { image ->
        val name = image.attr("alt").ifBlank { image.attr("title") }
        val uri = image.attr("src")
        if (shortcode.matches(name) && matrixImage.matches(uri)) name to uri else null
    }.toMap()
    val result = buildAnnotatedString {
        var newline = true
        fun write(s: String) {
            if (s.isEmpty()) return
            append(s)
            newline = s.endsWith('\n')
        }
        fun emoji(alt: String, uri: String?) {
            if (sources == null || sources.size >= 64 || (uri == null && alt != ":qq_caigou:")) {
                write(alt)
                return
            }
            val id = "emoji-" + sources.size
            sources[id] = uri.orEmpty()
            appendInlineContent(id, alt.ifBlank { "图片" })
            newline = false
        }
        fun line() { if (!newline) write("\n") }
        fun render(n: Node, depth: Int) {
            if (depth > 64) return
            if (n is TextNode) {
                val raw = n.wholeText
                var start = 0
                if (sources != null && n.parent()?.nodeName() !in setOf("pre", "code")) {
                    shortcode.findAll(raw).forEach { match ->
                        write(raw.substring(start, match.range.first))
                        emoji(match.value, aliases[match.value] ?: roomAliases[match.value]?.takeIf(matrixImage::matches))
                        start = match.range.last + 1
                    }
                }
                write(raw.substring(start))
                return
            }
            if (n !is Element) return
            val tag = n.normalName()
            val block = tag in setOf("p", "div", "pre", "blockquote", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6")
            if (block) line()
            when (tag) {
                "br" -> write("\n")
                "hr" -> { line(); write("────\n") }
                "li" -> write(if (n.parent()?.normalName() == "ol") "${n.elementSiblingIndex()+1}. " else "• ")
                "blockquote" -> write("▎")
                "img" -> emoji(n.attr("alt").ifBlank { n.attr("title") }, n.attr("src").takeIf(matrixImage::matches))
                "th", "td" -> if (n.elementSiblingIndex() > 0) write("  │  ")
            }
            val style = when (tag) {
                "strong", "b", "th" -> SpanStyle(fontWeight = FontWeight.Bold)
                "em", "i", "blockquote" -> SpanStyle(fontStyle = FontStyle.Italic)
                "u", "a" -> SpanStyle(textDecoration = TextDecoration.Underline)
                "del", "s", "strike" -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                "code", "pre" -> SpanStyle(fontFamily = FontFamily.Monospace, background = Color.Gray.copy(alpha = .18f))
                "h1", "h2", "h3", "h4", "h5", "h6" -> SpanStyle(fontSize = (23 - tag.last().digitToInt()).sp, fontWeight = FontWeight.Bold)
                else -> null
            }
            val url = n.attr("href").takeIf { tag == "a" && (it.startsWith("https://") || it.startsWith("http://")) }
            if (style != null) pushStyle(style)
            if (url != null) pushLink(LinkAnnotation.Url(url, linkStyles))
            n.childNodes().forEach { render(it, depth + 1) }
            if (url != null) pop()
            if (style != null) pop()
            if (block) line()
        }
        root.childNodes().forEach { render(it, 0) }
    }
    return if (result.isBlank()) AnnotatedString(body) else result.subSequence(0, result.text.trimEnd().length)
}
