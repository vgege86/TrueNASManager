package com.vgege.nasmanager.core.api

import com.vgege.nasmanager.core.rpc.isMac
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// Shares

enum class ShareKind(internal val namespace: String, val service: String) {
    SMB("sharing.smb", "cifs"),
    NFS("sharing.nfs", "nfs"),
}

/** @param networks who may connect over NFS; empty means everybody. */
data class Share(
    val kind: ShareKind,
    val id: Long,
    val name: String,
    val path: String,
    val comment: String,
    val enabled: Boolean,
    val readOnly: Boolean,
    val locked: Boolean,
    val networks: List<String> = emptyList(),
)

@Serializable
internal data class ShareEntry(
    val id: Long,
    val name: String? = null,
    val path: String = "",
    val comment: String = "",
    val enabled: Boolean = true,
    /** `ro` for NFS and, until 25.04, for SMB too. */
    val readonly: Boolean = false,
    val ro: Boolean = false,
    val locked: Boolean = false,
    val networks: List<String> = emptyList(),
    val hosts: List<String> = emptyList(),
) {
    fun toShare(kind: ShareKind) = Share(
        kind, id, name ?: path.substringAfterLast('/'), path, comment, enabled, readonly || ro, locked, networks + hosts,
    )
}

// Accounts

@Serializable
data class NasUser(
    val id: Long,
    val uid: Long = 0,
    val username: String,
    @SerialName("full_name") val fullName: String = "",
    val builtin: Boolean = false,
    val immutable: Boolean = false,
    val smb: Boolean = false,
    val locked: Boolean = false,
    @SerialName("password_disabled") val passwordDisabled: Boolean = false,
    /** Ids of [NasGroup], the primary one apart. */
    val groups: List<Long> = emptyList(),
    val roles: List<String> = emptyList(),
) {
    val admin get() = "FULL_ADMIN" in roles

    /** Those of the system itself, which nobody signs in with, are not worth showing. */
    val shown get() = !builtin || admin
}

@Serializable
data class NasGroup(
    val id: Long,
    val gid: Long = 0,
    val name: String,
    val builtin: Boolean = false,
    val users: List<Long> = emptyList(),
    val roles: List<String> = emptyList(),
)

// Backups

enum class BackupKind(internal val namespace: String, internal val run: String) {
    SNAPSHOT("pool.snapshottask", "run"),
    REPLICATION("replication", "run"),
    CLOUD_SYNC("cloudsync", "sync"),
    CLOUD_BACKUP("cloud_backup", "sync"),
    RSYNC("rsynctask", "run"),
}

/** @param lastRun epoch milliseconds, 0 when unknown. */
data class BackupTask(
    val kind: BackupKind,
    val id: Long,
    val name: String,
    val source: String,
    val target: String,
    /** Null when it does not run by itself. */
    val schedule: Schedule?,
    val enabled: Boolean,
    val state: State,
    val lastRun: Long,
    val error: String?,
    val percent: Double?,
    /** What it does with what the target has: SYNC deletes there what the source lacks, MOVE empties the source. */
    val transferMode: String? = null,
    val retention: Retention? = null,
    /** The job to abort, when it is running and lets itself be aborted. */
    val jobId: Long? = null,
) {
    enum class State { NEVER, RUNNING, WAITING, DONE, FAILED, ABORTED, HELD }

    val active get() = state == State.RUNNING || state == State.WAITING

    /** How many days it has been without running, if it is clearly more than it should, or null. */
    fun overdue(now: Long): Long? {
        if (!enabled || active || state == State.HELD || lastRun <= 0) return null
        val every = schedule?.days ?: return null
        // Having missed one may be because the NAS was off.
        return ((now - lastRun) / 86_400_000).takeIf { it > every * 2 }
    }
}

data class Retention(val value: Int, val unit: String)

/**
 * A computer, or a phone, with something of the NAS open through SMB.
 *
 * @param shares those it is using.
 * @param files the names of those it has open.
 */
data class SmbClient(val id: String, val user: String, val address: String, val shares: List<String>, val files: List<String>)

/** The usual cron fields. */
@Serializable
data class Schedule(
    val minute: String = "0",
    val hour: String = "*",
    val dom: String = "*",
    val month: String = "*",
    val dow: String = "*",
) {
    /** The most days there should be between two times, or null for those of only some months. */
    val days: Long? get() = when {
        month != "*" -> null
        dom != "*" -> 31
        dow != "*" -> 7
        else -> 1
    }
}

data class SnapshotPlan(val dataset: String, val recursive: Boolean, val schedule: Schedule, val retention: Retention)

@Serializable
internal data class BackupEntry(
    val id: Long,
    val enabled: Boolean = true,
    val schedule: Schedule? = null,
    val job: Job? = null,
    /** An object, or missing for those that only have a job. */
    val state: JsonElement? = null,
    // Snapshot tasks
    val dataset: String? = null,
    @SerialName("lifetime_value") val lifetimeValue: Int? = null,
    @SerialName("lifetime_unit") val lifetimeUnit: String? = null,
    // Replication
    val name: String? = null,
    val auto: Boolean = true,
    @SerialName("source_datasets") val sources: List<String> = emptyList(),
    @SerialName("target_dataset") val target: String = "",
    // Cloud and rsync
    val description: String? = null,
    val desc: String? = null,
    val path: String = "",
    val credentials: JsonObject? = null,
    val attributes: JsonObject? = null,
    @SerialName("transfer_mode") val transferMode: String? = null,
    val direction: String = "PUSH",
    val remotehost: String? = null,
    val remotemodule: String? = null,
    val remotepath: String = "",
) {
    fun toTask(kind: BackupKind): BackupTask {
        val status = state as? JsonObject
        val here = when (kind) {
            BackupKind.SNAPSHOT -> dataset.orEmpty()
            BackupKind.REPLICATION -> sources.joinToString()
            else -> path
        }
        val there = when (kind) {
            BackupKind.SNAPSHOT -> ""
            BackupKind.REPLICATION -> target
            BackupKind.RSYNC -> listOfNotNull(remotehost, remotemodule ?: remotepath.ifEmpty { null }).joinToString(":")
            else -> {
                val folder = listOfNotNull(attributes?.text("bucket"), attributes?.text("folder"))
                    .map { it.trim('/') }.filter { it.isNotEmpty() }.joinToString("/")
                listOfNotNull(credentials?.text("name"), folder.ifEmpty { null }).joinToString(": ")
            }
        }
        // A replication names its source and target itself; the rest tell the local side from the remote one.
        val pulls = kind != BackupKind.REPLICATION && direction == "PULL"
        val zettarepl = status?.text("state")
        return BackupTask(
            kind = kind,
            id = id,
            name = listOf(name, description, desc, dataset).firstOrNull { !it.isNullOrBlank() } ?: path,
            source = if (pulls) there else here,
            target = if (pulls) here else there,
            schedule = schedule.takeIf { auto },
            enabled = enabled,
            state = when (zettarepl ?: job?.state) {
                "RUNNING" -> BackupTask.State.RUNNING
                "WAITING" -> BackupTask.State.WAITING
                "FINISHED", "SUCCESS" -> BackupTask.State.DONE
                "ERROR", "FAILED" -> BackupTask.State.FAILED
                "ABORTED" -> BackupTask.State.ABORTED
                "HOLD" -> BackupTask.State.HELD
                else -> BackupTask.State.NEVER
            },
            lastRun = status?.get("datetime")?.let(::nasDate) ?: job?.let { it.finished.takeIf { end -> end > 0 } ?: it.started } ?: 0,
            error = if (zettarepl != null) status.text("error") ?: status.text("reason") else job?.error,
            percent = job?.takeIf { it.active }?.progress?.percent,
            transferMode = transferMode,
            retention = lifetimeValue?.let { Retention(it, lifetimeUnit.orEmpty()) },
            jobId = job?.takeIf { it.active && it.abortable }?.id,
        )
    }
}


// Network

data class NetworkInterface(
    val name: String,
    val description: String,
    val up: Boolean,
    val speed: String,
    val addresses: List<String>,
    val dhcp: Boolean,
    val mac: String,
    /** A card, and not a bridge or a group of them. */
    val physical: Boolean = false,
)

/** Empty addresses are those left to DHCP. */
@Serializable
data class NetworkSettings(
    val hostname: String = "",
    val domain: String = "",
    @SerialName("ipv4gateway") val gateway: String = "",
    val nameserver1: String = "",
    val nameserver2: String = "",
    val nameserver3: String = "",
) {
    val nameservers get() = listOf(nameserver1, nameserver2, nameserver3)
}

/** @param gateways and [nameservers] are those in use, wherever they come from. */
data class Network(
    val interfaces: List<NetworkInterface>,
    val settings: NetworkSettings,
    val gateways: List<String>,
    val nameservers: List<String>,
)

@Serializable
internal data class NetworkSummary(
    @SerialName("default_routes") val gateways: List<String> = emptyList(),
    val nameservers: List<String> = emptyList(),
)

@Serializable
internal data class InterfaceEntry(
    val name: String,
    val type: String = "",
    val description: String = "",
    @SerialName("ipv4_dhcp") val dhcp: Boolean = false,
    val state: InterfaceState = InterfaceState(),
) {
    /** Inside a group, a card borrows the address of another. */
    fun cardMac() = (state.cardMac ?: state.mac).takeIf { type == "PHYSICAL" && isMac(it) }

    fun toInterface() = NetworkInterface(
        name, description, state.link == "LINK_STATE_UP", state.speed,
        // Link-local ones (fe80::) are in every interface and say nothing.
        state.aliases.filter { it.type.startsWith("INET") && !it.address.startsWith("fe80:") }
            .map { "${it.address}/${(it.netmask as? JsonPrimitive)?.contentOrNull}" },
        dhcp, state.mac, type == "PHYSICAL",
    )
}

@Serializable
internal data class InterfaceState(
    @SerialName("link_state") val link: String = "",
    @SerialName("active_media_subtype") val speed: String = "",
    @SerialName("link_address") val mac: String = "",
    @SerialName("permanent_link_address") val cardMac: String? = null,
    val aliases: List<InterfaceAlias> = emptyList(),
)

@Serializable
internal data class InterfaceAlias(val type: String = "", val address: String = "", val netmask: JsonElement? = null)
