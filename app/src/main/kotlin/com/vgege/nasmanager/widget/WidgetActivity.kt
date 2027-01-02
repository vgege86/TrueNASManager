package com.vgege.nasmanager.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.App
import com.vgege.nasmanager.MainActivity
import com.vgege.nasmanager.R
import com.vgege.nasmanager.Texts
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.edgeToEdge
import com.vgege.nasmanager.tr
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.dark
import com.vgege.nasmanager.watch.Watch

/** Chooses which NAS a widget is of. */
class WidgetActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Texts.apply(this, base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Leaving without choosing means not adding it.
        setResult(RESULT_CANCELED)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.packageName != packageName) return finish()
        val state = (application as App).store.state.value
        enableEdgeToEdge()
        setContent {
            val dark = state.theme.dark()
            LaunchedEffect(dark) { edgeToEdge(dark) }
            NasTheme(dark, state.phoneColours) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    WidgetChoice(state, onChoose = { choose(id, it) }) {
                        startActivity(Intent(this, MainActivity::class.java))
                        finish()
                    }
                }
            }
        }
    }

    private fun choose(id: Int, server: String) {
        WidgetStore(this).setServer(id, server)
        NasWidget.draw(this, AppWidgetManager.getInstance(this), id)
        Watch.schedule(this)
        NasWidget.refresh(this, asked = true)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        finish()
    }
}

@Composable
fun WidgetChoice(state: AppState, onChoose: (String) -> Unit, onOpenApp: () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp),
    ) {
        if (state.servers.isEmpty()) {
            Text(tr(R.string.there_is_no_nas_yet), style = MaterialTheme.typography.titleLarge)
            Text(tr(R.string.add_it_in_the_app_and))
            Button(onOpenApp) { Text(tr(R.string.open_the_app)) }
            return@Column
        }
        Text(tr(R.string.which_nas_do_you_want_to), style = MaterialTheme.typography.titleLarge)
        state.servers.forEach { server -> OutlinedButton({ onChoose(server.id) }) { Text(server.name) } }
        Text(
            tr(R.string.it_updates_every_15_minutes_while) +
                if (state.lock) " " + tr(R.string.the_fingerprint_lock_does_not_hide) else "",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
