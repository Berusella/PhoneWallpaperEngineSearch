package weworkshop.mpkg

import java.util.Locale

/**
 * Whether a conversion can run here, decided before anything is written: enough free storage for
 * the spooled entries plus the package, and enough Java heap for the biggest texture. Pure, so
 * the numbers are unit-tested; the app passes in what Android reports.
 */
object Admission {
    /** Headroom for everything else the app holds while converting. */
    const val HEAP_MARGIN = 16L * 1024 * 1024
    const val DISK_MARGIN = 8L * 1024 * 1024
    private const val LZ4_TABLE = 256L * 1024

    /**
     * [heapBytes]: the most the conversion holds at once (the biggest texture's step).
     * [heapFor]: that texture's name and size. [diskBytes]: spool + package, upper bound.
     */
    class Need(val heapBytes: Long, val heapFor: PlannedTexture?, val heapForSize: Size?, val diskBytes: Long)

    /** Heap one texture step needs at [divisor] (applied only when the texture is reducible). */
    fun heapFor(t: PlannedTexture, divisor: Int, lz4: Boolean, decodedOnHeap: Boolean): Long {
        val s = t.size ?: return t.entryBytes
        val d = if (t.reducible) divisor else 1
        val outS = Pixels.reduce(s, d)
        val outBytes = 4L * outS.width * outS.height
        // DXT is decoded a 4-row strip at a time, on the heap; PNG/JPEG whole, on the heap only with ImageIO.
        val decoded = when {
            t.kind == TexKind.BLOCK_COMPRESSED -> 16L * s.width
            decodedOnHeap -> 4L * s.width * s.height
            else -> 0L
        }
        val rows = if (d > 1) 4L * s.width * (s.height / outS.height + 2) else 0L
        val compressed = if (lz4) outBytes + outBytes / 255 + 16 + LZ4_TABLE else 0L
        return t.entryBytes + t.payloadBytes + decoded + outBytes + rows + compressed
    }

    /** [extraBytes]: project.json and the preview, which go into the package as well. */
    fun need(plan: ScenePlan, divisor: Int, lz4: Boolean, decodedOnHeap: Boolean, extraBytes: Long = 0): Need {
        var heap = 0L
        var heapFor: PlannedTexture? = null
        var spool = 0L
        var replacedEntries = 0L
        for (t in plan.textures) {
            if (!t.kind.decodes) continue
            val h = heapFor(t, divisor, lz4, decodedOnHeap)
            if (h > heap) {
                heap = h
                heapFor = t
            }
            val s = t.size ?: continue
            val outS = Pixels.reduce(s, if (t.reducible) divisor else 1)
            spool += t.images * (4L * outS.width * outS.height + 64)
            replacedEntries += t.entryBytes
        }
        val pkg = (plan.pkgBytes - replacedEntries).coerceAtLeast(0) + spool + extraBytes
        val outSize = heapFor?.size?.let { Pixels.reduce(it, if (heapFor.reducible) divisor else 1) }
        return Need(heap + HEAP_MARGIN, heapFor, outSize, spool + pkg + DISK_MARGIN)
    }

    /**
     * Null when it fits; otherwise the reason in plain words. [availableHeap]: what the Java heap
     * can still grow by (Runtime.maxMemory() minus what is in use). [freeDisk]: usable bytes where
     * the spool and the package go (null when unknown: not checked).
     */
    fun problem(need: Need, availableHeap: Long, freeDisk: Long?, divisor: Int): String? {
        if (freeDisk != null && freeDisk < need.diskBytes) {
            return "Not enough free space: converting needs about ${mb(need.diskBytes)}, ${mb(freeDisk)} is free."
        }
        if (availableHeap < need.heapBytes) {
            val what = need.heapFor?.let { t -> t.size?.let { " (${it.width} × ${it.height})" } ?: "" } ?: ""
            val hint = if (divisor < 4) " Choose ${if (divisor < 2) "Half or Quarter" else "Quarter"}, or close other apps and try again." else " Close other apps and try again."
            return "Not enough memory for the largest texture$what: it needs about ${mb(need.heapBytes)}, the app can use about ${mb(availableHeap)}.$hint"
        }
        return null
    }

    fun mb(bytes: Long): String = String.format(Locale.US, "%d MB", (bytes + 999_999) / 1_000_000)
}
