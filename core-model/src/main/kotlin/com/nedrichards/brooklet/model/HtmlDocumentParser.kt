package com.nedrichards.brooklet.model

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** Parses retained article HTML without fetching resources or executing source content. */
object HtmlDocumentParser {
    private val ignored = setOf("script", "style", "noscript", "template")
    private val tableTags = setOf("tbody", "thead", "tfoot", "tr", "td", "th")
    private val mediaTags = setOf("iframe", "audio", "video")
    private val languageName = Regex("[A-Za-z0-9_+#.-]+")
    private val heading = Regex("h[1-6]")
    private val whitespace = Regex("[\\s\\u00a0]+")
    private val containers = setOf("div", "article", "section", "main", "body", "html", "figure", "header", "footer")
    private val richTags = setOf("a", "strong", "b", "em", "i", "code", "br", "sup", "sub", "s", "del")

    private val richSelector = richTags.joinToString(",")
    private val inlineFormatting = org.jsoup.safety.Safelist.none()
        .addTags("strong", "b", "em", "i", "br", "sup", "sub", "strike", "tt", "a")
        .addAttributes("a", "href")
        .addProtocols("a", "href", "http", "https")

    fun inlineHtml(html: String, articleUrl: String?): String {
        val document = Jsoup.parseBodyFragment(html)
        document.select("script,style,noscript,template").remove()
        document.select("s,del").tagName("strike")
        document.select("code").tagName("tt")
        document.select("a[href]").forEach { anchor ->
            val link = webUrl(anchor.attr("href"), articleUrl)
            if (link == null) anchor.removeAttr("href") else anchor.attr("href", link)
        }
        val clean = org.jsoup.safety.Cleaner(inlineFormatting).clean(document)
        clean.outputSettings().prettyPrint(false)
        return clean.body().html()
    }

    fun parse(html: String): List<DocumentBlock> {
        val document = Jsoup.parseBodyFragment(html)
        document.outputSettings().prettyPrint(false)
        document.select(ignored.joinToString(",")).remove()
        return buildList { walk(document.body().childNodes(), this) }
    }

    private fun walk(nodes: List<Node>, out: MutableList<DocumentBlock>, quote: Boolean = false, depth: Int = 0) {
        val loose = mutableListOf<Node>()
        fun flush() {
            if (loose.isNotEmpty()) {
                paragraph(loose, quote)?.let(out::add)
                assets(loose, out)
                loose.clear()
            }
        }
        for (node in nodes) {
            if (node !is Element) { if (node is TextNode) loose.add(node); continue }
            val tag = node.normalName()
            when {
                tag in ignored -> Unit
                tag == "br" -> flush()
                tag in containers -> { flush(); walk(node.childNodes(), out, quote, depth) }
                tag == "blockquote" -> { flush(); walk(node.childNodes(), out, true, depth) }
                tag == "ol" || tag == "ul" -> { flush(); list(node, out, depth) }
                tag == "table" -> {
                    flush()
                    if (node.select("table").any { it !== node }) walk(node.childNodes(), out, quote, depth)
                    else { table(node, out); assets(node.childNodes(), out) }
                }
                tag in tableTags -> { flush(); walk(node.childNodes(), out, quote, depth) }
                tag == "img" -> { flush(); image(node)?.let(out::add) }
                tag in mediaTags -> { flush(); media(node)?.let(out::add) }
                tag == "pre" -> {
                    flush()
                    val language = node.selectFirst("code")?.let(::codeLanguage) ?: codeLanguage(node)
                    out += DocumentBlock.Code(node.wholeText(), language)
                }
                heading.matches(tag) -> {
                    flush(); val text = text(node.childNodes())
                    if (text.isNotBlank()) out += DocumentBlock.Heading(tag.drop(1).toInt(), text, rich(node.childNodes()), links(node.childNodes()))
                    assets(node.childNodes(), out)
                }
                tag == "figcaption" -> {
                    flush(); val text = text(node.childNodes())
                    if (text.isNotBlank()) out += DocumentBlock.Caption(text, rich(node.childNodes()), links(node.childNodes()))
                    assets(node.childNodes(), out)
                }
                tag == "p" -> { flush(); paragraph(node.childNodes(), quote)?.let(out::add); assets(node.childNodes(), out) }
                else -> loose.add(node)
            }
        }
        flush()
    }

    private fun codeLanguage(element: Element): String? = element.classNames().firstNotNullOfOrNull { name ->
        name.removePrefix("language-").takeIf { it != name && languageName.matches(it) }
    }

    private fun paragraph(nodes: List<Node>, quote: Boolean): DocumentBlock? {
        val text = text(nodes)
        if (text.isBlank()) return null
        return if (quote) DocumentBlock.Quote(text, rich(nodes), links(nodes))
        else DocumentBlock.Paragraph(text, rich(nodes), links(nodes))
    }

    private fun text(nodes: List<Node>): String = buildString {
        appendText(nodes)
    }.replace(whitespace, " ").trim()

    private fun StringBuilder.appendText(nodes: List<Node>) {
        for (node in nodes) {
            when (node) {
                is TextNode -> append(node.wholeText)
                is Element -> {
                    val tag = node.normalName()
                    if (tag in ignored || tag == "img" || tag in mediaTags) continue
                    append(' ')
                    appendText(node.childNodes())
                    append(' ')
                }
            }
        }
    }

    private fun rich(nodes: List<Node>): String? {
        if (nodes.none { it is Element && (it.normalName() in richTags || it.selectFirst(richSelector) != null) }) return null
        return nodes.joinToString("") { it.outerHtml() }
    }

    private fun links(nodes: List<Node>): List<DocumentLink> = nodes.flatMap { node ->
        if (node is Element) node.select("a[href]").map { DocumentLink(it.text(), it.attr("href")) } else emptyList()
    }

    private fun assets(nodes: List<Node>, out: MutableList<DocumentBlock>) {
        nodes.filterIsInstance<Element>().forEach { node ->
            node.select("img,iframe,audio,video").forEach { asset ->
                if (asset.normalName() == "img") image(asset)?.let(out::add) else media(asset)?.let(out::add)
            }
        }
    }

    private fun image(element: Element): DocumentBlock.Image? {
        val source = sequenceOf("src", "data-src", "data-original").map { element.attr(it) }.firstOrNull { it.isNotBlank() } ?: return null
        return DocumentBlock.Image(source, element.attr("alt").takeIf { element.hasAttr("alt") })
    }

    private fun media(element: Element): DocumentBlock.Paragraph? {
        val source = element.attr("src").ifBlank { element.select("source[src]").firstOrNull()?.attr("src").orEmpty() }
        if (source.isBlank()) return null
        val label = when (element.normalName()) { "audio" -> "Listen to audio"; "video" -> "Open video"; else -> "Open embedded content" }
        val anchor = Element("a").attr("href", source).text(label)
        return DocumentBlock.Paragraph(label, anchor.outerHtml(), listOf(DocumentLink(label, source)))
    }

    private fun list(element: Element, out: MutableList<DocumentBlock>, depth: Int) {
        val ordered = element.normalName() == "ol"
        var ordinal = element.attr("start").toIntOrNull() ?: 1
        element.children().filter { it.normalName() == "li" }.forEach { item ->
            ordinal = item.attr("value").toIntOrNull() ?: ordinal
            // Flush parent prose before each nested list, preserving source order.
            val run = mutableListOf<Node>()
            var first = true
            fun flush() {
                val text = text(run)
                if (text.isNotBlank()) {
                    if (first) out += DocumentBlock.ListItem(text, ordered, rich(run), links(run), if (ordered) ordinal else null, depth)
                    else out += DocumentBlock.Paragraph(text, rich(run), links(run))
                    first = false
                }
                assets(run, out); run.clear()
            }
            item.childNodes().forEach { child ->
                if (child is Element && child.normalName() in setOf("ol", "ul")) { flush(); list(child, out, depth + 1) }
                else run.add(child)
            }
            flush(); ordinal++
        }
    }

    private fun table(element: Element, out: MutableList<DocumentBlock>) {
        val rows = element.select("tr")
        // The phone grid measures every cell at once. Keep oversized tables
        // readable as lazy rows instead of allocating a grid for their spans.
        fun plainRows() {
            rows.forEach { row ->
                val line = row.children().joinToString(" | ") { text(it.childNodes()) }
                if (line.isNotBlank()) out += DocumentBlock.Paragraph(line)
            }
        }
        if (rows.size > 100) return plainRows()
        val occupiedUntil = IntArray(32)
        val cells = mutableListOf<TableCell>()
        val plain = mutableListOf<List<String>>()
        var groupEnd = 0
        rows.forEachIndexed { rowIndex, row ->
            if (rowIndex == groupEnd) {
                do { groupEnd++ } while (groupEnd < rows.size && rows[groupEnd].parent() === row.parent())
            }
            var column = 0
            val rowText = mutableListOf<String>()
            for (cell in row.children()) {
                if (cell.normalName() != "td" && cell.normalName() != "th") continue
                val columnSpan = (cell.attr("colspan").toIntOrNull() ?: 1).coerceIn(1, 100)
                while (column + columnSpan <= occupiedUntil.size &&
                    (column until column + columnSpan).any { occupiedUntil[it] > rowIndex }) column++
                if (column + columnSpan > occupiedUntil.size || cells.size >= 512) return plainRows()
                val requested = cell.attr("rowspan").toIntOrNull() ?: 1
                val remaining = groupEnd - rowIndex
                val rowSpan = if (requested == 0) remaining else requested.coerceIn(1, remaining)
                val text = text(cell.childNodes())
                cells += TableCell(rowIndex, column, text, rich(cell.childNodes()), cell.normalName() == "th", rowSpan, columnSpan)
                rowText += text
                for (c in column until column + columnSpan) occupiedUntil[c] = rowIndex + rowSpan
                column += columnSpan
            }
            plain += rowText
        }
        if (cells.isNotEmpty()) out += DocumentBlock.Table(plain, cells)
    }
}
