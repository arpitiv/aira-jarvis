package com.arpit.airajarvis

import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class AiraSosTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "AIRA SOS"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val i = Intent(this, EmergencyRescueActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivityAndCollapse(i)
    }
}
