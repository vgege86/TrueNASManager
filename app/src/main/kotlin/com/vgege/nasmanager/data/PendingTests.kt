package com.vgege.nasmanager.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val MINUTE = 60_000L

/** A test a disk was told to do from the app, whose end is to be told. @param minutes how long it should take. */
@Serializable
data class PendingTest(val server: String, val disk: String, val long: Boolean, val start: Long, val minutes: Long) {
    /** Before it, there is no point in asking. */
    fun due(now: Long) = now >= start + (minutes + 1) * MINUTE

    /** A disk in use takes longer, but not this long. */
    fun lost(now: Long) = now > start + minutes * 4 * MINUTE + 3 * 24 * 60 * MINUTE
}

class PendingTests(context: Context) {
    private val preferences = context.getSharedPreferences("tests", Context.MODE_PRIVATE)

    fun all(): List<PendingTest> = preferences.getString("all", null)?.let { runCatching { Json.decodeFromString<List<PendingTest>>(it) }.getOrNull() }.orEmpty()

    fun add(test: PendingTest) = change { all -> all.filterNot { it.server == test.server && it.disk == test.disk } + test }
    fun remove(server: String, disk: String) = change { all -> all.filterNot { it.server == server && it.disk == disk } }
    fun keepOnly(servers: Set<String>) = change { all -> all.filter { it.server in servers } }

    private fun change(how: (List<PendingTest>) -> List<PendingTest>): Unit = synchronized(LOCK) {
        val old = all()
        val new = how(old)
        if (new != old) preferences.edit { putString("all", Json.encodeToString(new)) }
    }

    private companion object {
        /** The app and what looks at the NAS without it may write at the same time. */
        val LOCK = Any()
    }
}
