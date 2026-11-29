package weworkshop.cli

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Properties

/** What we keep between runs: the account name and Steam's long-lived refresh token. */
class SavedLogin(val accountName: String, val refreshToken: String) {
    override fun toString() = "SavedLogin($accountName, token=<hidden>)" // never leak the token in logs
}

/**
 * Stores the login in `<dataDir>/login.properties` with owner-only permissions
 * (directory 0700, file 0600). dataDir is ~/.local/share/we-spike unless WE_SPIKE_HOME is set.
 */
class TokenStore(val dataDir: File) {
    val file = File(dataDir, "login.properties")

    fun exists(): Boolean = file.isFile

    fun load(): SavedLogin? {
        if (!file.isFile) return null
        val p = Properties().apply { file.inputStream().use { load(it) } }
        val name = p.getProperty("account_name")?.takeIf { it.isNotBlank() } ?: return null
        val token = p.getProperty("refresh_token")?.takeIf { it.isNotBlank() } ?: return null
        return SavedLogin(name, token)
    }

    fun save(login: SavedLogin) {
        ensurePrivateDir(dataDir)
        val p = Properties().apply {
            setProperty("account_name", login.accountName)
            setProperty("refresh_token", login.refreshToken)
        }
        // Write to a 0600 temp file first, then rename over the old one.
        val tmp = Files.createTempFile(dataDir.toPath(), "login", ".tmp", PosixFilePermissions.asFileAttribute(OWNER_RW))
        try {
            Files.newOutputStream(tmp).use { p.store(it, "we-spike Steam login. Keep private.") }
            Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            Files.setPosixFilePermissions(file.toPath(), OWNER_RW)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    companion object {
        private val OWNER_RW = PosixFilePermissions.fromString("rw-------")
        private val OWNER_RWX = PosixFilePermissions.fromString("rwx------")

        fun defaultDataDir(): File =
            System.getenv("WE_SPIKE_HOME")?.takeIf { it.isNotBlank() }?.let(::File)
                ?: File(System.getProperty("user.home"), ".local/share/we-spike")

        fun ensurePrivateDir(dir: File) {
            dir.mkdirs()
            Files.setPosixFilePermissions(dir.toPath(), OWNER_RWX)
        }
    }
}
