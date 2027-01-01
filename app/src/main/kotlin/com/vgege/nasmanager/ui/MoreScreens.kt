package com.vgege.nasmanager.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Dataset
import com.vgege.nasmanager.core.api.Job
import com.vgege.nasmanager.core.api.NasService
import com.vgege.nasmanager.core.api.ServiceAction
import com.vgege.nasmanager.core.api.Snapshot
import com.vgege.nasmanager.data.Section
import kotlinx.coroutines.flow.Flow
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

enum class MoreItem(val label: String, val detail: String, @DrawableRes val icon: Int) {
    Alerts("Alertas", "Avisos del NAS", R.drawable.ic_alerts),
    History("Gráficas", "CPU, memoria, red, discos y temperaturas", R.drawable.ic_chart),
    Files("Archivos", "Ver, descargar, subir y borrar", R.drawable.ic_file),
    Shares("Carpetas compartidas", "Las que se ven desde otros equipos", R.drawable.ic_folder),
    Users("Usuarios", "Cuentas, contraseñas y grupos", R.drawable.ic_person),
    Backups("Copias", "Snapshots automáticos, replicación, nube y rsync", R.drawable.ic_backup),
    Network("Red", "Interfaces, nombre, puerta de enlace y DNS", R.drawable.ic_network),
    Services("Servicios", "SMB, NFS, SSH y demás", R.drawable.ic_list),
    Datasets("Datasets", "Crear, poner cuotas y borrar", R.drawable.ic_storage),
    Snapshots("Snapshots", "Crear, restaurar y borrar", R.drawable.ic_backup),
    Jobs("Tareas", "Lo que está haciendo el NAS", R.drawable.ic_dashboard),
    Config("Guardar la configuración", "Copia de los ajustes de TrueNAS", R.drawable.ic_backup),
    Update("Actualizar TrueNAS", "Versión instalada y si hay otra nueva", R.drawable.ic_update),
    Advanced("Avanzado", "Todas las demás opciones de TrueNAS", R.drawable.ic_tune),
}

@Composable
fun MoreScreen(pendingAlerts: Int, onOpen: (MoreItem) -> Unit) {
    LazyColumn {
        items(MoreItem.entries) { item ->
            ListItem(
                headlineContent = { Text(item.label) },
                supportingContent = { Text(item.detail) },
                leadingContent = { Icon(painterResource(item.icon), null) },
                trailingContent = { if (item == MoreItem.Alerts && pendingAlerts > 0) Badge { Text("$pendingAlerts") } },
                modifier = Modifier.clickable { onOpen(item) },
            )
        }
    }
}

// Services

@Composable
fun ServicesScreen(
    services: Section<List<NasService>>,
    busy: Set<String>,
    readOnly: Boolean,
    onControl: (NasService, ServiceAction) -> Unit,
    onAutostart: (NasService, Boolean) -> Unit,
) {
    var stopping by remember { mutableStateOf<NasService?>(null) }
    ItemList(services, "No hay servicios.", key = { it.id }) { service ->
        val working = serviceKey(service) in busy
        ItemCard(
            title = serviceName(service.service),
            state = if (service.running) "En marcha" else "Detenido",
            color = if (service.running) Status.good else MaterialTheme.colorScheme.outline,
            detail = null,
            busy = working,
            buttons = {
                if (!readOnly && !working) {
                    if (service.running) {
                        OutlinedButton({ stopping = service }) { Text("Detener") }
                    } else {
                        OutlinedButton({ onControl(service, ServiceAction.START) }) { Text("Iniciar") }
                    }
                }
            },
            menu = if (readOnly || working || !service.running) emptyList() else listOf(
                MenuItem("Reiniciar") { onControl(service, ServiceAction.RESTART) },
            ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Arrancar con el NAS", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(service.enable, { onAutostart(service, it) }, enabled = !readOnly && !working)
            }
        }
    }
    stopping?.let { service ->
        Confirm(
            "Detener ${serviceName(service.service)}",
            if (service.service == "ssh") {
                "Se impedirán nuevas conexiones SSH, también desde esta app. La shell de TrueNAS seguirá funcionando."
            } else {
                "Se cortarán las conexiones que lo estén usando."
            },
            "Detener", onDismiss = { stopping = null }, onConfirm = { onControl(service, ServiceAction.STOP) },
        )
    }
}

fun serviceKey(service: NasService) = "service:${service.service}"

fun serviceName(service: String) = when (service) {
    "cifs" -> "SMB (Windows)"
    "iscsitarget" -> "iSCSI"
    "smartd" -> "S.M.A.R.T."
    "nvmet" -> "NVMe-oF"
    else -> service.uppercase()
}

// Snapshots

private sealed interface SnapshotRequest {
    data object Create : SnapshotRequest
    data class Rollback(val snapshot: Snapshot, val newer: Int) : SnapshotRequest
    data class Delete(val snapshot: Snapshot) : SnapshotRequest
    data class Clone(val snapshot: Snapshot) : SnapshotRequest
}

interface SnapshotActions {
    fun create(dataset: String, name: String, recursive: Boolean)
    fun rollback(snapshot: Snapshot, destroyNewer: Boolean)
    fun delete(snapshot: Snapshot)
    fun clone(snapshot: Snapshot, newDataset: String)
}

@Composable
fun SnapshotsScreen(
    datasets: Section<List<Dataset>>,
    snapshots: (String) -> Flow<Section<List<Snapshot>>>,
    busy: Set<String>,
    readOnly: Boolean,
    actions: SnapshotActions,
) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val dataset = chosen
    if (dataset == null) {
        ItemList(datasets, "No hay datasets.", key = { it.id }) {
            Row(
                Modifier.fillMaxWidth().clickable { chosen = it.id }.padding(start = (it.depth * 16).dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(it.name + if (it.isVolume) " (zvol)" else "", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                it.used?.let { used ->
                    Text(bytes(used), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        return
    }

    BackHandler { chosen = null }
    val section by remember(dataset) { snapshots(dataset) }.collectAsStateWithLifecycle(Section())
    var request by remember(dataset) { mutableStateOf<SnapshotRequest?>(null) }
    val working = snapshotKey(dataset) in busy
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(dataset, Modifier.weight(1f).padding(horizontal = 16.dp), style = MaterialTheme.typography.titleSmall)
            if (!readOnly) TextButton({ request = SnapshotRequest.Create }, enabled = !working) { Text("Crear snapshot") }
        }
        val list = section.value.orEmpty()
        ItemList(section, "Este dataset no tiene snapshots.", key = { it.id }) { snapshot ->
            ItemCard(
                title = snapshot.name,
                state = snapshot.used?.let(::bytes).orEmpty(),
                color = MaterialTheme.colorScheme.primary,
                detail = snapshot.created.takeIf { it > 0 }?.let(::date),
                busy = working,
                menu = if (readOnly || working) emptyList() else listOf(
                    MenuItem("Copiar a un dataset nuevo") { request = SnapshotRequest.Clone(snapshot) },
                    MenuItem("Restaurar", dangerous = true) {
                        request = SnapshotRequest.Rollback(snapshot, list.count { it.transaction > snapshot.transaction })
                    },
                    MenuItem("Borrar", dangerous = true) { request = SnapshotRequest.Delete(snapshot) },
                ),
            )
        }
    }

    val dismiss = { request = null }
    when (val current = request) {
        SnapshotRequest.Create -> CreateSnapshotDialog(dataset, dismiss) { name, recursive -> actions.create(dataset, name, recursive) }
        is SnapshotRequest.Delete -> Confirm(
            "Borrar ${current.snapshot.name}", "Ya no podrás volver a ese momento. Los archivos actuales no cambian.",
            "Borrar", dangerous = true, onDismiss = dismiss, onConfirm = { actions.delete(current.snapshot) },
        )
        is SnapshotRequest.Rollback -> Confirm(
            "Restaurar ${current.snapshot.name}",
            "$dataset volverá a estar como el ${date(current.snapshot.created)}. " +
                "Todo lo que hayas guardado o cambiado después se perderá, sin poder deshacerlo." +
                when (current.newer) {
                    0 -> ""
                    1 -> "\n\nTambién se borrará 1 snapshot más reciente."
                    else -> "\n\nTambién se borrarán ${current.newer} snapshots más recientes."
                } + "\n\nPara recuperar solo algunos archivos, usa mejor «Copiar a un dataset nuevo».",
            "Restaurar", dangerous = true, onDismiss = dismiss,
            onConfirm = { actions.rollback(current.snapshot, destroyNewer = current.newer > 0) },
        )
        is SnapshotRequest.Clone -> NameDialog(
            "Copiar a un dataset nuevo", "Verás los archivos de ese momento en un dataset aparte, sin tocar el actual.",
            "Nombre del dataset", suggestion = "$dataset-copia", action = "Copiar", valid = ::validDataset, onDismiss = dismiss,
        ) { actions.clone(current.snapshot, it) }
        null -> Unit
    }
}

fun snapshotKey(dataset: String) = "snapshot:$dataset"

private val SNAPSHOT_NAME = Regex("[A-Za-z0-9_.:-]+")
private fun validDataset(name: String) = name.split('/').let { parts -> parts.size > 1 && parts.all { it.isNotBlank() } } && '@' !in name

@Composable
private fun CreateSnapshotDialog(dataset: String, onDismiss: () -> Unit, onCreate: (String, Boolean) -> Unit) {
    var recursive by remember { mutableStateOf(false) }
    val suggestion = remember { "manual-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm")) }
    NameDialog(
        "Crear snapshot", "Guarda cómo está $dataset ahora mismo.", "Nombre", suggestion, "Crear",
        valid = SNAPSHOT_NAME::matches, onDismiss = onDismiss,
        extra = {
            Check("Incluir los datasets que contiene", recursive) { recursive = it }
        },
    ) { onCreate(it, recursive) }
}

@Composable
private fun NameDialog(
    title: String,
    text: String,
    label: String,
    suggestion: String,
    action: String,
    valid: (String) -> Boolean,
    onDismiss: () -> Unit,
    extra: @Composable () -> Unit = {},
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(suggestion) }
    FormDialog(title, action, valid(name), onDismiss, { onConfirm(name) }) {
        Text(text)
        Field(label, name, valid(name)) { name = it.trim() }
        extra()
    }
}

// Jobs

@Composable
fun JobsScreen(jobs: Section<List<Job>>, readOnly: Boolean, onAbort: (Job) -> Unit) {
    var aborting by remember { mutableStateOf<Job?>(null) }
    // The transient ones are the server's own housekeeping.
    val shown = Section(jobs.value?.filter { !it.transient }, jobs.error)
    ItemList(shown, "No hay tareas recientes.", key = { it.id }) { job ->
        ItemCard(
            title = job.description?.takeIf { it.isNotBlank() } ?: job.method,
            state = when (job.state) {
                "RUNNING" -> "En curso"
                "WAITING" -> "En espera"
                "SUCCESS" -> "Terminada"
                "FAILED" -> "Ha fallado"
                "ABORTED" -> "Cancelada"
                else -> job.state
            },
            color = when (job.state) {
                "RUNNING", "WAITING" -> MaterialTheme.colorScheme.primary
                "SUCCESS" -> Status.good
                "FAILED" -> Status.bad
                else -> MaterialTheme.colorScheme.outline
            },
            detail = listOfNotNull(
                job.method.takeIf { !job.description.isNullOrBlank() },
                job.started.takeIf { it > 0 }?.let(::date),
            ).joinToString(" · "),
            buttons = {
                if (job.active && job.abortable && !readOnly) OutlinedButton({ aborting = job }) { Text("Cancelar tarea") }
            },
        ) {
            if (job.active) {
                Progress(((job.progress.percent ?: 0.0) / 100).toFloat())
                job.progress.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            job.error?.takeIf { job.state == "FAILED" }?.let {
                Text(it.trim(), style = MaterialTheme.typography.bodySmall, color = Status.bad, maxLines = 6)
            }
        }
    }
    aborting?.let { job ->
        Confirm(
            "Cancelar la tarea", "Se detendrá «${job.description?.takeIf { it.isNotBlank() } ?: job.method}» y quedará a medias.",
            "Detener", dangerous = true, onDismiss = { aborting = null }, onConfirm = { onAbort(job) },
        )
    }
}
