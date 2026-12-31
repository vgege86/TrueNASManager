package com.vgege.nasmanager.widget

import android.appwidget.AppWidgetManager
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vgege.nasmanager.App
import com.vgege.nasmanager.MainActivity
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.watch.Watch
import com.vgege.nasmanager.ui.NasTheme

/** Chooses which NAS a widget is of. */
class WidgetActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Leaving without choosing means not adding it.
        setResult(RESULT_CANCELED)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.packageName != packageName) return finish()
        val state = (application as App).store.state.value
        enableEdgeToEdge()
        setContent {
            NasTheme {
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
        NasWidget.refresh(this)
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
            Text("Todavía no hay ningún NAS", style = MaterialTheme.typography.titleLarge)
            Text("Añádelo en la app y vuelve a poner el widget.")
            Button(onOpenApp) { Text("Abrir la app") }
            return@Column
        }
        Text("¿Qué NAS quieres ver?", style = MaterialTheme.typography.titleLarge)
        state.servers.forEach { server -> OutlinedButton({ onChoose(server.id) }) { Text(server.name) } }
        Text(
            "Se actualiza cada 15 minutos, mientras el móvil llegue al NAS: en tu red o con la VPN." +
                if (state.lock) " El bloqueo con huella no lo oculta: cualquiera que vea la pantalla de inicio verá su estado." else "",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
