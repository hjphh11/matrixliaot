package ink.qingwu.changting.data

import kotlinx.serialization.json.*
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer

private val extensions = listOf(StrikethroughExtension.create(), TablesExtension.create())
private val parser = Parser.builder().extensions(extensions).build()
private val renderer = HtmlRenderer.builder().extensions(extensions).escapeHtml(true).sanitizeUrls(true)
    .softbreak("<br>").build()

internal fun markdownHtml(text: String): String? {
    if (text.length > 65536 || text.none { it in "*_~`#>[-|\n" }) return null
    return renderer.render(parser.parse(text))
}

internal fun plainPreview(text: String): String {
    val sample = text.take(512)
    return (markdownHtml(sample)?.let { org.jsoup.Jsoup.parseBodyFragment(it).text() } ?: sample)
        .replace("\n", " ").trim().take(60)
}

internal fun JsonObjectBuilder.putMarkdown(text: String) {
    markdownHtml(text)?.let {
        put("format", "org.matrix.custom.html")
        put("formatted_body", it)
    }
}

internal fun JsonObject.richBody() = str("formatted_body")?.takeIf {
    it.length <= 131072 && (str("format") == "org.matrix.custom.html" ||
        (str("format") == null && it.contains("<img", ignoreCase = true)))
}

internal fun JsonObject.mentions(user: String) =
    obj("m.mentions")?.arr("user_ids")?.any { it.strOrNull() == user } == true
