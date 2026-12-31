package com.vgege.nasmanager.widget

import android.content.Context
import androidx.core.content.edit
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.describe
import com.vgege.nasmanager.ui.plainText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PoolSummary(val name: String, val healthy: Boolean, val used: Float?, val free: Long?)

/**
 * What a widget shows. Nothing here opens the NAS, so it is kept without encrypting.
 *
 * @param at when it was true, or 0 if it has never been known.
 * @param failure why it could not be brought up to date, if that is the case.
 */
@Serializable
data class WidgetData(
    val pools: List<PoolSummary> = emptyList(),
    val alerts: List<String> = emptyList(),
    val at: Long = 0,
    val failure: String? = null,
)

/** What each widget is of, and what is known of it. */
class WidgetStore(context: Context) {
    private val preferences = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    fun server(widget: Int): String? = preferences.getString("server$widget", null)
    fun setServer(widget: Int, id: String) = preferences.edit { putString("server$widget", id) }
    fun forget(widget: Int) = preferences.edit { remove("server$widget") }

    fun data(server: String): WidgetData =
        preferences.getString("data$server", null)?.let { runCatching { Json.decodeFromString<WidgetData>(it) }.getOrNull() } ?: WidgetData()

    fun setData(server: String, data: WidgetData) = preferences.edit { putString("data$server", Json.encodeToString(data)) }

    /** Leaves nothing behind of the servers no widget is of. */
    fun keepOnly(servers: Set<String>) = preferences.edit {
        preferences.all.keys.filter { it.startsWith("data") && it.removePrefix("data") !in servers }.forEach(::remove)
    }
}

/** Asks the NAS. When it cannot be reached, what was known stays, with the reason. */
suspend fun summary(server: Server, last: WidgetData): WidgetData {
    var rpc: RpcClient? = null
    return try {
        withTimeout(30_000) {
            rpc = RpcClient.connect(server.host, server.port, server.certificateSha256)
            val api = TrueNasApi(rpc, readOnly = true)
            api.login(server.username, server.apiKey)
            WidgetData(
                pools = api.pools().map { status ->
                    PoolSummary(status.pool.name, status.pool.healthy, status.space?.fraction, status.space?.available)
                },
                alerts = api.alerts().filter { !it.dismissed }.map { plainText(it.message) },
                at = System.currentTimeMillis(),
            )
        }
    } catch (_: TimeoutCancellationException) {
        last.copy(failure = "El NAS no responde")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        last.copy(failure = describe(e))
    } finally {
        rpc?.close()
    }
}
