package com.vgege.nasmanager

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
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
import com.vgege.nasmanager.data.NasViewModel
import com.vgege.nasmanager.ui.Centered
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.Root

class MainActivity : FragmentActivity() {
    private val app get() = application as App
    private val model: NasViewModel by viewModels {
        viewModelFactory { initializer { NasViewModel(app.store) } }
    }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private var locked by mutableStateOf(false)
    private var prompting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (app.store.lostData && savedInstanceState == null) {
            toast("No se han podido leer los datos guardados. Tendrás que añadir tu NAS otra vez.")
        }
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
                            model = model,
                            onToggleLock = ::toggleLock,
                            onConsoleOpened = ::askForNotifications,
                            onCopy = ::copy,
                            onOpenUrl = ::openUrl,
                        )
                    }
                }
            }
        }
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

    /** Only so that the "console open" notification shows: sessions work without it. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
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

    private companion object {
        const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        const val GRACE_MILLIS = 60_000L

        /** When the unlocked app was last on screen. Per process, so a fresh start always asks. */
        var lastSeen = 0L
    }
}
