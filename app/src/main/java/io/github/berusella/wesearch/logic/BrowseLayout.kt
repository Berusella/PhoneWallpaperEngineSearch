package io.github.berusella.wesearch.logic

import weworkshop.steam.RecordLine

/** Grid with 3 columns (default), grid with 2, or a list (grid.js LAYOUTS); [wire] is the stored value. */
enum class BrowseLayout(val wire: String, val label: String, val columns: Int, val density: RecordLine.Density) {
    G3("g3", "Grid, 3 columns", 3, RecordLine.Density.G3),
    G2("g2", "Grid, 2 columns", 2, RecordLine.Density.G2),
    LIST("list", "List", 1, RecordLine.Density.LIST),
    ;

    companion object {
        /** Anything unknown or missing is the 3-column grid. */
        fun of(wire: String?): BrowseLayout = entries.firstOrNull { it.wire == wire } ?: G3
    }
}

/**
 * When the Browse bar slides away (app.js autoHideBar): hidden after 24 dp of scrolling
 * down, back after 12 dp of scrolling up. Only finger scrolls go through [onScroll]; jumps
 * made by the app (restore, layout switch, new query) call [reset], which shows the bar and
 * starts counting again, so it never stays hidden or pinned after one.
 * Where the bar must stay (near the top, short list, focused search) is decided by the caller,
 * which also resets here so the bar comes back cleanly.
 */
class AutoHideLogic(private val hideAfter: Float, private val showAfter: Float) {
    var hidden: Boolean = false
        private set
    private var travel = 0f

    /** [dy] > 0: the content moved up (scrolling down the list). Returns [hidden]. */
    fun onScroll(dy: Float): Boolean {
        if (dy == 0f) return hidden
        if ((dy > 0) != (travel > 0)) travel = 0f
        travel += dy
        if (travel > hideAfter) hidden = true else if (travel < -showAfter) hidden = false
        return hidden
    }

    fun reset() {
        travel = 0f
        hidden = false
    }
}
