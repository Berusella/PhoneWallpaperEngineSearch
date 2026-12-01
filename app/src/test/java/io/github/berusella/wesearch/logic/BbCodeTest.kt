package io.github.berusella.wesearch.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BbCodeTest {
    private fun parse(s: String) = BbCode.parse(s)
    private fun text(s: String) = BbCode.plainText(parse(s))
    private fun links(s: String) = BbCode.links(parse(s))

    /** Every link in the tree must be plain http(s) and pass the whitelist again. */
    private fun assertSafe(nodes: List<BbNode>) {
        for (u in BbCode.links(nodes)) {
            assertTrue("not http(s): $u", u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true))
            assertEquals(u, BbCode.safeUrl(u))
            assertFalse("quote in $u", u.contains('"') || u.contains('\'') || u.contains('<') || u.contains('>') || u.any { it.isWhitespace() })
        }
        assertFalse("nested links", BbCode.hasNestedLinks(nodes))
        assertTrue("too deep: ${BbCode.depth(nodes)}", BbCode.depth(nodes) <= BbCode.MAX_DEPTH + 2)
    }

    // ---- the whitelist -------------------------------------------------------------------

    @Test
    fun safeUrlAcceptsOnlyPlainHttp() {
        assertEquals("https://example.com/a?b=1", BbCode.safeUrl("https://example.com/a?b=1"))
        assertEquals("http://example.com", BbCode.safeUrl(" \"http://example.com\" "))
        assertEquals("HTTPS://EXAMPLE.COM", BbCode.safeUrl("HTTPS://EXAMPLE.COM"))
        for (bad in listOf(
            "javascript:alert(1)", "JavaScript:alert(1)", " javascript:alert(1)", "data:text/html;base64,PHNjcmlwdD4=",
            "//evil.com", "ftp://example.com", "file:///etc/passwd", "intent://scan/#Intent;scheme=zxing;end",
            "https://", "https://exa mple.com", "https://example.com/\"onmouseover=\"x", "https://e.com/<script>",
            "https://e.com/\u0000", "vbscript:msgbox(1)", "", "steam://openurl/https://x.com",
        )) {
            assertNull("accepted: $bad", BbCode.safeUrl(bad))
        }
    }

    // ---- hostile input -------------------------------------------------------------------

    @Test
    fun scriptTagsAreJustText() {
        val nodes = parse("<script>alert(1)</script><img src=x onerror=alert(1)>")
        assertEquals("<script>alert(1)</script><img src=x onerror=alert(1)>", BbCode.plainText(nodes))
        assertTrue(BbCode.links(nodes).isEmpty())
    }

    @Test
    fun javascriptUrlIsNoLink() {
        val nodes = parse("[url=javascript:alert(1)]x[/url]")
        assertEquals("x", BbCode.plainText(nodes))
        assertTrue(BbCode.links(nodes).isEmpty())
        assertTrue(links("[url]javascript:alert(1)[/url]").isEmpty())
        assertTrue(links("[url=\"javascript:alert(1)\"]x[/url]").isEmpty())
        assertTrue(links("[url= javascript:alert(1)]x[/url]").isEmpty())
    }

    @Test
    fun imgWithAttributeInjectionIsText() {
        val nodes = parse("[img]x\" onerror=\"alert(1)[/img]")
        assertTrue(BbCode.links(nodes).isEmpty())
        assertEquals("x\" onerror=\"alert(1)", BbCode.plainText(nodes))
        // Not a URL as a whole, so it stays text; the clean URL at its start may become a plain link.
        val withUrl = parse("[img]https://e.com/a.png\" onerror=\"alert(1)[/img]")
        assertSafe(withUrl)
        assertEquals(listOf("https://e.com/a.png"), BbCode.links(withUrl))
        assertEquals("https://e.com/a.png\" onerror=\"alert(1)", BbCode.plainText(withUrl))
    }

    @Test
    fun dataAndSchemeRelativeUrlsAreNoLinks() {
        assertTrue(links("[url=data:text/html,<script>alert(1)</script>]x[/url]").isEmpty())
        assertTrue(links("[url=//evil.com]x[/url]").isEmpty())
        assertTrue(links("[img]//evil.com/a.png[/img]").isEmpty())
        assertTrue(links("[url]data:text/html,x[/url]").isEmpty())
        assertEquals("x", text("[url=//evil.com]x[/url]"))
    }

    @Test
    fun linksNeverNest() {
        val nodes = parse("[url=https://a.com]a [url=https://b.com]b[/url] https://c.com [img]https://d.com/x.png[/img][/url]")
        assertSafe(nodes)
        assertEquals(listOf("https://a.com"), BbCode.links(nodes))
        assertEquals("a b https://c.com Image link (d.com)", BbCode.plainText(nodes))
    }

    @Test
    fun fiftyDeepNestingIsCapped() {
        val s = "[b][i]".repeat(25) + "deep" + "[/i][/b]".repeat(25)
        val nodes = parse(s)
        assertSafe(nodes)
        assertEquals("deep", BbCode.plainText(nodes))
        val quotes = "[quote]".repeat(50) + "q" + "[/quote]".repeat(50)
        val q = parse(quotes)
        assertSafe(q)
        assertEquals("q", BbCode.plainText(q).trim())
        // Thousands of opening tags: no crash, still capped.
        val huge = parse("[list][*]".repeat(3000) + "x")
        assertSafe(huge)
    }

    @Test
    fun unclosedAndMisNestedTags() {
        assertEquals("bold", text("[b]bold"))
        val un = parse("[b]bold [i]both")
        val span = un.single() as BbNode.Span
        assertEquals(BbStyle.BOLD, span.style)
        // [/b] closes the [i] inside it too; the stray [/i] after it is dropped.
        val mis = parse("[b]a[i]b[/b]c[/i]d")
        assertEquals("abcd", BbCode.plainText(mis))
        assertTrue(mis[0] is BbNode.Span)
        assertEquals(BbNode.Text("cd"), mis[1])
        assertEquals("x", text("[/b][/quote][/url]x"))
    }

    @Test
    fun codeContentsAreNotParsed() {
        val nodes = parse("[code][b]not bold[/b] [url=javascript:x]y[/url] https://e.com[/code]after")
        val code = nodes[0] as BbNode.Code
        assertEquals("[b]not bold[/b] [url=javascript:x]y[/url] https://e.com", code.text)
        assertTrue(BbCode.links(nodes).isEmpty())
        assertEquals(BbNode.Text("after"), nodes[1])
        val noparse = parse("[noparse][b]x[/b] https://e.com[/noparse]")
        assertEquals(listOf(BbNode.Text("[b]x[/b] https://e.com")), noparse)
    }

    @Test
    fun unknownTagsStayAsText() {
        assertEquals("[4K] [Wallpaper] x", text("[4K] [Wallpaper] x"))
        assertEquals("a[/foo]b", text("a[/foo]b"))
        // Steam's table tags go, their text stays.
        assertEquals("cell 1  cell 2", text("[table][tr][td]cell 1[/td][td]cell 2[/td][/tr][/table]").trim())
    }

    @Test
    fun hostileInputNeverCrashes() {
        val samples = listOf(
            "[", "]", "[[[[", "[/]", "[url=]", "[url=][/url]", "[img][/img]", "[*]", "[list][*][*][/list]", "[olist]x",
            "[code]", "[noparse]", "[url=https://a.com]", "[spoiler][hr][/spoiler]", "\r\n\r\n\n\n\n\n", "[h1][h2][h3]x",
            "[url=https://a.com][url=https://b.com][url=https://c.com]x", "\uD83D", "a😀b",
            "[previewyoutube=dQw4w9WgXcQ;full][/previewyoutube]", "[previewyoutube=\"><script>;full]",
            "https://e.com/\"onclick=\"x", "https://e.com/<b>", "x".repeat(25_000),
        )
        for (s in samples) assertSafe(parse(s))
        assertEquals(BbCode.MAX_INPUT, text("x".repeat(25_000)).length)
    }

    // ---- formatting ----------------------------------------------------------------------

    @Test
    fun inlineStylesAndLinks() {
        val nodes = parse("[b]B[/b] [i]I[/i] [u]U[/u] [strike]S[/strike] [s]s[/s] [url=https://e.com/x]label[/url]")
        assertEquals(listOf(BbStyle.BOLD, BbStyle.ITALIC, BbStyle.UNDERLINE, BbStyle.STRIKE, BbStyle.STRIKE), nodes.filterIsInstance<BbNode.Span>().map { it.style })
        assertEquals(BbNode.Link("https://e.com/x", listOf(BbNode.Text("label"))), nodes.last())
    }

    @Test
    fun bareUrlsBecomeLinksWithoutTrailingPunctuation() {
        val nodes = parse("See https://example.com/page. Or (https://e.com/a)!")
        assertEquals(listOf("https://example.com/page", "https://e.com/a"), BbCode.links(nodes))
        assertEquals("See https://example.com/page. Or (https://e.com/a)!", BbCode.plainText(nodes))
        assertEquals(listOf("https://e.com/a"), links("https://e.com/a\"onmouseover=x"))
    }

    @Test
    fun imgIsALinkNotAPicture() {
        val nodes = parse("[img]https://images.example.com/p.png[/img]")
        assertEquals(listOf(BbNode.Link("https://images.example.com/p.png", listOf(BbNode.Text("Image link (images.example.com)")))), nodes)
    }

    @Test
    fun headingsListsQuotesSpoilersRules() {
        val nodes = parse("[h1]Title[/h1]\nIntro\n[list]\n[*]one\n[*]two\n[/list]\n[olist][*]a[*]b[/olist][quote]q[/quote][hr][/hr][spoiler]s[/spoiler]")
        assertEquals(BbNode.Heading(1, listOf(BbNode.Text("Title"))), nodes[0])
        assertEquals(BbNode.Text("Intro"), nodes[1])
        val list = nodes.filterIsInstance<BbNode.ListBlock>()
        assertEquals(2, list.size)
        assertFalse(list[0].ordered)
        assertTrue(list[1].ordered)
        assertEquals(listOf("one", "two"), list[0].children.filterIsInstance<BbNode.ListItem>().map { BbCode.plainText(it.children) })
        assertEquals(listOf("a", "b"), list[1].children.filterIsInstance<BbNode.ListItem>().map { BbCode.plainText(it.children) })
        assertTrue(nodes.any { it is BbNode.Quote })
        assertTrue(nodes.contains(BbNode.Rule))
        assertTrue(nodes.any { it is BbNode.Spoiler })
        assertEquals("• x", text("[*]x"))
    }

    @Test
    fun newlinesBecomeBreaksAtMostThreeInARow() {
        val nodes = parse("a\n\n\n\n\n\nb")
        assertEquals(3, nodes.count { it == BbNode.Break })
        assertEquals("a\nb", text("a\r\nb"))
        // The newline right after a block is not an extra break.
        val afterBlock = parse("[h2]H[/h2]\ntext")
        assertEquals(BbNode.Text("text"), afterBlock[1])
    }

    @Test
    fun youtubePreviewTagBecomesALink() {
        assertEquals(listOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ"), links("[previewyoutube=dQw4w9WgXcQ;full][/previewyoutube]"))
        assertTrue(links("[previewyoutube=bad id!;full][/previewyoutube]").isEmpty())
    }

    // ---- real descriptions (public Workshop items, fetched anonymously with `we-spike.jar item --description`) ----

    private fun fixture(id: String): String =
        requireNotNull(javaClass.getResourceAsStream("/descriptions/$id.txt")) { "missing fixture $id" }.readBytes().toString(Charsets.UTF_8)

    @Test
    fun realDescriptionsParseSafely() {
        val cat = parse(fixture("3299228616"))
        assertSafe(cat)
        assertEquals(listOf("https://steamcommunity.com/sharedfiles/filedetails/?id=3289988463"), BbCode.links(cat))
        assertTrue(BbCode.plainText(cat).startsWith("Music: sorrow"))
        val three = parse(fixture("3509243656"))
        assertSafe(three)
        val t = BbCode.plainText(three)
        assertTrue(t.contains("Symplectic Integrator") && t.contains("v3.8.2"))
        assertTrue(BbCode.links(three).isEmpty())
        assertTrue(three.count { it == BbNode.Break } > 40)
    }

    /** Steam-style layout (invented text): headings used as rules, a link label with a leading space, emoji. */
    @Test
    fun steamStyleHeadingsAndLabels() {
        val nodes = parse("[h1] ----------[/h1]\n\n[b]More [url=https://steamcommunity.com/sharedfiles/filedetails/?id=1] here[/url][/b]\n[b]\uD83C\uDFA8 Art by[url=https://example.com/artist] Someone[/url][/b]\n[h1]Tags[/h1]\n- Retro\n- Neon")
        assertSafe(nodes)
        assertEquals(listOf("https://steamcommunity.com/sharedfiles/filedetails/?id=1", "https://example.com/artist"), BbCode.links(nodes))
        assertEquals(2, nodes.count { it is BbNode.Heading })
        assertTrue(BbCode.plainText(nodes).endsWith("- Retro\n- Neon"))
    }

    // ---- review D-L3: hostile descriptions ------------------------------------------------

    @Test
    fun aTagArgumentLongerThanTheCapIsText() {
        val ok = "https://example.com/" + "a".repeat(BbCode.MAX_TAG_ARG - 20)
        assertEquals(listOf(ok), links("[url=$ok]x[/url]"))
        val long = "https://example.com/" + "a".repeat(BbCode.MAX_TAG_ARG)
        // Not a tag: the text stays, and the bare address in it is an ordinary autolink whose
        // label is the address itself.
        assertEquals(listOf(long), links("[url=$long]x[/url]"))
        assertEquals("[url=$long]x", text("[url=$long]x[/url]"))
    }

    @Test
    fun repeatedUnclosedTagArgumentsParseQuickly() {
        val hostile = "[a=".repeat(6666) // 20,000 characters, the input cap
        BbCode.parse(hostile) // warm-up
        val t0 = System.nanoTime()
        val nodes = BbCode.parse(hostile)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(hostile.length, BbCode.plainText(nodes).length)
        assertTrue("took $ms ms", ms < 1_000)
    }
}
