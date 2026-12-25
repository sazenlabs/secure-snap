package com.zeshan.securesnap

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile that starts a screen recording, or stops the running one. */
class RecordTileService : TileService() {

    override fun onStartListening() {
        listening = this
        update()
    }

    override fun onStopListening() {
        listening = null
    }

    override fun onClick() {
        if (!Recorder.supported()) return
        if (Recorder.state != Recorder.State.Idle) {
            Recorder.stop(this)
            return
        }
        val intent = Intent(this, RecordActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        }
    }

    private fun update() {
        val tile = qsTile ?: return
        tile.state = when {
            !Recorder.supported() -> Tile.STATE_UNAVAILABLE
            Recorder.state != Recorder.State.Idle -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }

    companion object {
        private var listening: RecordTileService? = null

        fun refresh(context: Context) {
            listening?.update()
                ?: runCatching { requestListeningState(context, ComponentName(context, RecordTileService::class.java)) }
        }
    }
}
