package weworkshop.cli

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Makes zstd-jni loadable under Termux.
 *
 * Termux's OpenJDK is built against Android's libc (bionic). zstd-jni's own loader picks
 * /linux/aarch64/libzstd-jni-*.so from its jar, which is built for glibc and fails with
 * `library "libpthread.so.0" not found`. The fat jar therefore also carries the arm64 .so
 * from zstd-jni's Android AAR (see cli/build.gradle.kts). On Android we copy that file to
 * our data dir and point zstd-jni at it with its documented `ZstdNativePath` property.
 * On a normal glibc Linux/Windows/macOS JVM nothing changes.
 */
object NativeLibs {
    private const val ZSTD_VERSION = "1.5.7-6" // must match libs.versions.toml
    private const val RESOURCE = "/native/android-arm64/libzstd-jni-$ZSTD_VERSION.so"

    /** True when the JVM runs on Android's libc (Termux), not glibc. */
    val isBionic: Boolean
        get() = File("/system/bin/linker64").exists() || File("/system/bin/linker").exists()

    /** Returns a short description of what was set up, for the log. */
    fun setUpZstd(dataDir: File): String {
        System.getProperty("ZstdNativePath")?.let { return "zstd: using -DZstdNativePath=$it" }
        if (!isBionic) return "zstd: using zstd-jni's bundled library"
        if (System.getProperty("os.arch") != "aarch64") {
            return "zstd: no Android build bundled for ${System.getProperty("os.arch")}; zstd chunks will fail"
        }
        val bytes = NativeLibs::class.java.getResourceAsStream(RESOURCE)?.use { it.readBytes() }
            ?: return "zstd: $RESOURCE missing from the jar; zstd chunks will fail"

        val dir = File(dataDir, "native").apply { mkdirs() }
        val target = File(dir, "libzstd-jni-$ZSTD_VERSION.so")
        if (!target.isFile || !target.readBytes().contentEquals(bytes)) {
            val tmp = File.createTempFile("zstd", ".tmp", dir)
            tmp.writeBytes(bytes)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
        System.setProperty("ZstdNativePath", target.absolutePath)
        return "zstd: using Android arm64 build ${target.absolutePath}"
    }
}
