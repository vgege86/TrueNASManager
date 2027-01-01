package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.core.api.Job
import com.vgege.nasmanager.core.api.UpdateStatus
import com.vgege.nasmanager.core.api.awaitsConsent
import com.vgege.nasmanager.data.Section
import com.vgege.nasmanager.data.progressText
import com.vgege.nasmanager.tr

const val UPDATE_KEY = "update"

/**
 * @param last the latest attempt at updating since the NAS was started, if any.
 * @param onInstall also gets whether to save first the settings of TrueNAS.
 */
@Composable
fun UpdateScreen(
    installed: String?,
    status: Section<UpdateStatus>,
    last: Job?,
    busy: Boolean,
    readOnly: Boolean,
    onInstall: (reboot: Boolean, accepted: Boolean, config: Boolean) -> Unit,
    onReboot: () -> Unit,
    onCheck: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    var installing by remember { mutableStateOf<Boolean?>(null) }
    var rebooting by remember { mutableStateOf(false) }
    val running = last?.active == true
    val idle = !running && !busy && !readOnly
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Panel(title = "TrueNAS") {
            Labelled(tr(R.string.installed_version), installed ?: "—")
            SectionContent(status) { now ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (now) {
                        UpdateStatus.UpToDate -> Text(tr(R.string.it_is_up_to_date), color = Status.good)
                        UpdateStatus.RebootNeeded -> {
                            Text(tr(R.string.the_update_is_installed_the_nas), color = Status.warning)
                            if (idle) Button({ rebooting = true }) { Text(tr(R.string.restart_the_nas)) }
                        }
                        is UpdateStatus.Unknown -> Text(tr(R.string.truenas_offers_no_update_it_says, now.reason))
                        is UpdateStatus.Available -> {
                            Labelled(tr(R.string.available), now.version, Status.warning)
                            now.notesUrl?.takeIf { it.startsWith("https://") }?.let { url -> TextButton({ onOpenUrl(url) }) { Text(tr(R.string.see_whats_new)) } }
                            if (idle) Button({ installing = false }) { Text(tr(R.string.update)) }
                        }
                    }
                }
            }
            if (!running) OutlinedButton(onCheck) { Text(tr(R.string.check_again)) }
        }
        if (busy && !running) {
            Panel(title = tr(R.string.preparing_the_update)) { LinearProgressIndicator() }
        }
        if (running) {
            Panel(title = tr(R.string.updating)) {
                val percent = last.progress.percent
                if (percent == null) LinearProgressIndicator() else Progress((percent / 100).toFloat())
                Text(progressText(last).ifEmpty { tr(R.string.starting_empezando) })
                Text(tr(R.string.you_can_leave_the_app_the), style = MaterialTheme.typography.bodySmall)
            }
        } else if (last?.state == "FAILED" && status.value is UpdateStatus.Available) {
            val text = last.error.orEmpty().replace(Regex("^\\[E[A-Z]+] "), "").trim()
            if (last.awaitsConsent) {
                Panel(title = tr(R.string.truenas_has_a_warning_before_going)) {
                    Text(text, color = Status.warning)
                    if (idle) OutlinedButton({ installing = true }) { Text(tr(R.string.update_anyway)) }
                }
            } else {
                Panel(title = tr(R.string.the_last_attempt_failed)) { Text(text, color = Status.bad) }
            }
        }
    }
    installing?.let { accepted ->
        var reboot by remember { mutableStateOf(false) }
        // At the second try, the first one has saved it already.
        var config by remember { mutableStateOf(!accepted) }
        FormDialog(tr(R.string.update_truenas), tr(R.string.update), true, { installing = null }, { onInstall(reboot, accepted, config) }) {
            Text(
                tr(R.string.it_will_be_downloaded_and_installed),
            )
            Check(tr(R.string.first_save_the_configuration_to_the), config) { config = it }
            Text(
                if (config) {
                    tr(R.string.you_will_choose_where_to_save)
                } else {
                    tr(R.string.without_that_copy_if_something_goes)
                },
                color = if (config) MaterialTheme.colorScheme.onSurfaceVariant else Status.warning,
                style = MaterialTheme.typography.bodySmall,
            )
            Check(tr(R.string.restart_the_nas_when_done), reboot) { reboot = it }
            Text(
                if (reboot) tr(R.string.restarting_will_cut_off_the_backups) else tr(R.string.it_wont_be_used_until_you),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    if (rebooting) {
        Confirm(
            tr(R.string.restart_the_nas),
            tr(R.string.backups_apps_and_connections_in_progress_se_cortaran),
            tr(R.string.restart), dangerous = true, onDismiss = { rebooting = false }, onConfirm = onReboot,
        )
    }
}
