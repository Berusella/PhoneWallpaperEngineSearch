package io.github.berusella.wesearch.ui.components

import io.github.berusella.wesearch.logic.BbCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review D-L3: a description is composed at once, so the number of drawn blocks is capped. */
class BbRenderTest {
    private fun count(blocks: List<BbBlock>): Int = blocks.sumOf { b ->
        1 + when (b) {
            is BbBlock.Quote -> count(b.blocks)
            is BbBlock.Spoiler -> count(b.blocks)
            is BbBlock.ListBlock -> b.items.sumOf { 1 + count(it.blocks) }
            else -> 0
        }
    }

    private fun isNote(b: BbBlock) = b is BbBlock.Para && b.text.text == BbRender.TRUNCATED_NOTE

    @Test
    fun thousandsOfListItemsAreCapped() {
        val blocks = BbRender.blocks(BbCode.parse("[list]" + "[*]".repeat(6_600) + "[/list]")) { _, _ -> }
        assertTrue(count(blocks) <= BbRender.MAX_RENDERED + 1)
        assertTrue(isNote(blocks.last()))
    }

    @Test
    fun thousandsOfRulesAreCapped() {
        val blocks = BbRender.blocks(BbCode.parse("[hr]".repeat(5_000))) { _, _ -> }
        assertTrue(count(blocks) <= BbRender.MAX_RENDERED + 1)
        assertTrue(isNote(blocks.last()))
    }

    @Test
    fun anOrdinaryDescriptionIsUntouched() {
        val blocks = BbRender.blocks(BbCode.parse("[h1]Title[/h1]Text\n[list][*]one[*]two[/list][hr]End")) { _, _ -> }
        assertEquals(5, blocks.size)
        assertTrue(blocks.none { isNote(it) })
        assertEquals(2, (blocks[2] as BbBlock.ListBlock).items.size)
    }
}
