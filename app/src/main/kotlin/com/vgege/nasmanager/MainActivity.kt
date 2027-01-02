package com.vgege.nasmanager

import android.Manifest
import android.app.NotificationManager
import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.vgege.nasmanager.core.api.Disk
import com.vgege.nasmanager.core.ssh.SelfTest
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.data.NasViewModel
import com.vgege.nasmanager.data.PendingTest
import com.vgege.nasmanager.data.PendingTests
import com.vgege.nasmanager.data.SOURCE
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.SmartStore
import com.vgege.nasmanager.data.UsageStore
import com.vgege.nasmanager.data.latestVersion
import com.vgege.nasmanager.data.newer
import com.vgege.nasmanager.files.Documents
import com.vgege.nasmanager.files.sharedFiles
import com.vgege.nasmanager.ui.Centered
import com.vgege.nasmanager.ui.Confirm
import com.vgege.nasmanager.ui.NasTheme
import com.vgege.nasmanager.ui.Opening
import com.vgege.nasmanager.ui.Root
import com.vgege.nasmanager.ui.SettingsActions
import com.vgege.nasmanager.ui.SettingsScreen
import com.vgege.nasmanager.ui.dark
import com.vgege.nasmanager.ui.fahrenheit
import com.vgege.nasmanager.watch.Notices
import com.vgege.nasmanager.watch.Watch
import com.vgege.nasmanager.widget.WidgetStore

/** The icons of the bars go by the theme of the app, which may not be that of the phone. */
fun ComponentActivity.edgeToEdge(dark: Boolean) = enableEdgeToEdge(
    SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
    SystemBarStyle.auto(Color.argb(0xe6, 0xFF, 0xFF, 0xFF), Color.argb(0x80, 0x1b, 0x1b, 0x1b)) { dark },
)

class MainActivity : FragmentActivity() {
    private val app get() = application as App
    private val model: NasViewModel by viewModels {
        viewModelFactory { initializer { NasViewModel(app.store, UsageStore(app), SmartStore(app)) } }
    }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val action = onAllowed
        onAllowed = null
        if (allowed) action?.invoke() else if (action != null) toast(tr(R.string.without_permission_to_show_notifications_i))
    }

    private val documents = Documents(this)
    private val transfer = Transfer(this, { app.store }, ::toast)

    /** What waits for the answer about notifications. */
    private var onAllowed: (() -> Unit)? = null
    /** What another app shared, until it is left somewhere. */
    private var incoming by mutableStateOf<List<Uri>>(emptyList())
    private var opening by mutableStateOf<Opening?>(null)

    private var locked by mutableStateOf(false)
    private var prompting = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Texts.apply(this, base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (app.store.lostData && savedInstanceState == null) {
            toast(tr(R.string.the_saved_data_could_not_be))
        }
        if (savedInstanceState == null) show(intent)
        Watch.schedule(this)
        setShortcuts(this)
        setContent {
            val state by app.store.state.collectAsStateWithLifecycle()
            val dark = state.theme.dark()
            LaunchedEffect(dark) { edgeToEdge(dark) }
            LaunchedEffect(state.updates, state.updatesDay) {
                val today = UsageStore.today()
                if (!state.updates || state.updatesDay == today) return@LaunchedEffect
                // Without an answer, the next time the app is opened.
                val latest = latestVersion() ?: return@LaunchedEffect
                app.store.update { it.copy(updatesDay = today, latest = latest) }
            }
            LaunchedEffect(state.hidden) {
                window.setFlags(if (state.hidden) WindowManager.LayoutParams.FLAG_SECURE else 0, WindowManager.LayoutParams.FLAG_SECURE)
            }
            fahrenheit = state.fahrenheit
            NasTheme(dark, state.phoneColours) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    if (locked) {
                        Centered {
                            Text(tr(R.string.nas_manager_is_locked))
                            Button({ unlock() }) { Text(tr(R.string.unlock)) }
                        }
                    } else {
                        Root(
                            store = app.store,
                            ssh = app.ssh,
                            files = app.files,
                            documents = documents,
                            model = model,
                            onConsoleOpened = ::askForNotifications,
                            onCopy = ::copy,
                            onOpenUrl = ::openUrl,
                            onNotify = ::setNotify,
                            onTest = ::testAsked,
                            opening = opening,
                            onOpened = { opening = null },
                            incoming = incoming,
                            onPlaced = { incoming = emptyList() },
                            onImport = transfer::import,
                            settings = { SettingsScreen(state, Texts.chosen(this), version, settings, it) },
                        )
                        transfer.Dialogs()
                        state.latest?.takeIf { state.updates && it != state.skipped && newer(it, version) }?.let { latest ->
                            val skip = { app.store.update { it.copy(skipped = latest) } }
                            Confirm(
                                tr(R.string.there_is_a_new_version_x, latest), tr(R.string.new_version_hint, version), tr(R.string.see_it),
                                onDismiss = skip, onConfirm = { openUrl("$SOURCE/releases/latest") },
                            )
                        }
                    }
                }
            }
        }
    }

    private val version get() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    private val settings = object : SettingsActions {
        override fun language(language: String?) = Texts.choose(this@MainActivity, language)
        override fun change(change: (AppState) -> AppState) = app.store.update(change)
        override fun toggleLock() = this@MainActivity.toggleLock()
        override fun notify(server: Server, enable: Boolean) = setNotify(server, enable)
        override fun addTile() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this@MainActivity, WakeTile::class.java), tr(R.string.turn_on_the_nas), Icon.createWithResource(this@MainActivity, R.drawable.ic_power), mainExecutor,
            ) { if (it == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) toast(tr(R.string.the_button_is_already_there)) }
        }

        override fun export() = this@MainActivity.export()
        override fun import() = transfer.import()
        override fun open(url: String) = openUrl(url)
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
            if (incoming.isEmpty()) toast(tr(R.string.there_is_no_file_to_upload)) else if (app.store.state.value.selected == null) toast(tr(R.string.add_your_nas_first))
            return
        }
        val place = Opening.entries.find { it.name == intent.getStringExtra(OPEN) }
        val id = intent.getStringExtra(SERVER)
        if (id == null) {
            if (app.store.state.value.selected != null) opening = place
            return
        }
        val state = app.store.state.value
        // With something half filled in for another NAS, that goes first.
        if (state.selected?.id != id && state.servers.any { it.id == id } && model.form.value == null) {
            model.openService(null)
            app.store.update { it.copy(selectedId = id) }
        }
        opening = place.takeIf { app.store.state.value.selected?.id == id }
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
        if (app.store.state.value.lock) authenticate(tr(R.string.export_the_nas)) { transfer.export() } else transfer.export()
    }

    private fun unlock() = authenticate(tr(R.string.unlock_nas_manager)) { locked = false }

    private fun toggleLock() {
        val enable = !app.store.state.value.lock
        if (enable && BiometricManager.from(this).canAuthenticate(AUTHENTICATORS) != BiometricManager.BIOMETRIC_SUCCESS) {
            toast(tr(R.string.first_set_up_a_fingerprint_or))
            return
        }
        authenticate(if (enable) tr(R.string.turn_on_the_lock) else tr(R.string.turn_off_the_lock)) {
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
            toast(tr(R.string.notifications_from_nas_manager_are_turned))
            return
        }
        WidgetStore(this).setWatched(server.id, null)
        app.store.updateServer(server.id) { it.copy(notify = enable) }
        Watch.schedule(this)
        if (enable) Watch.now(this) else Notices(this, server).cancelAll()
    }

    /** Only so that the "console open" notification shows: sessions work without it. */
    /** Its end is told even with the app closed. */
    private fun testAsked(server: Server, disk: Disk, test: SelfTest, minutes: Long?) {
        val tests = PendingTests(this)
        if (test == SelfTest.STOP) {
            tests.remove(server.id, disk.name)
        } else {
            val long = test == SelfTest.LONG
            tests.add(PendingTest(server.id, disk.name, long, System.currentTimeMillis(), minutes ?: if (long) 60 else 2))
            askForNotifications()
        }
        Watch.schedule(this)
    }

    private fun askForNotifications() {
        if (!mayNotify) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(tr(R.string.app_name), text))
        toast(tr(R.string.copied))
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            toast(tr(R.string.there_is_no_app_to_open, url))
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        /** The id of the NAS to show. */
        const val SERVER = "server"

        /** The name of an [Opening]. */
        const val OPEN = "open"

        private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        private const val GRACE_MILLIS = 60_000L

        /** When the unlocked app was last on screen. Per process, so a fresh start always asks. */
        private var lastSeen = 0L
    }
}
