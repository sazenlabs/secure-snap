package com.zeshan.securesnap

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile that turns the watcher on or off. */
class WatcherTileService : TileService() {

    override fun onStartListening() = update()

    override fun onClick() {
        // Turned on but Shizuku isn't ready: close the shade and open where it can be fixed.
        LogcatWatcher.toggle(this)?.let { open(it) }
        update()
    }

    private fun open(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun update() {
        val tile = qsTile ?: return
        tile.state = if (LogcatWatcher.isEnabled(this)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        val label = watcherLabel(this)
        tile.subtitle = label
        tile.stateDescription = label
        tile.updateTile()
    }

    companion object {
        fun refresh(context: Context) =
            requestListeningState(context, ComponentName(context, WatcherTileService::class.java))
    }
}

/** Short status shared by the tile and widget. */
fun watcherLabel(context: Context): String = when {
    !LogcatWatcher.isEnabled(context) -> context.getString(R.string.status_off)
    LogcatWatcher.state == LogcatWatcher.State.Active -> context.getString(R.string.tile_watching)
    else -> context.getString(HelperAccess.text(R.string.tile_waiting))
}
