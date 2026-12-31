package com.vgege.nasmanager.core.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

enum class Period(val seconds: Long) { HOUR(3_600), DAY(86_400), WEEK(604_800), MONTH(2_592_000) }

/**
 * What TrueNAS keeps the history of.
 *
 * @param columns how the names of the columns that matter start; none for the only one there is.
 * @param factor from the unit of TrueNAS to percent, degrees, bytes, or bytes per second.
 * @param zeros whether a zero is a value, and not the lack of one.
 */
enum class GraphKind(val graph: String, val columns: List<String> = emptyList(), val factor: Double = 1.0, val zeros: Boolean = true) {
    CPU("cpu", listOf("cpu")),
    CPU_TEMPERATURE("cputemp", zeros = false),
    MEMORY("memory"),
    ARC("arcsize"),
    /** In kilobits. */
    NETWORK("interface", listOf("received", "sent"), 125.0),
    /** In kibibytes. */
    DISK("disk", listOf("read", "writ"), 1024.0),
    DISK_TEMPERATURE("disktemp", zeros = false),
}

/** @param points the average of each stretch of time, null where nothing is known. */
class Series(val points: List<Float?>, val average: Double, val highest: Double)

/**
 * @param of which disk or interface, as TrueNAS calls it.
 * @param start epoch seconds, as [end].
 */
class History(val of: String, val start: Long, val end: Long, val series: List<Series>) {
    /** The moment in the middle of a stretch, in epoch milliseconds. */
    fun time(index: Int): Long = (start * 1000 + (end - start) * 1000.0 * (index + 0.5) / POINTS).toLong()

    companion object {
        /** As many as a phone can show apart. */
        const val POINTS = 120
    }
}

internal fun parseHistory(kind: GraphKind, answer: JsonObject): History? {
    fun seconds(key: String) = (answer[key] as? JsonPrimitive)?.longOrNull
    val start = seconds("start") ?: return null
    val end = seconds("end")?.takeIf { it > start } ?: return null
    val legend = (answer["legend"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
    val rows = (answer["data"] as? JsonArray).orEmpty().filterIsInstance<JsonArray>()
    val time = legend.indexOf("time").coerceAtLeast(0)
    // Without a column of its own for the whole, each one is a part, such as a core, and they are averaged.
    val columns = if (kind.columns.isEmpty()) {
        listOf(legend.indices.filter { it != time })
    } else {
        kind.columns.map { name ->
            val exact = legend.indexOf(name)
            if (exact >= 0) listOf(exact) else legend.indices.filter { it != time && legend[it].startsWith(name) }
        }
    }
    val series = columns.map { indices ->
        val sums = DoubleArray(History.POINTS)
        val counts = IntArray(History.POINTS)
        var highest = Double.NEGATIVE_INFINITY
        for (row in rows) {
            val at = (row.getOrNull(time) as? JsonPrimitive)?.doubleOrNull ?: continue
            if (at < start || at > end) continue
            val values = indices.mapNotNull { (row.getOrNull(it) as? JsonPrimitive)?.doubleOrNull }.filter { kind.zeros || it > 0 }
            if (values.isEmpty()) continue
            val value = values.average() * kind.factor
            val slot = ((at - start) / (end - start) * History.POINTS).toInt().coerceAtMost(History.POINTS - 1)
            sums[slot] += value
            counts[slot]++
            highest = maxOf(highest, value)
        }
        val known = counts.sum()
        if (known == 0) return null
        Series(List(History.POINTS) { if (counts[it] == 0) null else (sums[it] / counts[it]).toFloat() }, sums.sum() / known, highest)
    }
    return History((answer["identifier"] as? JsonPrimitive)?.contentOrNull ?: kind.graph, start, end, series)
}
