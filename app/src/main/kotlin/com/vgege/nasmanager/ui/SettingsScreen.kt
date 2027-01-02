package com.vgege.nasmanager.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.LANGUAGES
import com.vgege.nasmanager.R
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.data.Quiet
import com.vgege.nasmanager.data.SOURCE
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.Theme
import com.vgege.nasmanager.data.newer
import com.vgege.nasmanager.languageName
import com.vgege.nasmanager.tr

interface SettingsActions {
    /** @param language null for that of the phone. */
    fun language(language: String?)
    fun change(change: (AppState) -> AppState)
    fun toggleLock()
    fun notify(server: Server, enable: Boolean)
    /** To the quick settings of the phone, the one that turns on the NAS. */
    fun addTile()
    fun export()
    fun import()
    fun open(url: String)
}

/** In sp. */
private enum class ConsoleSize(@StringRes private val title: Int, val size: Int) {
    Small(R.string.size_small, 8), Normal(R.string.size_normal, AppState.CONSOLE_SIZE), Large(R.string.size_large, 14), Huge(R.string.size_huge, 18);

    val label get() = tr(title)
}

private fun Theme.label() = when (this) {
    Theme.SYSTEM -> tr(R.string.same_as_the_phone)
    Theme.LIGHT -> tr(R.string.theme_light)
    Theme.DARK -> tr(R.string.theme_dark)
}

@Composable
fun Theme.dark() = when (this) {
    Theme.SYSTEM -> isSystemInDarkTheme()
    Theme.LIGHT -> false
    Theme.DARK -> true
}

/** Those of the app, and not of any NAS. */
@Composable
fun SettingsScreen(app: AppState, language: String?, version: String, actions: SettingsActions, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Header(tr(R.string.settings), onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).readable().padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Panel(title = tr(R.string.language)) {
                Chips(listOf(null) + LANGUAGES, language, { it?.let(::languageName) ?: tr(R.string.same_as_the_phone) }, actions::language)
                Hint(tr(R.string.language_hint))
            }
            Panel(title = tr(R.string.appearance)) {
                Chips(Theme.entries, app.theme, { it.label() }) { chosen -> actions.change { it.copy(theme = chosen) } }
                // Android takes them from the wallpaper, since version 12.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Setting(tr(R.string.colours_of_the_phone), tr(R.string.colours_of_the_phone_hint), app.phoneColours) { on -> actions.change { it.copy(phoneColours = on) } }
                }
                Setting(tr(R.string.icons_of_the_apps), tr(R.string.icons_of_the_apps_hint), app.appIcons == true) { on -> actions.change { it.copy(appIcons = on) } }
                Text(tr(R.string.temperature), style = MaterialTheme.typography.bodyMedium)
                Chips(listOf(false, true), app.fahrenheit, { if (it) "°F" else "°C" }) { chosen -> actions.change { it.copy(fahrenheit = chosen) } }
            }
            Panel(title = tr(R.string.console)) {
                Text(tr(R.string.text_size), style = MaterialTheme.typography.bodyMedium)
                Chips(ConsoleSize.entries, ConsoleSize.entries.find { it.size == app.consoleSize }, { it!!.label }) { chosen ->
                    actions.change { it.copy(consoleSize = chosen!!.size) }
                }
                Setting(tr(R.string.keep_screen_on), tr(R.string.keep_screen_on_hint), app.keepAwake) { on -> actions.change { it.copy(keepAwake = on) } }
            }
            Panel(title = tr(R.string.security)) {
                Setting(tr(R.string.lock_the_app), tr(R.string.lock_the_app_hint), app.lock) { actions.toggleLock() }
                Setting(tr(R.string.hide_the_screen), tr(R.string.hide_the_screen_hint), app.hidden) { on -> actions.change { it.copy(hidden = on) } }
            }
            if (app.servers.isNotEmpty()) {
                Panel(title = tr(R.string.alert_me_on_the_phone)) {
                    app.servers.forEach { server -> Setting(server.name, null, server.notify) { actions.notify(server, it) } }
                    Hint(tr(R.string.of_new_alerts_that_are_more))
                    Setting(tr(R.string.quiet_hours), tr(R.string.quiet_hours_hint), app.quiet != null) { on -> actions.change { it.copy(quiet = if (on) Quiet() else null) } }
                    app.quiet?.let { quiet ->
                        Choice(tr(R.string.from_hour), quiet.from, (0..23).toList(), { "%d:00".format(it) }) { hour -> actions.change { it.copy(quiet = quiet.copy(from = hour)) } }
                        Choice(tr(R.string.to_hour), quiet.to, (0..23).toList(), { "%d:00".format(it) }) { hour -> actions.change { it.copy(quiet = quiet.copy(to = hour)) } }
                    }
                    Setting(tr(R.string.weekly_summary), tr(R.string.weekly_summary_hint), app.weekly) { on -> actions.change { it.copy(weekly = on) } }
                }
            }
            if (app.servers.any { it.macs.isNotEmpty() }) {
                Panel(title = tr(R.string.turn_on_from_quick_settings)) {
                    Hint(tr(R.string.quick_settings_hint))
                    // Before, only the user could.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) OutlinedButton(actions::addTile) { Text(tr(R.string.add_the_button)) } else Hint(tr(R.string.add_it_by_editing_the_panel))
                }
            }
            Panel(title = tr(R.string.saved_nas)) {
                Hint(tr(R.string.saved_nas_hint))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (app.servers.isNotEmpty()) OutlinedButton(actions::export) { Text(tr(R.string.export)) }
                    OutlinedButton(actions::import) { Text(tr(R.string.import_action)) }
                }
            }
            Panel(title = tr(R.string.about)) {
                Labelled(tr(R.string.app_name), version)
                Hint(tr(R.string.about_hint))
                Setting(tr(R.string.tell_me_of_new_versions), tr(R.string.new_versions_hint), app.updates) { on -> actions.change { it.copy(updates = on, updatesDay = 0, skipped = null) } }
                app.latest?.takeIf { app.updates && newer(it, version) }?.let { Link(tr(R.string.download_version_x, it)) { actions.open("$SOURCE/releases/latest") } }
                Link(tr(R.string.source_code)) { actions.open(SOURCE) }
                Link(tr(R.string.report_a_problem)) { actions.open("$SOURCE/issues") }
                Link(tr(R.string.privacy)) { actions.open("$SOURCE/blob/main/${tr(R.string.privacy_file)}") }
                Link(tr(R.string.licences)) { actions.open("$SOURCE/blob/main/THIRD_PARTY.md") }
            }
        }
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Link(text: String, onClick: () -> Unit) =
    Text(text, Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp), color = MaterialTheme.colorScheme.primary)

@Composable
private fun Setting(title: String, hint: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (hint != null) Hint(hint)
        }
        Switch(on, null)
    }
}
