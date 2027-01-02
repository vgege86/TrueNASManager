package com.vgege.nasmanager.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How full a pool was. @param day since 1970. */
@Serializable
data class Usage(val day: Long, val used: Long)

/** When a pool will be full, if it goes on as it has. */
sealed interface Forecast {
    /** Too soon to tell. @param days until it can be. */
    data class Learning(val days: Int) : Forecast

    /** It does not grow, or so little that it does not matter. */
    data object Steady : Forecast

    /** @param weekly how much it grows, in bytes. */
    data class Full(val days: Long, val weekly: Long) : Forecast
}

private const val LEARNING_DAYS = 7

/** Long enough to forget what was deleted or copied once. */
private const val LOOKED_DAYS = 60
private const val KEPT = 90
private const val TOO_FAR_DAYS = 3_650

/** By the line that is closest to all of them. */
fun forecast(usage: List<Usage>, available: Long, today: Long): Forecast {
    val recent = usage.filter { it.day > today - LOOKED_DAYS }.sortedBy { it.day }
    val span = if (recent.isEmpty()) 0 else (today - recent.first().day).toInt()
    if (span < LEARNING_DAYS || recent.size < 3) return Forecast.Learning((LEARNING_DAYS - span).coerceAtLeast(1))
    val day = recent.map { it.day.toDouble() }.average()
    val used = recent.map { it.used.toDouble() }.average()
    val daily = recent.sumOf { (it.day - day) * (it.used - used) } / recent.sumOf { (it.day - day) * (it.day - day) }
    if (daily <= 0 || available / daily > TOO_FAR_DAYS) return Forecast.Steady
    return Forecast.Full((available / daily).toLong(), (daily * 7).toLong())
}

/** With what is known today, in place of what was known before of this same day. */
fun List<Usage>.with(today: Usage) = (filter { it.day != today.day } + today).takeLast(KEPT)

/** TrueNAS does not keep how full the pools were, so the app writes it down each day it looks at them. */
class UsageStore(context: Context) {
    private val preferences = context.getSharedPreferences("usage", Context.MODE_PRIVATE)

    fun of(server: String): Map<String, List<Usage>> =
        preferences.getString(server, null)?.let { runCatching { Json.decodeFromString<Map<String, List<Usage>>>(it) }.getOrNull() }.orEmpty()

    /** @param pools the bytes used in each one. Gives all that is known of them. */
    fun add(server: String, pools: Map<String, Long>, day: Long = today()): Map<String, List<Usage>> = synchronized(LOCK) {
        val known = of(server)
        // One that is not there now may come back, as one in an external disk.
        val next = known + pools.mapValues { (name, used) -> known[name].orEmpty().with(Usage(day, used)) }
        if (next != known) preferences.edit { putString(server, Json.encodeToString(next)) }
        next
    }

    fun keepOnly(servers: Set<String>) = preferences.edit { (preferences.all.keys - servers).forEach(::remove) }

    companion object {
        /** The app and what looks at the NAS without it may write at the same time. */
        private val LOCK = Any()

        fun today() = System.currentTimeMillis() / 86_400_000
    }
}
