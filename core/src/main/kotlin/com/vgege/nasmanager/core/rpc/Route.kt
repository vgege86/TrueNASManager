package com.vgege.nasmanager.core.rpc

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One of the ways to get to a NAS. @param pinnedSha256 as in [RpcClient.connect]. */
class Route(val host: String, val port: Int, val pinnedSha256: String?)

/** None of them got there, [cause] being what matters the most and [index] the one it is of. */
class NoRouteException(val index: Int, override val cause: Exception) : IOException(cause)

/** How long the first one has to itself. */
private const val HEAD_START_MILLIS = 1_500L

/** By whichever of them answers, rather the first. Gives which one it was. */
suspend fun connectByAny(routes: List<Route>): Pair<Int, RpcClient> = coroutineScope {
    val results = Channel<Pair<Int, Result<RpcClient>>>(Channel.UNLIMITED)
    val firstFailed = CompletableDeferred<Unit>()
    val attempts = routes.mapIndexed { index, route ->
        launch {
            if (index > 0) withTimeoutOrNull(HEAD_START_MILLIS) { firstFailed.await() }
            val result = try {
                Result.success(RpcClient.connect(route.host, route.port, route.pinnedSha256))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (index == 0) firstFailed.complete(Unit)
                Result.failure(e)
            }
            results.trySend(index to result)
        }
    }
    val failures = sortedMapOf<Int, Exception>()
    repeat(routes.size) {
        val (index, result) = results.receive()
        val client = result.getOrNull()
        if (client != null) {
            attempts.forEach { it.cancelAndJoin() }
            // The other may have got there at the same time.
            while (true) (results.tryReceive().getOrNull() ?: break).second.getOrNull()?.close()
            return@coroutineScope index to client
        }
        failures[index] = result.exceptionOrNull() as Exception
    }
    // One that only lacks being accepted is the way in.
    val (index, cause) = failures.entries.firstOrNull { (it.value as? UntrustedCertificateException)?.changed == false }
        ?: failures.entries.firstOrNull { it.value is UntrustedCertificateException } ?: failures.entries.first()
    throw NoRouteException(index, cause)
}
