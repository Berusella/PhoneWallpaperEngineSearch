package io.github.berusella.wesearch.logic

import weworkshop.steam.WorkshopTag

/**
 * The Mobile and Portrait quick filters (core.js QUICK, quickOn, toggleQuick, dropStalePrev).
 * Their on/off state is DERIVED from the tags, never stored; [FilterState.prev] only remembers
 * what the group held before the toggle was turned on.
 */
object QuickToggles {
    enum class Quick(val key: String, val group: String, val label: String, val chip: String) {
        MOBILE("mobile", "Type", "Mobile", "Mobile: Scene + Video"),
        PORTRAIT("portrait", "Resolution", "Portrait", "Portrait"),
    }

    val QUICK_GROUPS = listOf("Type", "Resolution")
    val MOBILE_KEYS = listOf("Type:Scene", "Type:Video")

    data class Toggled(val state: FilterState, val matchChanged: Boolean)

    /** Real portrait Resolution tag keys ("Resolution:Portrait 1080 x 1920", ...), sorted. */
    fun portraitKeys(groups: Map<String, List<WorkshopTag>>?): List<String> =
        (groups?.get("Resolution") ?: emptyList())
            .filter { it.name.startsWith("Portrait ") && !it.disabled }
            .map { Filters.tagKey("Resolution", it.name) }
            .sorted()

    /** Target keys of [quick]; empty while tags are not known. */
    fun quickTarget(quick: Quick, groups: Map<String, List<WorkshopTag>>?): List<String> = when (quick) {
        Quick.MOBILE -> MOBILE_KEYS
        Quick.PORTRAIT -> portraitKeys(groups)
    }

    private fun isExactInc(map: Map<String, TagValue>, target: List<String>): Boolean =
        map.size == target.size && target.all { map[it] == TagValue.INC }

    /**
     * On iff the group's tags are exactly the target set, all included, none excluded, and
     * the match mode is "group" ("all"/"any" would give other results for the same tags).
     */
    fun quickOn(state: FilterState, quick: Quick, groups: Map<String, List<WorkshopTag>>? = DEFAULT_GROUPS): Boolean {
        val target = quickTarget(quick, groups)
        return target.isNotEmpty() && state.match == "group" && isExactInc(Filters.groupMap(state, quick.group), target)
    }

    /**
     * A tap on a quick filter.
     *  off -> on: remember the group's tags in prev[group], set the group to the target set;
     *             match must be "group", else it is switched (matchChanged).
     *  on -> off: restore the remembered tags, unless there are none or they were the target
     *             set itself; then the group is cleared.
     */
    fun toggleQuick(state: FilterState, quick: Quick, groups: Map<String, List<WorkshopTag>>? = DEFAULT_GROUPS): Toggled {
        val target = quickTarget(quick, groups)
        if (target.isEmpty()) return Toggled(state, false)
        val g = quick.group
        val cur = Filters.groupMap(state, g)
        val tags = LinkedHashMap(state.tags)
        cur.keys.forEach { tags.remove(it) }
        val prev = LinkedHashMap(state.prev)
        var match = state.match
        var matchChanged = false
        if (quickOn(state, quick, groups)) {
            val p = state.prev[g]
            if (p != null && p.isNotEmpty() && !isExactInc(p, target)) tags.putAll(p)
            prev.remove(g)
        } else {
            if (cur.isNotEmpty()) prev[g] = cur else prev.remove(g)
            for (k in target) tags[k] = TagValue.INC
            if (match != "group") {
                match = "group"
                matchChanged = true
            }
        }
        return Toggled(state.copy(tags = tags, prev = prev, match = match), matchChanged)
    }

    /**
     * After a change that did not come from a quick filter: forget prev for any group whose
     * tags changed, so a later "off" can't restore a stale selection. A prev[g] that differs
     * from before.prev[g] was set by a toggle and is kept.
     *
     * The web app compares with JSON.stringify, which also notices a pure reordering of the
     * same tags; here maps compare by content, which no real edit tells apart.
     */
    fun dropStalePrev(before: FilterState, after: FilterState): FilterState {
        val prev = LinkedHashMap(after.prev)
        for (g in after.prev.keys) {
            val same = after.prev[g] == before.prev[g]
            if (same && Filters.groupMap(before, g) != Filters.groupMap(after, g)) prev.remove(g)
        }
        return after.copy(prev = prev)
    }
}
