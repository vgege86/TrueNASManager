package com.vgege.nasmanager

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.vgege.nasmanager.ui.Opening

/** What shows when the icon is held. Made here because those of the manifest would restart the app, with what it had half done. */
fun setShortcuts(context: Context) {
    val places = listOf(
        Triple(Opening.Console, R.string.console, R.drawable.ic_shortcut_console),
        Triple(Opening.Files, R.string.files, R.drawable.ic_shortcut_files),
        Triple(Opening.Apps, R.string.apps, R.drawable.ic_shortcut_apps),
    )
    val shortcuts = places.mapIndexed { index, (place, label, icon) ->
        ShortcutInfoCompat.Builder(context, place.name).setShortLabel(tr(label)).setIcon(IconCompat.createWithResource(context, icon)).setRank(index)
            .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(MainActivity.OPEN, place.name))
            .build()
    }
    // Android refuses when it is asked too often, and those there were stay.
    runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts) }
}
