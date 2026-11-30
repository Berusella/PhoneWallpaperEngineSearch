package weworkshop.mpkg

/** The size choices for a converted scene. [divisor] is null for [AUTO], which picks one per scene. */
enum class Quality(val divisor: Int?, val label: String, val wire: String) {
    AUTO(null, "Auto", "auto"),
    ORIGINAL(1, "Original", "original"),
    HALF(2, "Half", "half"),
    QUARTER(4, "Quarter", "quarter");

    companion object {
        val DEFAULT = AUTO

        fun of(wire: String?): Quality = entries.firstOrNull { it.wire == wire } ?: DEFAULT

        /** The fixed quality for a divisor (1, 2, 4). */
        fun ofDivisor(d: Int): Quality = entries.firstOrNull { it.divisor == d } ?: ORIGINAL

        /**
         * Auto: the largest divisor of 4, 2, 1 that keeps the biggest colour texture's long edge
         * at least as long as the screen's long edge (both in pixels). Small scenes stay at
         * Original; a 3840 x 2160 scene on a 2280-pixel screen stays at Original too, because half
         * of it (1920) would be smaller than the screen.
         */
        fun autoDivisor(largest: Size?, screenLongEdge: Int): Int {
            if (largest == null || screenLongEdge <= 0) return 1
            for (d in intArrayOf(4, 2)) {
                if (Pixels.reduce(largest.longEdge, d) >= screenLongEdge) return d
            }
            return 1
        }

        /** The divisor [q] means for a scene whose biggest colour texture is [largest]. */
        fun divisorFor(q: Quality, largest: Size?, screenLongEdge: Int): Int = q.divisor ?: autoDivisor(largest, screenLongEdge)
    }
}
