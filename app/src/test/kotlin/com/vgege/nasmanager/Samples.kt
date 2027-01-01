package com.vgege.nasmanager

import com.vgege.nasmanager.core.api.BackupKind
import com.vgege.nasmanager.core.api.BackupTask
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.Machine
import com.vgege.nasmanager.core.api.NasGroup
import com.vgege.nasmanager.core.api.NasService
import com.vgege.nasmanager.core.api.NasUser
import com.vgege.nasmanager.core.api.Network
import com.vgege.nasmanager.core.api.NetworkInterface
import com.vgege.nasmanager.core.api.NetworkSettings
import com.vgege.nasmanager.core.api.Retention
import com.vgege.nasmanager.core.api.Schedule
import com.vgege.nasmanager.core.api.Share
import com.vgege.nasmanager.core.api.ShareKind
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.ui.MachineAction
import com.vgege.nasmanager.ui.MachineActions

/** What the administration screens show in the tests. */
object Samples {
    val datasets = listOf(
        Dataset("tank", false, 1, 1, "/mnt/tank"), Dataset("tank/fotos", false, 1, 1, "/mnt/tank/fotos"), Dataset("tank/disco", true, 1, 1),
    )
    val shares = mapOf(
        ShareKind.SMB to Section(
            listOf(
                Share(ShareKind.SMB, 1, "Fotos", "/mnt/tank/fotos", "De la familia", enabled = true, readOnly = false, locked = false),
                Share(ShareKind.SMB, 2, "archivo", "/mnt/tank/archivo", "", enabled = false, readOnly = true, locked = false),
            ),
        ),
        ShareKind.NFS to Section(listOf(Share(ShareKind.NFS, 1, "media", "/mnt/tank/media", "", true, true, false))),
    )
    val services = listOf(NasService(1, "cifs", true, "RUNNING"), NasService(2, "nfs", false, "STOPPED"))
    val users = listOf(
        NasUser(1, 0, "root", builtin = true, immutable = true, roles = listOf("FULL_ADMIN")),
        NasUser(70, 950, "demo", "Demo", groups = listOf(40), roles = listOf("FULL_ADMIN")),
        NasUser(71, 3000, "marta", "Marta Ruiz", smb = true, groups = listOf(90, 50)),
        NasUser(72, 3001, "invitado", "Invitado", smb = true, locked = true, groups = listOf(90)),
    )
    val groups = listOf(
        NasGroup(40, 544, "builtin_administrators", builtin = true), NasGroup(90, 545, "builtin_users", builtin = true),
        NasGroup(50, 3100, "familia"), NasGroup(51, 3101, "trabajo"),
    )
    private const val LAST = 1_761_050_000_000
    val snapshots = BackupTask(
        BackupKind.SNAPSHOT, 1, "tank/fotos", "tank/fotos", "", Schedule(hour = "0"), true, BackupTask.State.DONE, LAST, null, null,
        retention = Retention(2, "WEEK"),
    )
    val replication = BackupTask(
        BackupKind.REPLICATION, 1, "Al NAS viejo", "tank/fotos", "viejo/fotos", null, true, BackupTask.State.FAILED, LAST, "Connection refused.", null,
    )
    val cloud = BackupTask(
        BackupKind.CLOUD_SYNC, 1, "Documentos a la nube", "/mnt/tank/documentos", "Backblaze: copias/documentos", Schedule(hour = "2", dow = "sun"),
        true, BackupTask.State.RUNNING, LAST, null, 42.0, "SYNC", jobId = 9,
    )
    val backups = Section(
        mapOf(
            BackupKind.SNAPSHOT to Section(listOf(snapshots)), BackupKind.REPLICATION to Section(listOf(replication)),
            BackupKind.CLOUD_SYNC to Section(listOf(cloud)), BackupKind.CLOUD_BACKUP to Section(emptyList()),
            BackupKind.RSYNC to Section(error = "Tu usuario no tiene permiso para esto"),
        ),
    )
    val network = Network(
        listOf(
            NetworkInterface("enp3s0", "", true, "1000Mb/s Twisted Pair", listOf("192.168.1.10/24", "2001:db8::10/64"), true, "aa:bb:cc:00:11:22"),
            NetworkInterface("enp4s0", "Reserva", false, "", emptyList(), false, "aa:bb:cc:00:11:23"),
        ),
        NetworkSettings("truenas", "local", nameserver1 = "1.1.1.1"), listOf("192.168.1.1"), listOf("1.1.1.1"),
    )
}

val noMachineActions = object : MachineActions {
    override fun control(machine: Machine, action: MachineAction) = Unit
    override fun createVm() = Unit
    override fun createContainer() = Unit
    override fun edit(machine: Machine) = Unit
    override fun delete(machine: Machine, withData: Boolean) = Unit
    override fun display(machine: Machine) = Unit
}
