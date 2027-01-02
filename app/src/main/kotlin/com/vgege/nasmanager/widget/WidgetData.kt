package com.vgege.nasmanager.widget

import android.content.Context
import androidx.core.content.edit
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.BackupKind
import com.vgege.nasmanager.core.api.TrueNasApi
import com.vgege.nasmanager.core.rpc.RpcClient
import com.vgege.nasmanager.core.rpc.RpcException
import com.vgege.nasmanager.data.Routes
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.connect
import com.vgege.nasmanager.data.describe
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.ui.plainText
import com.vgege.nasmanager.watch.Finding
import com.vgege.nasmanager.watch.Watched
import com.vgege.nasmanager.watch.hotDisks
import com.vgege.nasmanager.watch.overdueBackups
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** @param used a share of the whole, and [usedBytes] how much that is. */
@Serializable
data class PoolSummary(val name: String, val healthy: Boolean, val used: Float?, val free: Long?, val usedBytes: Long? = null)

@Serializable
data class AppSummary(val name: String, val state: String, val outdated: Boolean)

/**
 * What a widget shows. Nothing here opens the NAS, so it is kept without encrypting.
 *
 * @param warnings the alerts that are more than information, by their id, and the apps that have stopped by themselves.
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
    /** Which of the [warnings] cannot wait. */
    val critical: Set<String> = emptySet(),
    val disks: List<DiskName> = emptyList(),
    /** How many are set to run, or null if that is not known. */
    val backups: Int? = null,
)

@Serializable
data class DiskName(val name: String, val serial: String)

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

    /** The Monday of the last weekly summary. */
    fun week(server: String): Long? = preferences.getLong("week$server", -1).takeIf { it >= 0 }
    fun setWeek(server: String, monday: Long) = preferences.edit { putLong("week$server", monday) }

    /** Leaves nothing behind of the servers that are no longer looked at. */
    fun keepOnly(servers: Set<String>) = preferences.edit {
        for (kind in listOf("data", "watched", "week")) {
            preferences.all.keys.filter { it.startsWith(kind) && it.removePrefix(kind) !in servers }.forEach(::remove)
        }
    }
}

/** Before the name of an app, in place of the id of an alert. */
const val APP = "app:"

/** Asks the NAS, and for its [apps] only if they are to be shown or told of. When it cannot be reached, what was known stays, with the reason. */
suspend fun summary(server: Server, last: WidgetData, apps: Boolean = false): WidgetData {
    var rpc: RpcClient? = null
    return try {
        withTimeout(30_000) {
            val (route, client) = server.connect()
            rpc = client
            Routes.reached(server, route)
            val api = TrueNasApi(client, readOnly = true)
            api.login(server.username, server.apiKey)
            val alerts = api.alerts().filter { !it.dismissed }
            // Without permission for them, or with the apps not set up, the rest is still good.
            val programs = if (!apps && !server.notify) null else try {
                api.apps()
            } catch (_: RpcException) {
                null
            }
            suspend fun <T> allowed(ask: suspend () -> T): T? = try {
                if (apps || server.notify) ask() else null
            } catch (_: RpcException) {
                null
            }
            val disks = allowed { api.disks() }
            // A restricted key may see only some kinds.
            val backups = BackupKind.entries.mapNotNull { kind -> allowed { api.backupTasks(kind) } }.ifEmpty { null }?.flatten()
            fun before(finding: Finding) = last.warnings.filterKeys { Finding.of(it) == finding }
            val hot = disks?.let { hotDisks(it, last.warnings.keys) } ?: before(Finding.Hot)
            val now = System.currentTimeMillis()
            WidgetData(
                pools = api.pools().map { status ->
                    PoolSummary(status.pool.name, status.pool.healthy, status.space?.fraction, status.space?.available, status.space?.used)
                },
                alerts = alerts.map { plainText(it.message) },
                warnings = alerts.filter { it.severity >= 2 }.associate { it.uuid to plainText(it.message) } +
                    // Not knowing now does not mean that it is over.
                    (programs?.filter { it.crashed }?.associate { APP + it.name to tr(R.string.x_has_stopped_by_itself, it.title) } ?: last.warnings.filterKeys { it.startsWith(APP) }) +
                    hot + (backups?.let { overdueBackups(it, now) } ?: before(Finding.Backup)) + before(Finding.Full) + before(Finding.Smart),
                critical = alerts.filter { it.isCritical }.map { it.uuid }.toSet() + hot.keys,
                disks = disks?.map { DiskName(it.disk.name, it.disk.serial) } ?: last.disks,
                backups = backups?.count { it.enabled },
                at = now,
                apps = programs?.map { AppSummary(it.title, it.state, it.upgradeAvailable) },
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
