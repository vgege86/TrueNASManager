package com.vgege.nasmanager.data

import com.vgege.nasmanager.core.rpc.Route
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.connectByAny
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.ConcurrentHashMap

/** The ways to get to it, rather the first. The same NAS has the same certificate unless told otherwise. */
private val Server.routes get() = listOfNotNull(
    Route(host, port, certificateSha256),
    if (otherHost.isBlank()) null else Route(otherHost, otherPort, otherCertificateSha256 ?: certificateSha256),
)

/** As if its only address were the one at [index]. */
fun Server.by(index: Int) = if (index == 0 || otherHost.isBlank()) this else copy(host = otherHost, port = otherPort, certificateSha256 = otherCertificateSha256 ?: certificateSha256)

/** By whichever address answers. Gives which one it was. */
suspend fun Server.connect(): Pair<Int, RpcClient> = connectByAny(routes)

/** Which address of each NAS was the last one to answer. */
object Routes {
    private val used = ConcurrentHashMap<String, Int>()

    fun reached(server: Server, index: Int) {
        used[server.id] = index
    }

    /** With the address that works, for what is not the main connection. */
    fun of(server: Server) = server.by(used[server.id] ?: 0)

    /** TrueNAS gives those of its apps with its address at home. */
    fun url(server: Server, url: String): String {
        val now = of(server)
        if (now.host == server.host) return url
        return try {
            val uri = URI(url)
            val host = uri.host?.removeSurrounding("[", "]") ?: return url
            if (!host.equals(server.host, ignoreCase = true)) return url
            URI(uri.scheme, uri.userInfo, now.host, uri.port, uri.path, uri.query, uri.fragment).toString()
        } catch (_: URISyntaxException) {
            url
        }
    }
}
