package com.vgege.nasmanager.core.api

/** What a dataset is going to be used for, which decides its permissions. The names are those of TrueNAS. */
enum class DatasetPurpose { GENERIC, SMB, NFS, APPS }

/** What would go together with a dataset: shares, apps, backups… */
class Dependents(val type: String, val names: List<String>)

/** Whether there is a newer TrueNAS. */
sealed interface UpdateStatus {
    data object UpToDate : UpdateStatus

    /** @param notesUrl where its changes are described. */
    data class Available(val version: String, val notesUrl: String?) : UpdateStatus

    /** One is installed, and only a restart is missing. */
    data object RebootNeeded : UpdateStatus

    /** It could not be found out, or there is none to be offered, for this reason. */
    data class Unknown(val reason: String) : UpdateStatus
}

/** Whether a job installs an update. The second one, up to 25.04. */
val Job.updatesSystem get() = method == "update.run" || method == "update.update"

/** Whether it stopped to warn of something, and can go on if that is accepted. */
val Job.awaitsConsent get() = state == "FAILED" && error.orEmpty().startsWith("[EAGAIN]")
