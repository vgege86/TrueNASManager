package com.vgege.nasmanager

import android.app.Application

/** Without the saved data, which needs the Android Keystore. */
class TestApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Texts.start(this)
    }
}
