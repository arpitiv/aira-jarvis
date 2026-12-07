package com.arpit.airajarvis

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class AiraTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val next = !PrivacyPrefs.isGhostModeActive(this)
        PrivacyPrefs.setGhostMode(this, next, 0L)
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val paused = PrivacyPrefs.isGhostModeActive(this)
        tile.state = if (paused) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        tile.label = if (paused) "AIRA: Paused" else "AIRA: Active"
        tile.updateTile()
    }
}
