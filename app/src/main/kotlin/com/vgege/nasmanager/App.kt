package com.vgege.nasmanager

import android.app.Application
import com.vgege.nasmanager.data.Store
import com.vgege.nasmanager.files.FileManager
import com.vgege.nasmanager.ssh.SshManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val store by lazy { Store(this, scope) }
    val files by lazy { FileManager(this, scope) }
    val ssh by lazy { SshManager(this, scope, store) }
}
