package io.github.berusella.wesearch.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.logic.BbCode
import io.github.berusella.wesearch.logic.BbNode
import io.github.berusella.wesearch.logic.BbStyle
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeType

/** A description laid out in blocks: paragraphs and headings are AnnotatedStrings with link annotations. */
sealed interface BbBlock {
    data class Para(val text: AnnotatedString) : BbBlock
    data class Heading(val level: Int, val text: AnnotatedString) : BbBlock
    data class Quote(val blocks: List<BbBlock>) : BbBlock
    data class Spoiler(val blocks: List<BbBlock>) : BbBlock
    data class Code(val text: String) : BbBlock
    data object Rule : BbBlock

    /** Items with [bullet] false are text that sat in a list before its first [*]. */
    data class ListBlock(val ordered: Boolean, val items: List<Item>) : BbBlock {
        data class Item(val bullet: Boolean, val blocks: List<BbBlock>)
    }
}

/**
 * BBCode node tree -> blocks for Compose. Links become [LinkAnnotation.Url] whose click goes to
 * [onOpenUrl] with the link's visible label (the detail screen decides with [io.github.berusella.wesearch.logic.LinkSafety]
 * whether to ask first; the activity checks the URL again before ACTION_VIEW); a URL that
 * isn't plain http(s) is drawn as text, whatever built the tree.
 */
object BbRender {
    private val linkStyles = TextLinkStyles(style = SpanStyle(color = WeColors.accent, textDecoration = TextDecoration.Underline))

    /**
     * At most this many blocks and list items are drawn in all (the whole description is
     * composed at once, also while collapsed); the rest is replaced by [TRUNCATED_NOTE].
     */
    const val MAX_RENDERED = 400

    const val TRUNCATED_NOTE = "The rest of the description is too long to show here."

    private class Budget(var left: Int = MAX_RENDERED) {
        var cut = false

        /** Takes one unit; false (and marks the cut) when none is left. */
        fun take(): Boolean {
            if (left <= 0) {
                cut = true
                return false
            }
            left--
            return true
        }
    }

    fun blocks(nodes: List<BbNode>, onOpenUrl: (url: String, label: String) -> Unit): List<BbBlock> {
        val budget = Budget()
        val out = blocks(nodes, onOpenUrl, budget)
        if (budget.cut) out += BbBlock.Para(AnnotatedString(TRUNCATED_NOTE))
        return out
    }

    /** Every block and list item takes one unit of [budget]; a container takes its unit before its children. */
    private fun blocks(nodes: List<BbNode>, onOpenUrl: (url: String, label: String) -> Unit, budget: Budget): MutableList<BbBlock> {
        val out = ArrayList<BbBlock>()
        fun leaf(b: BbBlock) {
            if (budget.take()) out += b
        }
        val inline = mutableListOf<BbNode>()
        fun flush() {
            val trimmed = inline.dropWhile { it == BbNode.Break }.dropLastWhile { it == BbNode.Break }
            if (trimmed.isNotEmpty()) {
                val text = inlineText(trimmed, onOpenUrl)
                if (text.text.isNotBlank()) leaf(BbBlock.Para(text))
            }
            inline.clear()
        }
        for (n in nodes) {
            if (budget.cut) break
            when (n) {
                is BbNode.Text, BbNode.Break -> inline += n
                is BbNode.Span, is BbNode.Link -> if (hasBlock(n)) {
                    flush()
                    out += blocks(BbCode.children(n).orEmpty(), onOpenUrl, budget)
                } else {
                    inline += n
                }
                is BbNode.Heading -> {
                    flush()
                    val t = inlineText(n.children, onOpenUrl)
                    if (t.text.isNotBlank()) leaf(BbBlock.Heading(n.level, t))
                }
                is BbNode.ListBlock -> {
                    flush()
                    if (!budget.take()) break
                    val items = mutableListOf<BbBlock.ListBlock.Item>()
                    for (c in n.children) {
                        if (!budget.take()) break
                        if (c is BbNode.ListItem) {
                            items += BbBlock.ListBlock.Item(true, blocks(c.children, onOpenUrl, budget))
                        } else {
                            val b = blocks(listOf(c), onOpenUrl, budget)
                            if (b.isNotEmpty()) items += BbBlock.ListBlock.Item(false, b)
                        }
                    }
                    if (items.isNotEmpty()) out += BbBlock.ListBlock(n.ordered, items)
                }
                is BbNode.ListItem -> {
                    flush()
                    if (!budget.take()) break
                    out += BbBlock.ListBlock(false, listOf(BbBlock.ListBlock.Item(true, blocks(n.children, onOpenUrl, budget))))
                }
                is BbNode.Quote -> {
                    flush()
                    if (!budget.take()) break
                    out += BbBlock.Quote(blocks(n.children, onOpenUrl, budget))
                }
                is BbNode.Spoiler -> {
                    flush()
                    if (!budget.take()) break
                    out += BbBlock.Spoiler(blocks(n.children, onOpenUrl, budget))
                }
                is BbNode.Code -> {
                    flush()
                    if (n.text.isNotBlank()) leaf(BbBlock.Code(n.text))
                }
                BbNode.Rule -> {
                    flush()
                    leaf(BbBlock.Rule)
                }
            }
        }
        flush()
        return out
    }

    private fun hasBlock(n: BbNode): Boolean = when (n) {
        is BbNode.Text, BbNode.Break -> false
        is BbNode.Span -> n.children.any { hasBlock(it) }
        is BbNode.Link -> n.children.any { hasBlock(it) }
        else -> true
    }

    fun inlineText(nodes: List<BbNode>, onOpenUrl: (url: String, label: String) -> Unit): AnnotatedString {
        val b = AnnotatedString.Builder()
        fun walk(list: List<BbNode>, inLink: Boolean) {
            for (n in list) {
                when (n) {
                    is BbNode.Text -> b.append(n.text)
                    BbNode.Break -> b.append('\n')
                    is BbNode.Span -> b.withStyle(spanStyle(n.style)) { walk(n.children, inLink) }
                    is BbNode.Link -> {
                        val url = BbCode.safeUrl(n.url)
                        if (url == null || url != n.url || inLink) {
                            walk(n.children, inLink)
                        } else {
                            val label = BbCode.plainText(n.children)
                            b.withLink(LinkAnnotation.Url(url, linkStyles) { onOpenUrl(url, label) }) { walk(n.children, true) }
                        }
                    }
                    // Blocks inside inline text (a heading inside a link): their words only.
                    else -> b.append(BbCode.plainText(listOf(n)).trim('\n'))
                }
            }
        }
        walk(nodes, false)
        return b.toAnnotatedString()
    }

    private fun spanStyle(s: BbStyle): SpanStyle = when (s) {
        BbStyle.BOLD -> SpanStyle(fontWeight = FontWeight.SemiBold)
        BbStyle.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
        BbStyle.UNDERLINE -> SpanStyle(textDecoration = TextDecoration.Underline)
        BbStyle.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
    }
}

/** The blocks in a column: headings in 16/14 sp, quotes with a bar, code in a monospace box, spoilers hidden until tapped. */
@Composable
fun BbBlocksView(blocks: List<BbBlock>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (b in blocks) BbBlockView(b)
    }
}

@Composable
private fun BbBlockView(b: BbBlock) {
    when (b) {
        is BbBlock.Para -> Text(b.text, style = WeType.body, color = WeColors.text)
        is BbBlock.Heading -> Text(
            b.text,
            style = if (b.level == 1) WeType.title else WeType.strong,
            color = WeColors.text,
            modifier = Modifier.padding(top = 4.dp),
        )
        is BbBlock.Quote -> {
            val bar = WeColors.lineStrong
            Column(
                Modifier
                    .fillMaxWidth()
                    .drawBehind { drawLine(bar, Offset(1.dp.toPx(), 0f), Offset(1.dp.toPx(), size.height), 2.dp.toPx()) }
                    .padding(start = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { for (c in b.blocks) BbBlockView(c) }
        }
        is BbBlock.Code -> Box(
            Modifier
                .fillMaxWidth()
                .background(WeColors.surface2, WeShapes.control)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) { Text(b.text, style = WeType.mono, color = WeColors.text, softWrap = false) }
        BbBlock.Rule -> HorizontalDivider(thickness = 1.dp, color = WeColors.line, modifier = Modifier.padding(vertical = 4.dp))
        is BbBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            var n = 0
            for (item in b.items) {
                Row {
                    if (item.bullet) {
                        n++
                        Text(
                            if (b.ordered) "$n." else "•",
                            style = WeType.bodyNum,
                            color = WeColors.text2,
                            modifier = Modifier.width(22.dp),
                        )
                    } else {
                        Box(Modifier.width(22.dp))
                    }
                    BbBlocksView(item.blocks, Modifier.weight(1f))
                }
            }
        }
        is BbBlock.Spoiler -> SpoilerView(b.blocks)
    }
}

@Composable
private fun SpoilerView(blocks: List<BbBlock>) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .border(1.dp, WeColors.lineStrong, WeShapes.control),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clickable(role = Role.Button, onClickLabel = if (open) "Hide" else "Show") { open = !open }
                .semantics { stateDescription = if (open) "Shown" else "Hidden" }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (open) "Spoiler (tap to hide)" else "Spoiler (tap to show)", style = WeType.label, color = WeColors.text2)
        }
        if (open) BbBlocksView(blocks, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
    }
}

/** For screenshots and previews: the BBCode text straight to blocks. */
@Composable
fun rememberBbBlocks(src: String?, onOpenUrl: (url: String, label: String) -> Unit): List<BbBlock> =
    remember(src) { BbRender.blocks(BbCode.parse(src), onOpenUrl) }
