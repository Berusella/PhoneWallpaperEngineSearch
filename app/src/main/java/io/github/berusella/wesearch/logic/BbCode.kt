package io.github.berusella.wesearch.logic

/**
 * A Workshop description as a tree of plain nodes, ported from `bbCodeToHtml` in we-browser's
 * core.js. Pure Kotlin, so the parser is tested on the JVM; `ui/components/BbCodeView`
 * draws the tree with Compose.
 *
 * Safety: nothing here is markup. The only thing that can become clickable is a [BbNode.Link],
 * and a Link is only made from a URL that passes [BbCode.safeUrl] (http or https, no spaces,
 * control characters, quotes or angle brackets). Links never nest.
 */
sealed interface BbNode {
    data class Text(val text: String) : BbNode

    data object Break : BbNode

    /** Inline style: [b], [i], [u], [strike]/[s]. */
    data class Span(val style: BbStyle, val children: List<BbNode>) : BbNode

    /** Inline link; [url] has already been checked by [BbCode.safeUrl]. */
    data class Link(val url: String, val children: List<BbNode>) : BbNode

    data class Heading(val level: Int, val children: List<BbNode>) : BbNode

    /** [list] or [olist]; children are mostly [ListItem]s (text before the first [*] stays a plain node). */
    data class ListBlock(val ordered: Boolean, val children: List<BbNode>) : BbNode

    data class ListItem(val children: List<BbNode>) : BbNode

    data class Quote(val children: List<BbNode>) : BbNode

    data class Spoiler(val children: List<BbNode>) : BbNode

    /** [code]: the text as written, nothing inside it is parsed. */
    data class Code(val text: String) : BbNode

    data object Rule : BbNode
}

enum class BbStyle { BOLD, ITALIC, UNDERLINE, STRIKE }

object BbCode {
    /** Longer descriptions are cut (core.js BB_MAX_INPUT). */
    const val MAX_INPUT = 20_000

    /** Deeper nesting is ignored: the extra tags are dropped, their text stays (BB_MAX_DEPTH). */
    const val MAX_DEPTH = 20

    /**
     * Longest tag argument ([url=...], [previewyoutube=...]). A longer one is not a tag and stays
     * text. Kept URL-sized because every failed tag match rescans up to this many characters, so
     * a description of "[a=[a=[a=..." costs input length times this cap.
     */
    const val MAX_TAG_ARG = 300

    // Tag names up to 14 characters (core.js allows 10, which misses Steam's [previewyoutube]).
    private val TAG = Regex("""\[(/?)([a-zA-Z0-9*]{1,14})(?:=([^\]\n]{0,""" + MAX_TAG_ARG + """}))?]""")
    private val URL = Regex("""^https?://[^\s\x00-\x1f\x7f<>"'\[\]]{1,2000}$""", RegexOption.IGNORE_CASE)
    private val AUTOLINK = Regex("""https?://[^\s\[\]]+""", RegexOption.IGNORE_CASE)
    private val YOUTUBE_ID = Regex("^[\\w-]{5,20}$")
    private val HOST = Regex("""^https?://([^/?#:]+)""", RegexOption.IGNORE_CASE)

    private val INLINE = mapOf("b" to BbStyle.BOLD, "i" to BbStyle.ITALIC, "u" to BbStyle.UNDERLINE, "strike" to BbStyle.STRIKE, "s" to BbStyle.STRIKE)
    private val BLOCK = setOf("h1", "h2", "h3", "list", "olist", "quote", "spoiler", "*")

    /**
     * Steam formatting the app doesn't draw (tables, [expand]): the tags go, their text stays,
     * and a table row or cell ends with a break or a space. Any other unknown tag is shown as
     * the text it is ("[4K]" in a description stays readable).
     */
    private val STRIPPED = setOf("table", "tr", "td", "th", "expand", "nolink")
    private val KNOWN = INLINE.keys + BLOCK + setOf("url", "img", "code", "noparse", "hr", "previewyoutube") + STRIPPED

    /**
     * [raw] if it is a plain http(s) URL (one pair of surrounding quotes allowed), else null. Also
     * refused: Unicode spaces, controls and format characters (bidi overrides) anywhere, userinfo
     * ("https://steamcommunity.com@evil.example/") and a host that isn't plain ASCII
     * ([LinkSafety.host]).
     */
    fun safeUrl(raw: String?): String? {
        if (raw == null) return null
        var u = raw.trim()
        if (u.startsWith('"') || u.startsWith('\'')) u = u.substring(1)
        if (u.endsWith('"') || u.endsWith('\'')) u = u.dropLast(1)
        if (!URL.matches(u)) return null
        if (u.any { Character.isSpaceChar(it) || Character.isISOControl(it) || Character.getType(it) == Character.FORMAT.toInt() }) return null
        return if (LinkSafety.host(u) != null) u else null
    }

    fun youtubeUrl(id: String?): String? =
        id?.takeIf { YOUTUBE_ID.matches(it) }?.let { "https://www.youtube.com/watch?v=$it" }

    private class Open(
        val tag: String,
        val children: MutableList<BbNode> = mutableListOf(),
        val url: String? = null,
        val link: Boolean = false,
    )

    fun parse(src: String?): List<BbNode> = Parser(cut(src ?: "").replace("\r\n", "\n").replace('\r', '\n')).run()

    /** Cuts at [MAX_INPUT] without leaving half a surrogate pair. */
    private fun cut(s: String): String {
        if (s.length <= MAX_INPUT) return s
        val end = if (Character.isHighSurrogate(s[MAX_INPUT - 1])) MAX_INPUT - 1 else MAX_INPUT
        return s.substring(0, end)
    }

    private class Parser(private val s: String) {
        private val root = Open("")
        private val stack = ArrayList<Open>()
        private var skipNL = false
        private var brRun = 0

        private fun cur(): Open = stack.lastOrNull() ?: root
        private fun inLink() = stack.any { it.link }

        private fun addText(t: String) {
            if (t.isEmpty()) return
            val list = cur().children
            val last = list.lastOrNull()
            if (last is BbNode.Text) list[list.lastIndex] = BbNode.Text(last.text + t) else list += BbNode.Text(t)
        }

        private fun addLink(url: String, label: String) {
            if (inLink()) addText(label) else cur().children += BbNode.Link(url, listOf(BbNode.Text(label)))
        }

        private fun emit(node: BbNode?, block: Boolean) {
            if (node != null) cur().children += node
            brRun = 0
            skipNL = block
        }

        private fun trimBreaks(list: MutableList<BbNode>) {
            while (list.lastOrNull() == BbNode.Break) list.removeAt(list.lastIndex)
        }

        private fun build(e: Open): BbNode? = when (e.tag) {
            in INLINE -> BbNode.Span(INLINE.getValue(e.tag), e.children)
            "url" -> if (e.link && e.url != null) BbNode.Link(e.url, e.children) else null
            "h1" -> BbNode.Heading(1, e.children)
            "h2" -> BbNode.Heading(2, e.children)
            "h3" -> BbNode.Heading(3, e.children)
            "list" -> BbNode.ListBlock(false, e.children)
            "olist" -> BbNode.ListBlock(true, e.children)
            "*" -> BbNode.ListItem(e.children)
            "quote" -> BbNode.Quote(e.children)
            "spoiler" -> BbNode.Spoiler(e.children)
            else -> null
        }

        /** Closes every open tag above index [idx] and the one at it. */
        private fun closeTo(idx: Int) {
            while (stack.size > idx) {
                val e = stack.removeAt(stack.lastIndex)
                if (e.tag in BLOCK) trimBreaks(e.children)
                val node = build(e)
                val parent = cur().children
                if (node != null) parent += node else parent += e.children
            }
        }

        /** One newline-free piece of text, with bare http(s) URLs turned into links. */
        private fun plain(p: String, autolink: Boolean) {
            if (!autolink) return addText(p)
            var pos = 0
            var m = AUTOLINK.find(p, 0)
            while (m != null) {
                var u = m.value
                val q = u.indexOfFirst { it == '"' || it == '\'' || it == '<' || it == '>' }
                if (q >= 0) u = u.substring(0, q)
                u = u.trimEnd('.', ',', ';', ':', '!', '?', ')')
                val safe = safeUrl(u)
                if (safe == null) {
                    m = m.next()
                    continue
                }
                addText(p.substring(pos, m.range.first))
                addLink(safe, safe)
                pos = m.range.first + u.length
                m = AUTOLINK.find(p, pos)
            }
            addText(p.substring(pos))
        }

        /** Text with newlines: a break per newline, at most 3 in a row, none right after a block. */
        private fun text(t: String, autolink: Boolean = true) {
            if (t.isEmpty()) return
            val parts = t.split('\n')
            for (i in parts.indices) {
                if (i > 0) {
                    if (skipNL) {
                        skipNL = false
                    } else if (brRun < 3) {
                        cur().children += BbNode.Break
                        brRun++
                    }
                }
                if (parts[i].isNotEmpty()) {
                    plain(parts[i], autolink)
                    skipNL = false
                    brRun = 0
                }
            }
        }

        /** The text up to the closing tag (or the end): body and where to go on. */
        private fun rawUntil(name: String, from: Int): Pair<String, Int> {
            val m = Regex("\\[/" + Regex.escape(name) + "]", RegexOption.IGNORE_CASE).find(s, from)
            return if (m != null) s.substring(from, m.range.first) to (m.range.last + 1) else s.substring(from) to s.length
        }

        fun run(): List<BbNode> {
            var last = 0
            var m = TAG.find(s, 0)
            while (m != null) {
                text(s.substring(last, m.range.first))
                last = m.range.last + 1
                val closing = m.groupValues[1] == "/"
                val tag = m.groupValues[2].lowercase()
                val arg: String? = m.groups[3]?.value
                when {
                    closing -> {
                        val idx = stack.indexOfLast { it.tag == tag }
                        when {
                            idx >= 0 -> {
                                closeTo(idx)
                                brRun = 0
                                skipNL = tag in BLOCK
                            }
                            tag == "tr" -> text("\n")
                            tag == "td" || tag == "th" -> addText("  ")
                            tag !in KNOWN -> text(m.value)
                            // A stray closer of a known tag is dropped (core.js).
                        }
                    }
                    tag == "code" || tag == "noparse" -> {
                        val (body, next) = rawUntil(tag, last)
                        if (tag == "code") {
                            emit(BbNode.Code(body.removePrefix("\n").trimEnd()), true)
                        } else {
                            text(body, autolink = false)
                        }
                        last = next
                    }
                    tag == "img" || (tag == "url" && arg == null) -> {
                        // The content is the URL. [img] is never drawn as a picture: a link only.
                        val (body, next) = rawUntil(tag, last)
                        val u = safeUrl(body)
                        when {
                            u == null -> text(body)
                            tag == "img" -> {
                                val host = HOST.find(u)?.groupValues?.get(1)
                                addLink(u, "Image link" + (host?.let { " ($it)" } ?: ""))
                                emit(null, false)
                            }
                            else -> {
                                addLink(u, u)
                                emit(null, false)
                            }
                        }
                        last = next
                    }
                    tag == "url" -> {
                        if (stack.size < MAX_DEPTH) {
                            val u = safeUrl(arg)
                            stack += Open("url", url = u, link = u != null && !inLink())
                            emit(null, false)
                        }
                    }
                    tag == "previewyoutube" -> {
                        // Steam's embedded video: a plain link (the app never embeds players).
                        val url = youtubeUrl(arg?.substringBefore(';')?.trim())
                        if (url != null) {
                            addLink(url, "Video on YouTube")
                            emit(null, false)
                        }
                    }
                    tag == "hr" -> {
                        trimBreaks(cur().children)
                        emit(BbNode.Rule, true)
                    }
                    tag in STRIPPED -> Unit
                    tag in INLINE || tag in BLOCK -> open(tag)
                    else -> text(m.value)
                }
                m = TAG.find(s, last)
            }
            text(s.substring(last))
            closeTo(0)
            trimBreaks(root.children)
            return root.children.toList()
        }

        private fun open(tag: String) {
            if (tag == "*") {
                val list = stack.indexOfLast { it.tag == "list" || it.tag == "olist" }
                if (list < 0) {
                    text("\u2022 ") // [*] outside a list: a plain bullet
                    return
                }
                val li = stack.indexOfLast { it.tag == "*" }
                if (li > list) closeTo(li)
            }
            if (stack.size >= MAX_DEPTH) return
            emit(null, tag in BLOCK)
            stack += Open(tag)
        }
    }

    // ---- helpers for tests and accessibility -------------------------------------------

    /** The text as it reads, links as their labels, breaks as newlines. */
    fun plainText(nodes: List<BbNode>): String = buildString { appendPlain(nodes, this) }

    private fun appendPlain(nodes: List<BbNode>, out: StringBuilder) {
        for (n in nodes) {
            when (n) {
                is BbNode.Text -> out.append(n.text)
                BbNode.Break -> out.append('\n')
                is BbNode.Span -> appendPlain(n.children, out)
                is BbNode.Link -> appendPlain(n.children, out)
                is BbNode.Heading -> { out.append('\n'); appendPlain(n.children, out); out.append('\n') }
                is BbNode.ListBlock -> { out.append('\n'); appendPlain(n.children, out) }
                is BbNode.ListItem -> { out.append("\u2022 "); appendPlain(n.children, out); out.append('\n') }
                is BbNode.Quote -> { out.append('\n'); appendPlain(n.children, out); out.append('\n') }
                is BbNode.Spoiler -> { out.append('\n'); appendPlain(n.children, out); out.append('\n') }
                is BbNode.Code -> { out.append('\n'); out.append(n.text); out.append('\n') }
                BbNode.Rule -> out.append('\n')
            }
        }
    }

    /** Every link target in the tree, in order. */
    fun links(nodes: List<BbNode>): List<String> = buildList { collectLinks(nodes, this) }

    private fun collectLinks(nodes: List<BbNode>, out: MutableList<String>) {
        for (n in nodes) {
            if (n is BbNode.Link) out += n.url
            children(n)?.let { collectLinks(it, out) }
        }
    }

    /** Nesting depth of the tree (a flat text is 1). */
    fun depth(nodes: List<BbNode>): Int = 1 + (nodes.maxOfOrNull { n -> children(n)?.let { depth(it) } ?: 0 } ?: 0)

    /** True if a link sits inside another link anywhere in the tree. */
    fun hasNestedLinks(nodes: List<BbNode>, inLink: Boolean = false): Boolean = nodes.any { n ->
        if (n is BbNode.Link && inLink) true else children(n)?.let { hasNestedLinks(it, inLink || n is BbNode.Link) } ?: false
    }

    fun children(n: BbNode): List<BbNode>? = when (n) {
        is BbNode.Span -> n.children
        is BbNode.Link -> n.children
        is BbNode.Heading -> n.children
        is BbNode.ListBlock -> n.children
        is BbNode.ListItem -> n.children
        is BbNode.Quote -> n.children
        is BbNode.Spoiler -> n.children
        is BbNode.Text, BbNode.Break, is BbNode.Code, BbNode.Rule -> null
    }
}
