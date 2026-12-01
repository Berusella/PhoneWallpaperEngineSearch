package weworkshop.steam

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * The one rule for which files in an item folder are the item's own (its "content"): every
 * regular file, at any depth, except what sits under a top-level entry whose name starts with
 * a dot. Those top-level dot entries belong to the folder, not to the item: DepotDownloader's
 * `.DepotDownloader/` and the `.DepotDownloader.old/` backup, the `.we-browser.json` marker,
 * temp files. A dot file deeper down (`materials/.keep`) is part of the item: Steam's manifest
 * lists it. Symlinks inside the folder are neither followed nor counted.
 *
 * The downloader uses this to count what arrived; the app's item folder uses it for the media
 * scan and for the main-file guess (its top-level slice).
 */
object ItemContent {
    /** True for a top-level name that belongs to the folder rather than to the item. */
    fun isFolderEntry(topLevelName: String): Boolean = topLevelName.startsWith(".")

    /** The item's files under [dir], in directory order. Empty when [dir] can't be listed. */
    fun files(dir: File): List<File> {
        val out = ArrayList<File>()
        fun walk(d: File, top: Boolean) {
            for (c in d.listFiles().orEmpty()) {
                if (top && isFolderEntry(c.name)) continue
                val a = try {
                    Files.readAttributes(c.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                } catch (_: IOException) {
                    continue
                }
                when {
                    a.isDirectory -> walk(c, top = false)
                    a.isRegularFile -> out += c
                }
            }
        }
        walk(dir, top = true)
        return out
    }
}
