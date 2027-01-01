package com.vgege.nasmanager.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.R
import com.vgege.nasmanager.tr
import java.time.LocalDate

const val CONFIG_KEY = "config"

/** @param onSave gets whether to add the secrets. */
@Composable
fun ConfigScreen(busy: Boolean, onSave: (Boolean) -> Unit) {
    var secrets by rememberSaveable { mutableStateOf(true) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        Panel(title = tr(R.string.save_the_truenas_configuration)) {
            Text(
                tr(R.string.users_shared_folders_scheduled_backups),
            )
            Check(tr(R.string.include_the_key_that_opens_the), secrets) { secrets = it }
            Text(
                if (secrets) {
                    tr(R.string.with_it_everything_can_be_recovered)
                } else {
                    tr(R.string.without_it_restoring_onto_another_disk)
                },
                color = if (secrets) Status.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            Button({ onSave(secrets) }, enabled = !busy) { Text(if (busy) tr(R.string.saving) else tr(R.string.save_to_the_phone)) }
            Text(
                tr(R.string.to_restore_it_in_the_truenas),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

fun configFileName(nas: String, version: String?, secrets: Boolean, day: LocalDate): String {
    val parts = listOfNotNull("truenas", nas, version, day.toString()).map { it.replace(Regex("[^\\p{L}\\p{N}._-]+"), "-").trim('-') }
    return parts.filter { it.isNotEmpty() }.joinToString("-") + if (secrets) ".tar" else ".db"
}
