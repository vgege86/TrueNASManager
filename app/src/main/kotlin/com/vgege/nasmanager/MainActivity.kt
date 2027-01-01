package com.vgege.nasmanager

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.NasViewModel
import com.vgege.nasmanager.files.Documents
import com.vgege.nasmanager.files.sharedFiles
import com.vgege.nasmanager.ui.Centered
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.Root
import com.vgege.nasmanager.watch.Notices
import com.vgege.nasmanager.watch.Watch
import com.vgege.nasmanager.widget.WidgetStore

class MainActivity : FragmentActivity() {
    private val app get() = application as App
    private val model: NasViewModel by viewModels {
        viewModelFactory { initializer { NasViewModel(app.store) } }
    }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val action = onAllowed
        onAllowed = null
        if (allowed) action?.invoke() else if (action != null) toast("Sin permiso para mostrar notificaciones no puedo avisarte")
    }

    private val documents = Documents(this)
    private val transfer = Transfer(this, { app.store }, ::toast)

    /** What waits for the answer about notifications. */
    private var onAllowed: (() -> Unit)? = null
    /** What another app shared, until it is left somewhere. */
    private var incoming by mutableStateOf<List<Uri>>(emptyList())
    private var openAlerts by mutableStateOf(false)

    private var locked by mutableStateOf(false)
    private var prompting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (app.store.lostData && savedInstanceState == null) {
            toast("No se han podido leer los datos guardados. Tendrás que añadir tu NAS otra vez.")
        }
        if (savedInstanceState == null) show(intent)
        Watch.schedule(this)
        setContent {
            NasTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    if (locked) {
                        Centered {
                            Text("NAS Manager está bloqueado")
                            Button({ unlock() }) { Text("Desbloquear") }
                        }
                    } else {
                        Root(
                            store = app.store,
                            ssh = app.ssh,
                            files = app.files,
                            documents = documents,
                            model = model,
                            onToggleLock = ::toggleLock,
                            onConsoleOpened = ::askForNotifications,
                            onCopy = ::copy,
                            onOpenUrl = ::openUrl,
                            onNotify = ::setNotify,
                            openAlerts = openAlerts,
                            onAlertsOpened = { openAlerts = false },
                            incoming = incoming,
                            onPlaced = { incoming = emptyList() },
                            onExport = ::export,
                            onImport = transfer::import,
                        )
                        transfer.Dialogs()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        show(intent)
    }

    /** The NAS of the widget that was tapped, if it still is there. */
    private fun show(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            // Opened again from the recent apps, which repeats what was shared back then.
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
            incoming = sharedFiles(intent, packageName)
            if (incoming.isEmpty()) toast("No hay ningún fichero que subir") else if (app.store.state.value.selected == null) toast("Añade antes tu NAS")
            return
        }
        val id = intent.getStringExtra(SERVER) ?: return
        val state = app.store.state.value
        // With something half filled in for another NAS, that goes first.
        if (state.selected?.id != id && state.servers.any { it.id == id } && model.form.value == null) {
            model.openService(null)
            app.store.update { it.copy(selectedId = id) }
        }
        openAlerts = intent.getBooleanExtra(ALERTS, false) && app.store.state.value.selected?.id == id
    }

    override fun onStart() {
        super.onStart()
        val away = SystemClock.elapsedRealtime() - lastSeen
        if (app.store.state.value.lock && (lastSeen == 0L || away > GRACE_MILLIS)) locked = true
        if (locked && !prompting) unlock()
    }

    override fun onStop() {
        super.onStop()
        if (!locked) lastSeen = SystemClock.elapsedRealtime()
    }

    /** With the lock on, being let in a while ago is not enough to take every key away. */
    private fun export() {
        if (app.store.state.value.lock) authenticate("Exportar los NAS") { transfer.export() } else transfer.export()
    }

    private fun unlock() = authenticate("Desbloquear NAS Manager") { locked = false }

    private fun toggleLock() {
        val enable = !app.store.state.value.lock
        if (enable && BiometricManager.from(this).canAuthenticate(AUTHENTICATORS) != BiometricManager.BIOMETRIC_SUCCESS) {
            toast("Configura antes una huella o un PIN en los ajustes del móvil")
            return
        }
        authenticate(if (enable) "Activar el bloqueo" else "Quitar el bloqueo") {
            app.store.update { it.copy(lock = enable) }
        }
    }

    private fun authenticate(title: String, onSuccess: () -> Unit) {
        prompting = true
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                prompting = false
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                prompting = false
            }
        }
        BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback).authenticate(
            BiometricPrompt.PromptInfo.Builder().setTitle(title).setAllowedAuthenticators(AUTHENTICATORS).build(),
        )
    }

    private val mayNotify
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun setNotify(server: Server, enable: Boolean) {
        if (enable && !mayNotify) {
            onAllowed = { setNotify(server, true) }
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (enable && !getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            toast("Las notificaciones de NAS Manager están desactivadas en los ajustes del móvil")
            return
        }
        WidgetStore(this).setWatched(server.id, null)
        app.store.updateServer(server.id) { it.copy(notify = enable) }
        Watch.schedule(this)
        if (enable) Watch.now(this) else Notices(this, server).cancelAll()
    }

    /** Only so that the "console open" notification shows: sessions work without it. */
    private fun askForNotifications() {
        if (!mayNotify) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("NAS Manager", text))
        toast("Copiado")
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            toast("No hay ninguna app para abrir $url")
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        /** The id of the NAS to show. */
        const val SERVER = "server"

        /** Whether to show its alerts. */
        const val ALERTS = "alerts"

        private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        private const val GRACE_MILLIS = 60_000L

        /** When the unlocked app was last on screen. Per process, so a fresh start always asks. */
        private var lastSeen = 0L
    }
}
