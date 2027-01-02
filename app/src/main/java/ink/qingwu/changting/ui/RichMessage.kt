package ink.qingwu.changting.ui

import androidx.compose.material3.Text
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
internal fun RichMessage(body: String, html: String?) {
    val text by produceState(AnnotatedString(body), body, html) {
        value = withContext(Dispatchers.Default) { styledMessage(body, html) }
    }
    Text(text, fontSize = 16.sp, lineHeight = 23.sp)
}

// Read only text and supported formatting. No WebView, remote resources or arbitrary intent URLs.
internal fun styledMessage(body: String, html: String?): AnnotatedString {
    val source = html ?: markdownHtml(body) ?: return AnnotatedString(body)
    val root = Jsoup.parseBodyFragment(source).body()
    root.select("mx-reply, script, style, iframe, object, svg").remove()
    val result = buildAnnotatedString {
        var newline = true
        fun write(s: String) {
            if (s.isEmpty()) return
            append(s)
            newline = s.endsWith('\n')
        }
        fun line() { if (!newline) write("\n") }
        fun render(n: Node, depth: Int) {
            if (depth > 64) return
            if (n is TextNode) {
                write(n.wholeText)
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
                "img" -> write(n.attr("alt"))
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
            if (url != null) pushLink(LinkAnnotation.Url(url))
            n.childNodes().forEach { render(it, depth + 1) }
            if (url != null) pop()
            if (style != null) pop()
            if (block) line()
        }
        root.childNodes().forEach { render(it, 0) }
    }
    return if (result.isBlank()) AnnotatedString(body) else result.subSequence(0, result.text.trimEnd().length)
}
