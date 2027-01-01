package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.CronJob
import com.vgege.nasmanager.core.api.StartupTask
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.tr

interface TaskActions {
    fun edit(job: CronJob?)
    fun edit(task: StartupTask?)
    fun run(job: CronJob)
    fun enable(job: CronJob, enable: Boolean)
    fun enable(task: StartupTask, enable: Boolean)
    fun delete(job: CronJob)
    fun delete(task: StartupTask)
}

fun taskKey(job: CronJob) = "cron:${job.id}"
fun taskKey(task: StartupTask) = "startup:${task.id}"
const val NEW_CRON = "cron:new"

fun taskName(job: CronJob) = job.description.ifBlank { job.command.trim().lineSequence().first().take(60) }
fun taskName(task: StartupTask) = task.comment.ifBlank { task.what.trim().lineSequence().first().take(60) }

/** What the NAS does by itself: at its hours, and when it starts or is shut down. */
@Composable
fun TasksScreen(cron: Section<List<CronJob>>, startup: Section<List<StartupTask>>, busy: Set<String>, readOnly: Boolean, actions: TaskActions) {
    var running by remember { mutableStateOf<CronJob?>(null) }
    var deleting by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        group("cron", R.string.at_their_hours, R.string.no_scheduled_tasks, cron, if (readOnly) null else ({ actions.edit(null as CronJob?) })) { job ->
            val key = taskKey(job)
            TaskCard(
                taskName(job), job.enabled, listOf(schedule(job.schedule), tr(R.string.as_x, job.user)).joinToString(" · "), job.command, key in busy, readOnly,
                onRun = { running = job }, onEdit = { actions.edit(job) }, onEnable = { actions.enable(job, it) },
                onDelete = { deleting = taskName(job) to { actions.delete(job) } },
            )
        }
        group("startup", R.string.at_startup_and_shutdown, R.string.no_startup_tasks, startup, if (readOnly) null else ({ actions.edit(null as StartupTask?) })) { task ->
            val moment = when (task.`when`) {
                "PREINIT" -> tr(R.string.before_starting)
                "SHUTDOWN" -> tr(R.string.when_shutting_down)
                else -> tr(R.string.after_starting)
            }
            TaskCard(
                taskName(task), task.enabled, moment, task.what, taskKey(task) in busy, readOnly,
                onRun = null, onEdit = { actions.edit(task) }, onEnable = { actions.enable(task, it) },
                onDelete = { deleting = taskName(task) to { actions.delete(task) } },
            )
        }
    }
    running?.let { job ->
        Confirm(tr(R.string.run_x, taskName(job)), tr(R.string.run_task_text, job.user), tr(R.string.run), onDismiss = { running = null }, onConfirm = { actions.run(job) })
    }
    deleting?.let { (name, delete) ->
        Confirm(tr(R.string.delete_x_eliminar_x, name), tr(R.string.delete_task_text), tr(R.string.delete_eliminar), dangerous = true, onDismiss = { deleting = null }, onConfirm = delete)
    }
}

private fun <T : Any> LazyListScope.group(
    key: String, title: Int, empty: Int, section: Section<List<T>>, onCreate: (() -> Unit)?, card: @Composable (T) -> Unit,
) {
    item(key) {
        ListBar(if (onCreate == null) null else tr(R.string.create), { onCreate?.invoke() }) {
            Text(tr(title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
    val list = section.value
    if (list.isNullOrEmpty()) {
        item("$key:none") { Inset { SectionContent(section) { Text(tr(empty), style = MaterialTheme.typography.bodyMedium) } } }
    } else {
        items(list) { Inset { card(it) } }
    }
}

@Composable
private fun Inset(content: @Composable () -> Unit) = Column(Modifier.padding(horizontal = 16.dp)) { content() }

@Composable
private fun TaskCard(
    name: String, enabled: Boolean, detail: String, what: String, working: Boolean, readOnly: Boolean,
    onRun: (() -> Unit)?, onEdit: () -> Unit, onEnable: (Boolean) -> Unit, onDelete: () -> Unit,
) {
    ItemCard(
        title = name,
        state = if (enabled) tr(R.string.task_active) else tr(R.string.paused),
        color = if (enabled) Status.good else MaterialTheme.colorScheme.outline,
        detail = detail,
        busy = working,
        buttons = {
            if (!readOnly && !working) {
                if (onRun != null) OutlinedButton(onRun) { Text(tr(R.string.run_now)) }
                OutlinedButton(onEdit) { Text(tr(R.string.edit)) }
            }
        },
        menu = if (readOnly || working) emptyList() else listOf(
            MenuItem(if (enabled) tr(R.string.pause) else tr(R.string.resume)) { onEnable(!enabled) },
            MenuItem(tr(R.string.delete_eliminar), dangerous = true, onClick = onDelete),
        ),
    ) {
        Text(what, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}
