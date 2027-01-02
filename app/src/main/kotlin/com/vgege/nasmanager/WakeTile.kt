package com.vgege.nasmanager

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.vgege.nasmanager.data.AppState
import com.vgege.nasmanager.data.Server
import com.vgege.nasmanager.data.wakeUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The NAS the button turns on: the one in use in the app, or else the first that can be. */
fun sleeper(state: AppState): Server? = state.selected?.takeIf { it.macs.isNotEmpty() } ?: state.servers.find { it.macs.isNotEmpty() }

/** The button of the quick settings of the phone that turns on the NAS. */
class WakeTile : TileService() {
    private val server get() = sleeper((application as App).store.state.value)

    override fun onStartListening() {
        val tile = qsTile ?: return
        val server = server
        tile.label = tr(R.string.turn_on_the_nas)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = server?.name
        tile.state = if (server == null) Tile.STATE_UNAVAILABLE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        val server = server ?: return
        // It has to end even if the panel is closed meanwhile.
        CoroutineScope(Dispatchers.Main).launch {
            val notice = withContext(Dispatchers.IO) { wakeUp(server) }
            Toast.makeText(applicationContext, "${server.name}: ${notice.text}", Toast.LENGTH_LONG).show()
        }
    }
}
