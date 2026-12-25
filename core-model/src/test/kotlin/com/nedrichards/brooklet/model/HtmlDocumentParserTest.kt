package com.nedrichards.brooklet.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlDocumentParserTest {
    @Test fun `preserves language hints and whitespace in code blocks`() {
        val blocks = HtmlDocumentParser.parse(
            "<pre class='language-java'><code class='source language-kotlin'>fun main() {\n    println(&quot;Hi&quot;)\n}</code></pre>" +
                "<pre class='language-c++'><code>int x;</code></pre>" +
                "<pre><code class='language-'>plain</code></pre>",
        )

        assertEquals(
            listOf(
                DocumentBlock.Code("fun main() {\n    println(\"Hi\")\n}", "kotlin"),
                DocumentBlock.Code("int x;", "c++"),
                DocumentBlock.Code("plain"),
            ),
            blocks,
        )
    }

    @Test fun `parses useful blocks and decodes text`() {
        val blocks = HtmlDocumentParser.parse("<h2>News &amp; notes</h2><p>Hello <b>Brooklet</b>.</p><img src=\"https://e/x.jpg\" alt=\"A view\">")
        assertEquals(DocumentBlock.Heading(2, "News & notes"), blocks[0])
        assertEquals(DocumentBlock.Paragraph("Hello Brooklet .", "Hello <b>Brooklet</b>."), blocks[1])
        assertTrue(blocks[2] is DocumentBlock.Image)
    }

    @Test fun `decodes decimal and hexadecimal numeric entities without double decoding`() {
        val blocks = HtmlDocumentParser.parse("<p>Phoronix &#34;Sched&#x5f;ext&#34; &amp;#34; &#x1F680;</p>")

        assertEquals(DocumentBlock.Paragraph("Phoronix \"Sched_ext\" &#34; 🚀"), blocks.single())
    }

    @Test fun `keeps an image nested inside a paragraph`() {
        val blocks = HtmlDocumentParser.parse("<p>Before <img src='/photo.jpg' alt='A view'> after</p>")

        assertEquals(DocumentBlock.Paragraph("Before after"), blocks[0])
        assertEquals(DocumentBlock.Image("/photo.jpg", "A view"), blocks[1])
    }

    @Test fun `uses lazy image source when src is absent`() {
        val blocks = HtmlDocumentParser.parse("<img data-src=\"https://example.com/lazy.jpg\" alt=\"Lazy\">")

        assertEquals(DocumentBlock.Image("https://example.com/lazy.jpg", "Lazy"), blocks.single())
    }

    @Test fun `accepts common unquoted attributes and apostrophe entities`() {
        val blocks = HtmlDocumentParser.parse("<p><a href=https://example.com/story>Today&apos;s story</a></p><img src=https://example.com/photo.jpg alt=Photo>")

        assertEquals("Today's story", (blocks[0] as DocumentBlock.Paragraph).text)
        assertEquals(listOf(DocumentLink("Today's story", "https://example.com/story")), (blocks[0] as DocumentBlock.Paragraph).links)
        assertEquals(DocumentBlock.Image("https://example.com/photo.jpg", "Photo"), blocks[1])
    }

    @Test fun `keeps unwrapped feed text alongside an image`() {
        val blocks = HtmlDocumentParser.parse("<a href=\"https://example.com/article\"><img src=\"https://example.com/article.jpg\"></a><br>Wine 11.16 is out with VA-API decoding and better ARM64 support.")

        assertEquals(DocumentBlock.Image("https://example.com/article.jpg", null), blocks[0])
        assertEquals(DocumentBlock.Paragraph("Wine 11.16 is out with VA-API decoding and better ARM64 support."), blocks[1])
    }

    @Test fun `keeps links in Phoronix style unwrapped prose`() {
        val blocks = HtmlDocumentParser.parse(
            """<div class="content">
                Intro without a link.<br><br>
                Among the changes, the <a href="https://example.com/driver">LED driver</a> was merged and it powers <a href="/review/mini-pc">a Linux mini PC</a>.
                <br><p align="center"><img src="https://example.com/mini-pc.jpg" alt="Mini PC"></p><br>
                More details are in <a href="https://example.com/pull">this pull</a>.
                </div>""".trimIndent(),
        )

        assertEquals(DocumentBlock.Paragraph("Intro without a link."), blocks[0])
        assertEquals(
            "Among the changes, the LED driver was merged and it powers a Linux mini PC .",
            (blocks[1] as DocumentBlock.Paragraph).text,
        )
        assertTrue((blocks[1] as DocumentBlock.Paragraph).html!!.contains("<a href=\"https://example.com/driver\">LED driver</a>"))
        assertTrue((blocks[1] as DocumentBlock.Paragraph).html!!.contains("<a href=\"/review/mini-pc\">a Linux mini PC</a>"))
        assertEquals(DocumentBlock.Image("https://example.com/mini-pc.jpg", "Mini PC"), blocks[2])
        assertEquals("More details are in this pull .", (blocks[3] as DocumentBlock.Paragraph).text)
        assertTrue((blocks[3] as DocumentBlock.Paragraph).html!!.contains("<a href=\"https://example.com/pull\">this pull</a>"))
    }

    @Test fun `keeps inline markup plus ordered lists captions and tables`() {
        val blocks = HtmlDocumentParser.parse("<ol><li>One</li><li><a href='https://example.com'>Two</a></li></ol><figure><img src='x'><figcaption>A <em>caption</em></figcaption></figure><table><tr><th>Version</th><th>Status</th></tr><tr><td>1</td><td>Ready</td></tr></table>")

        assertEquals(DocumentBlock.ListItem("One", ordered = true, ordinal = 1), blocks[0])
        assertEquals(
            DocumentBlock.ListItem(
                "Two",
                ordered = true,
                html = "<a href=\"https://example.com\">Two</a>",
                links = listOf(DocumentLink("Two", "https://example.com")),
                ordinal = 2,
            ),
            blocks[1],
        )
        assertEquals(DocumentBlock.Caption("A caption", "A <em>caption</em>"), blocks[3])
        assertEquals(listOf(listOf("Version", "Status"), listOf("1", "Ready")), (blocks[4] as DocumentBlock.Table).rows)
    }

    @Test fun `preserves ordered list numbering including start and item values`() {
        val blocks = HtmlDocumentParser.parse(
            "<ol start='3'><li>Three</li><li value='7'>Seven</li><li>Eight</li></ol><ul><li>Bullet</li></ul><ol><li>One again</li></ol>",
        )

        assertEquals(DocumentBlock.ListItem("Three", ordered = true, ordinal = 3), blocks[0])
        assertEquals(DocumentBlock.ListItem("Seven", ordered = true, ordinal = 7), blocks[1])
        assertEquals(DocumentBlock.ListItem("Eight", ordered = true, ordinal = 8), blocks[2])
        assertEquals(DocumentBlock.ListItem("Bullet", ordered = false), blocks[3])
        assertEquals(DocumentBlock.ListItem("One again", ordered = true, ordinal = 1), blocks[4])
    }
}
