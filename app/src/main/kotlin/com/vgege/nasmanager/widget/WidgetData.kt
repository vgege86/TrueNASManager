package com.vgege.nasmanager.widget

import android.content.Context
import androidx.core.content.edit
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.RpcException
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.describe
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.ui.plainText
import com.vgege.nasmanager.watch.Watched
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PoolSummary(val name: String, val healthy: Boolean, val used: Float?, val free: Long?)

@Serializable
data class AppSummary(val name: String, val state: String, val outdated: Boolean)

/**
 * What a widget shows. Nothing here opens the NAS, so it is kept without encrypting.
 *
 * @param warnings the alerts that are more than information, by their id.
 * @param at when it was true, or 0 if it has never been known.
 * @param failure why it could not be brought up to date, if that is the case.
 */
@Serializable
data class WidgetData(
    val pools: List<PoolSummary> = emptyList(),
    val alerts: List<String> = emptyList(),
    val warnings: Map<String, String> = emptyMap(),
    val at: Long = 0,
    val failure: String? = null,
    /** Or null if they have not been asked for, or may not be seen. */
    val apps: List<AppSummary>? = null,
)

/** What each widget is of, and what is known of each NAS without opening the app. */
class WidgetStore(context: Context) {
    private val preferences = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    fun server(widget: Int): String? = preferences.getString("server$widget", null)
    fun setServer(widget: Int, id: String) = preferences.edit { putString("server$widget", id) }
    fun forget(widget: Int) = preferences.edit { remove("server$widget") }

    fun data(server: String): WidgetData =
        preferences.getString("data$server", null)?.let { runCatching { Json.decodeFromString<WidgetData>(it) }.getOrNull() } ?: WidgetData()

    fun setData(server: String, data: WidgetData) = preferences.edit { putString("data$server", Json.encodeToString(data)) }

    fun watched(server: String): Watched =
        preferences.getString("watched$server", null)?.let { runCatching { Json.decodeFromString<Watched>(it) }.getOrNull() } ?: Watched()

    /** @param watched null to start afresh. */
    fun setWatched(server: String, watched: Watched?) =
        preferences.edit { if (watched == null) remove("watched$server") else putString("watched$server", Json.encodeToString(watched)) }

    /** Leaves nothing behind of the servers that are no longer looked at. */
    fun keepOnly(servers: Set<String>) = preferences.edit {
        for (kind in listOf("data", "watched")) {
            preferences.all.keys.filter { it.startsWith(kind) && it.removePrefix(kind) !in servers }.forEach(::remove)
        }
    }
}

/** Asks the NAS, and for its [apps] only if they are to be shown. When it cannot be reached, what was known stays, with the reason. */
suspend fun summary(server: Server, last: WidgetData, apps: Boolean = false): WidgetData {
    var rpc: RpcClient? = null
    return try {
        withTimeout(30_000) {
            rpc = RpcClient.connect(server.host, server.port, server.certificateSha256)
            val api = TrueNasApi(rpc, readOnly = true)
            api.login(server.username, server.apiKey)
            val alerts = api.alerts().filter { !it.dismissed }
            WidgetData(
                pools = api.pools().map { status ->
                    PoolSummary(status.pool.name, status.pool.healthy, status.space?.fraction, status.space?.available)
                },
                alerts = alerts.map { plainText(it.message) },
                warnings = alerts.filter { it.severity >= 2 }.associate { it.uuid to plainText(it.message) },
                at = System.currentTimeMillis(),
                // Without permission for them, or with the apps not set up, the rest is still good.
                apps = if (!apps) null else try {
                    api.apps().map { AppSummary(it.title, it.state, it.upgradeAvailable) }
                } catch (_: RpcException) {
                    null
                },
            )
        }
    } catch (_: TimeoutCancellationException) {
        last.copy(failure = tr(R.string.the_nas_is_not_responding))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        last.copy(failure = describe(e))
    } finally {
        rpc?.close()
    }
}
