package weworkshop.mpkg

import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

/*
 * The Wallpaper Engine package container: desktop `scene.pkg` (PKGV00xx) and mobile `.mpkg`
 * (PKGM00xx) have the same layout, only the version string differs. Little-endian:
 *
 *   u32 len, ASCII version string (no terminator)
 *   u32 entryCount
 *   entryCount x { u32 nameLen, UTF-8 name, u32 offset (relative to the data start), u32 size }
 *   data
 *
 * No checksum, no signature. Ported from the experiment's Converter.java, which follows
 * MacroCN/we-mpkg src/pkgformat.js (MIT) and the entry order of ChEnLeo-7/WallHub2.0-For-Android
 * MpkgFormat.kt (MIT).
 */

/** One entry: [offset] counts from [Pkg.dataStart]. */
data class PkgEntry(val name: String, val offset: Long, val size: Long)

class Pkg(val version: String, val entries: List<PkgEntry>, val dataStart: Long)

/** A file that is not a package this code understands (plain words for the result). */
class PkgFormatException(message: String) : IOException(message)

object PkgFormat {
    /** The container version the device-proven files carry. */
    const val MOBILE_MAGIC = "PKGM0020"
    private const val MAX_ENTRIES = 200_000
    private const val MAX_NAME = 8192

    fun read(f: RandomAccessFile): Pkg {
        val ver = readSized(f)
        if (!ver.matches(Regex("PKG[VM][0-9]{4}"))) throw PkgFormatException("not a Wallpaper Engine package (version \"${ver.take(16)}\")")
        val n = readI32(f)
        if (n < 0 || n > MAX_ENTRIES) throw PkgFormatException("bad entry count $n")
        val list = ArrayList<PkgEntry>(n)
        repeat(n) {
            val name = readSized(f)
            val off = readI32(f).toLong() and 0xffffffffL
            val size = readI32(f).toLong() and 0xffffffffL
            list += PkgEntry(name, off, size)
        }
        val ds = f.filePointer
        for (e in list) {
            if (ds + e.offset + e.size > f.length()) throw PkgFormatException("entry out of bounds: ${e.name}")
        }
        // Entries that share bytes would be copied once each: a small file could make a huge package.
        var end = 0L
        for (e in list.filter { it.size > 0 }.sortedBy { it.offset }) {
            if (e.offset < end) throw PkgFormatException("entries overlap: ${e.name}")
            end = e.offset + e.size
        }
        return Pkg(ver, list, ds)
    }

    fun read(file: File): Pkg = RandomAccessFile(file, "r").use { read(it) }

    fun readEntry(f: RandomAccessFile, p: Pkg, e: PkgEntry): ByteArray {
        val b = ByteArray(Math.toIntExact(e.size))
        f.seek(p.dataStart + e.offset)
        f.readFully(b)
        return b
    }

    private fun readSized(f: RandomAccessFile): String {
        val n = readI32(f)
        if (n < 0 || n > MAX_NAME) throw PkgFormatException("bad string length $n")
        val b = ByteArray(n)
        f.readFully(b)
        return String(b, Charsets.UTF_8)
    }

    private fun readI32(f: RandomAccessFile): Int {
        val b0 = f.read()
        val b1 = f.read()
        val b2 = f.read()
        val b3 = f.read()
        if ((b0 or b1 or b2 or b3) < 0) throw EOFException()
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    /**
     * An entry name that must not go into a package: empty, absolute (`/x`, `\x`, `C:x`), with a
     * `..` segment, or with a NUL. The converter never uses names as paths, but the importing app might.
     */
    fun unsafeName(name: String): Boolean =
        name.isEmpty() || '\u0000' in name || name[0] == '/' || name[0] == '\\' ||
            (name.length >= 2 && name[1] == ':' && name[0].isLetter()) ||
            name.split('/', '\\').any { it == ".." }

    /** Lower-case extension of an entry name ("" when none). */
    fun extension(name: String): String {
        val lower = name.lowercase(Locale.ROOT)
        return if ('.' in lower) lower.substring(lower.lastIndexOf('.') + 1) else ""
    }
}

/** An output entry: a slice of [file] (the source pkg copied unchanged, or a spooled temp file). */
data class OutEntry(val name: String, val file: File, val srcOffset: Long, val size: Long)

/** Writes `.mpkg` containers: to `.<name>.part` next to the target first, renamed when complete. */
object MpkgWriter {
    /** Case-insensitive by path, ties by the exact path (WallHub2.0 MpkgWriter, MIT). */
    val ORDER: Comparator<OutEntry> = compareBy<OutEntry> { it.name.lowercase(Locale.ROOT) }.thenBy { it.name }

    /** The temporary file [out] is written to before it gets its real name. */
    fun partFile(out: File): File = File(out.parentFile, ".${out.name}.part")

    /**
     * Writes [entries] (sorted here) into [out]. Nothing is at [out] until the whole file was
     * written and synced; an existing [out] is replaced only then. [checkCancelled] runs between
     * buffers and may throw to stop; the part file is removed on any failure.
     */
    fun write(entries: List<OutEntry>, out: File, magic: String = PkgFormat.MOBILE_MAGIC, checkCancelled: () -> Unit = {}) {
        require(magic.matches(Regex("PKGM[0-9]{4}"))) { "bad magic $magic" }
        val sorted = entries.sortedWith(ORDER)
        val tmp = partFile(out)
        try {
            FileOutputStream(tmp).use { fos ->
                val os = BufferedOutputStream(fos, 1 shl 20)
                val mb = magic.toByteArray(Charsets.US_ASCII)
                writeI32(os, mb.size)
                os.write(mb)
                writeI32(os, sorted.size)
                var off = 0L
                for (o in sorted) {
                    val nb = o.name.toByteArray(Charsets.UTF_8)
                    writeI32(os, nb.size)
                    os.write(nb)
                    if (off > 0xffffffffL || o.size > 0xffffffffL) throw IOException("the package would exceed the format's 4 GB limit")
                    writeI32(os, off.toInt())
                    writeI32(os, o.size.toInt())
                    off += o.size
                }
                val buf = ByteArray(1 shl 20)
                for (o in sorted) {
                    RandomAccessFile(o.file, "r").use { input ->
                        input.seek(o.srcOffset)
                        var left = o.size
                        while (left > 0) {
                            checkCancelled()
                            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n <= 0) throw EOFException(o.name)
                            os.write(buf, 0, n)
                            left -= n
                        }
                    }
                }
                os.flush()
                // On disk before the rename, so a power cut never leaves a half file under the real name.
                fos.fd.sync()
            }
            Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
            syncDir(out.absoluteFile.parentFile)
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    /** Puts the rename on disk too (a power cut could otherwise bring the old file back). Best effort: not every file system allows it. */
    private fun syncDir(dir: File?) {
        if (dir == null) return
        try {
            java.nio.channels.FileChannel.open(dir.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) }
        } catch (_: Exception) {
            // not supported here (e.g. some FUSE storage); the file itself was synced
        }
    }

    internal fun writeI32(os: OutputStream, v: Int) {
        os.write(v)
        os.write(v ushr 8)
        os.write(v ushr 16)
        os.write(v ushr 24)
    }
}

/** Little-endian helpers shared by the TEX code. */
internal object Le {
    fun i32(b: ByteArray, p: Int): Int =
        (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8) or ((b[p + 2].toInt() and 0xff) shl 16) or ((b[p + 3].toInt() and 0xff) shl 24)

    fun bytes(v: Int): ByteArray = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())

    /** ASCII with a terminating zero. */
    fun cstr(s: String): ByteArray {
        val a = s.toByteArray(Charsets.US_ASCII)
        return a.copyOf(a.size + 1)
    }
}
