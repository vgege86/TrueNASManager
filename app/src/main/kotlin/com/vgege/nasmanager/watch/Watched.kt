package com.vgege.nasmanager.watch

import kotlinx.serialization.Serializable

/**
 * What the user has already been told of a NAS, and how the last looks at it went.
 *
 * @param seen the alerts there were, or null before the first look.
 * @param network the one it was last reached from. From another, not reaching it means nothing.
 * @param failingSince when it stopped answering, or 0.
 * @param told whether the user knows that it does not answer.
 * @param outdated the apps that could be updated, or null before the first look.
 */
@Serializable
data class Watched(
    val seen: Set<String>? = null, val network: String? = null, val failingSince: Long = 0, val told: Boolean = false,
    val outdated: Set<String>? = null,
)

/**
 * What to do after looking at a NAS.
 *
 * @param fresh the ids of the alerts to notify of.
 * @param gone those of the alerts that are over, so that their notifications go.
 * @param silent whether to say that it does not answer.
 * @param back whether to take that back.
 */
class Verdict(val next: Watched, val fresh: Set<String> = emptySet(), val gone: Set<String> = emptySet(), val silent: Boolean = false, val back: Boolean = false)

/** Less may be a restart, or the Wi-Fi hiccuping. */
const val PATIENCE_MILLIS = 10 * 60_000L

/**
 * @param alerts the ids of those that matter, or null when it did not answer.
 * @param network where the phone is.
 */
fun Watched.look(alerts: Set<String>?, network: String?, now: Long): Verdict {
    if (alerts != null) {
        val known = seen
        return Verdict(
            Watched(alerts, network, outdated = outdated),
            // Those there were when it was turned on are already in the app.
            fresh = if (known == null) emptySet() else alerts - known,
            gone = known.orEmpty() - alerts,
            back = told,
        )
    }
    if (this.network == null || network != this.network) return Verdict(copy(failingSince = 0))
    val since = if (failingSince == 0L) now else failingSince
    val silent = !told && now - since >= PATIENCE_MILLIS
    return Verdict(copy(failingSince = since, told = told || silent), silent = silent)
}

/** Those that can be updated and could not before. [now] is null when it is not known. */
fun Watched.newlyOutdated(now: Set<String>?): Set<String> = if (now == null || outdated == null) emptySet() else now - outdated
