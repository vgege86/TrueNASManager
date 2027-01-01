package com.vgege.nasmanager

import android.app.Application
import android.content.res.Configuration
import android.os.LocaleList
import com.vgege.nasmanager.data.Store
import com.vgege.nasmanager.files.FileManager
import com.vgege.nasmanager.ssh.SshManager
import com.vgege.nasmanager.widget.NasWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val store by lazy { Store(this, scope) }
    val files by lazy { FileManager(this, scope) }
    val ssh by lazy { SshManager(this, scope, store) }
    private var languages: LocaleList? = null

    override fun onCreate() {
        super.onCreate()
        Texts.start(this)
        languages = resources.configuration.locales
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Texts.start(this)
        if (newConfig.locales != languages) languageChanged()
        languages = newConfig.locales
    }

    /** What is on screen outside the app does not find out by itself. */
    fun languageChanged() {
        if (NasWidget.ids(this).isNotEmpty()) NasWidget.refresh(this, asked = true)
    }
}
