package com.vgege.nasmanager.data

import android.content.Context
import androidx.core.content.edit
import com.vgege.nasmanager.core.ssh.SmartReport
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What was wrong with a disk on a [day] since 1970. Those it does not tell of are null. @param testFailed the last one it did. */
@Serializable
data class SmartDay(val day: Long, val reallocated: Long? = null, val pending: Long? = null, val unreadable: Long? = null, val cableErrors: Long? = null, val testFailed: Boolean = false) {
    constructor(day: Long, report: SmartReport) : this(day, report.reallocated, report.pending, report.unreadable, report.cableErrors, report.lastTest == false)

    val counts get() = listOf(reallocated, pending, unreadable, cableErrors)
}

/**
 * How much worse a disk is than on the [since] day. What matters is not how many there are, but that there are more.
 *
 * @param now the last that is known.
 */
data class SmartGrowth(val since: Long, val now: SmartDay, val reallocated: Long, val pending: Long, val unreadable: Long, val cableErrors: Long) {
    val worse get() = reallocated > 0 || pending > 0 || unreadable > 0 || cableErrors > 0
}

/** Against the oldest of the last month. Null while there is nothing to compare with. */
fun growth(days: List<SmartDay>): SmartGrowth? {
    val now = days.maxByOrNull { it.day } ?: return null
    val before = days.filter { it.day < now.day && it.day >= now.day - 30 }.minByOrNull { it.day } ?: return null
    val more = now.counts.zip(before.counts) { new, old -> if (new == null || old == null) 0 else new - old }
    return SmartGrowth(before.day, now, more[0], more[1], more[2], more[3])
}

/** TrueNAS does not keep the health of the disks either. Each one goes by its serial number, as the names change. */
class SmartStore(context: Context) {
    private val preferences = context.getSharedPreferences("smart", Context.MODE_PRIVATE)

    fun of(server: String): Map<String, List<SmartDay>> =
        preferences.getString(server, null)?.let { runCatching { Json.decodeFromString<Map<String, List<SmartDay>>>(it) }.getOrNull() }.orEmpty()

    fun add(server: String, serial: String, day: SmartDay): Unit = synchronized(LOCK) {
        // Without it, two of them would be taken for the same.
        if (serial.isEmpty()) return@synchronized
        val known = of(server)
        val days = (known[serial].orEmpty().filter { it.day != day.day } + day).takeLast(KEPT)
        preferences.edit { putString(server, Json.encodeToString(known + (serial to days))) }
    }

    /** Whether the disks of a NAS were already looked at on a [day], and if not, takes them as such. */
    fun claim(server: String, day: Long): Boolean = synchronized(LOCK) {
        val key = "$LOOKED$server"
        if (preferences.getLong(key, 0) == day) return@synchronized false
        preferences.edit { putLong(key, day) }
        true
    }

    fun keepOnly(servers: Set<String>) = preferences.edit { preferences.all.keys.filter { it.removePrefix(LOOKED) !in servers }.forEach(::remove) }

    private companion object {
        const val KEPT = 120
        const val LOOKED = "looked "
        val LOCK = Any()
    }
}
