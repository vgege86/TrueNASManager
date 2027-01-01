package com.vgege.nasmanager

import android.content.Context
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import com.vgege.nasmanager.ui.Opening
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es", application = TestApp::class)
class ShortcutsTest {
    @Test
    fun theyGoWhereTheySay() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        setShortcuts(context)
        val shortcuts = ShortcutManagerCompat.getDynamicShortcuts(context).sortedBy { it.rank }
        assertEquals(listOf("Consola", "Archivos", "Apps"), shortcuts.map { it.shortLabel })
        assertEquals(
            listOf(Opening.Console, Opening.Files, Opening.Apps).map { it.name },
            shortcuts.map { it.intent.getStringExtra(MainActivity.OPEN) },
        )
    }
}
