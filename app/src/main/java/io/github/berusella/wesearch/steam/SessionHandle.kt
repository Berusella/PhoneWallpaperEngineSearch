package io.github.berusella.wesearch.steam

import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration
import weworkshop.steam.AuthListener
import weworkshop.steam.CmCatalog
import weworkshop.steam.CredentialsAuthFlow
import weworkshop.steam.LogOnOutcome
import weworkshop.steam.SteamSession
import weworkshop.steam.WorkshopCatalog
import weworkshop.steam.WorkshopDownloader
import weworkshop.steam.WorkshopItemInfo
import java.io.Closeable
import java.io.File
import java.util.concurrent.CompletableFuture

/**
 * One Steam connection as [SteamConnection] sees it. The real one wraps [SteamSession]; JVM
 * tests use a scripted fake. Blocking methods run on an IO thread (runInterruptible).
 */
interface SessionHandle : Closeable {
    fun connect(timeoutSec: Long)
    fun logOnAnonymous(timeoutSec: Long): LogOnOutcome
    fun logOnWithToken(accountName: String, refreshToken: String, timeoutSec: Long): LogOnOutcome
    fun awaitLicenses(timeoutSec: Long): List<License>
    val isLoggedOn: Boolean

    /** Completes with true when we closed the connection, false when Steam or the network did. */
    fun whenDisconnected(): CompletableFuture<Boolean>

    /** Workshop queries on this connection (no Web API key). */
    val catalog: WorkshopCatalog

    /** The password sign-in (Steam Guard) on this connection. */
    fun credentialsFlow(username: String, password: CharArray, deviceName: String, preferCode: Boolean, listener: AuthListener): CredentialsAuthFlow

    /** Workshop item details (PublishedFile.GetDetails); null when Steam returns no entry. Blocking. */
    fun workshopItemInfo(appId: Int, pubFileId: Long): WorkshopItemInfo?

    /** Downloads one Workshop item on this connection with [WorkshopDownloader]; never throws except for cancellation. Blocking. */
    fun downloadWorkshopItem(
        appId: Int,
        pubFileId: Long,
        outputDir: File,
        licenses: List<License>,
        stallTimeoutSec: Long,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
        out: (String) -> Unit,
        onError: (String, Throwable) -> Unit,
    ): WorkshopDownloader.Result
}

fun interface SessionFactory {
    fun create(): SessionHandle
}

/** [SessionHandle] over a real [SteamSession]. */
class SteamSessionHandle(log: (String) -> Unit, configuration: SteamConfiguration?) : SessionHandle {
    private val steam = SteamSession(configuration, log)
    override val catalog: WorkshopCatalog by lazy { CmCatalog(steam) }

    override fun connect(timeoutSec: Long) = steam.connect(timeoutSec)
    override fun logOnAnonymous(timeoutSec: Long) = steam.logOnAnonymous(timeoutSec)
    override fun logOnWithToken(accountName: String, refreshToken: String, timeoutSec: Long) =
        steam.logOnWithRefreshToken(accountName, refreshToken, timeoutSec, loginId = SteamConnection.LOGIN_ID)
    override fun awaitLicenses(timeoutSec: Long): List<License> = steam.awaitLicenses(timeoutSec)
    override val isLoggedOn: Boolean get() = steam.isLoggedOn
    override fun whenDisconnected(): CompletableFuture<Boolean> = steam.whenDisconnected()
    override fun credentialsFlow(username: String, password: CharArray, deviceName: String, preferCode: Boolean, listener: AuthListener) =
        steam.credentialsFlow(username, password, deviceName, preferCode, listener)
    override fun workshopItemInfo(appId: Int, pubFileId: Long) = steam.getWorkshopItemInfo(appId, pubFileId)
    override fun downloadWorkshopItem(
        appId: Int,
        pubFileId: Long,
        outputDir: File,
        licenses: List<License>,
        stallTimeoutSec: Long,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
        out: (String) -> Unit,
        onError: (String, Throwable) -> Unit,
    ) = WorkshopDownloader(steam, out, onError).download(appId, pubFileId, outputDir, licenses, stallTimeoutSec, isCancelled, onProgress)
    override fun close() = steam.close()
}

/** Where the refresh token lives: [TokenStore] in the app, a map in tests. */
/**
 * The saved login is definitely unusable: damaged file, wrong format, the Keystore key is
 * missing or invalidated, or the GCM tag doesn't match. Only this deletes it; any other
 * exception from [LoginStore.load] is treated as passing (review A-4).
 */
class CorruptLoginException(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)

interface LoginStore {
    fun exists(): Boolean

    /**
     * Null when nothing is saved. Throws [CorruptLoginException] when the saved login is
     * definitely unusable, and other exceptions for failures that may pass (Keystore busy, I/O).
     */
    fun load(): SavedLogin?
    fun save(login: SavedLogin)
    fun delete()
}

class KeystoreLoginStore(private val store: TokenStore) : LoginStore {
    override fun exists() = store.exists()
    override fun load() = store.load()
    override fun save(login: SavedLogin) = store.save(login)
    override fun delete() = store.delete()
}
