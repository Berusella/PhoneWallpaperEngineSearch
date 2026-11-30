package weworkshop.steam

import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.handlers.steamunifiedmessages.callback.ServiceMethodResponse
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackMsg
import `in`.dragonbra.javasteam.types.AsyncJobSingle
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.CancellationException

/** Steam answered a unified-service call with a result other than OK (e.g. AccessDenied). */
class SteamServiceException(val result: EResult, what: String) : IOException("Steam refused to $what: $result")

/**
 * Suspends until the job's answer arrives. JavaSteam's own job timeout is set to [timeoutMs]
 * too, so its bookkeeping drops the job at about the same time. Cancelling the coroutine
 * cancels the future. A timeout or a job dropped by a disconnect becomes an IOException.
 */
suspend fun <T : CallbackMsg> AsyncJobSingle<T>.awaitWithin(timeoutMs: Long, what: String): T {
    timeout = timeoutMs
    val future = toFuture()
    return try {
        withTimeout(timeoutMs + 1_000) { future.await() }
    } catch (e: TimeoutCancellationException) {
        future.cancel(true)
        throw IOException("no answer from Steam within ${timeoutMs / 1000}s when trying to $what")
    } catch (e: CancellationException) {
        // JavaSteam cancels pending jobs on a disconnect. If this coroutine itself was
        // cancelled, ensureActive() rethrows that instead.
        currentCoroutineContext().ensureActive()
        throw IOException("request to $what was dropped (connection lost?)", e)
    } catch (e: `in`.dragonbra.javasteam.steam.steamclient.AsyncJobFailedException) {
        throw IOException("request to $what failed (no valid answer, or disconnected)", e)
    }
}

/** [awaitWithin] for a unified-service call; throws [SteamServiceException] unless the result is OK. */
suspend fun <B : com.google.protobuf.GeneratedMessage.Builder<B>> AsyncJobSingle<ServiceMethodResponse<B>>.awaitOk(
    timeoutMs: Long,
    what: String,
): B {
    val response = awaitWithin(timeoutMs, what)
    if (response.result != EResult.OK) throw SteamServiceException(response.result, what)
    return response.body
}
