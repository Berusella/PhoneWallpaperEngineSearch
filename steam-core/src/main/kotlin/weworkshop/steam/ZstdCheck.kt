package weworkshop.steam

import com.github.luben.zstd.Zstd

/**
 * Steam stores most current depot chunks zstd-compressed, and JavaSteam decompresses them
 * with zstd-jni, a native library. If that library can't load, DepotDownloader 1.8.0 does
 * not report it: the decompress step dies and the download waits forever. So we try a
 * zstd round trip before starting a download and fail early with a clear message.
 *
 * zstd-jni is compileOnly here; each front end must put a working build on the classpath.
 */
object ZstdCheck {
    /** Returns null if zstd works, otherwise a message naming the missing piece. */
    fun problem(): String? = try {
        val input = ByteArray(4096) { (it % 7).toByte() }
        val packed = Zstd.compress(input)
        val unpacked = ByteArray(input.size)
        val n = Zstd.decompress(unpacked, packed)
        if (n == input.size.toLong() && unpacked.contentEquals(input)) null else "zstd round trip returned wrong data"
    } catch (e: NoClassDefFoundError) {
        "zstd-jni classes are missing from the classpath (${e.message})"
    } catch (e: UnsatisfiedLinkError) {
        "zstd-jni native library failed to load: ${e.message?.lineSequence()?.firstOrNull()}"
    } catch (e: Throwable) {
        "zstd check failed: ${e.javaClass.simpleName}: ${e.message}"
    }
}
