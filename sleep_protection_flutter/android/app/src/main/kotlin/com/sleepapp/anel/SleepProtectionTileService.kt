package com.sleepapp.anel

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log

class SleepProtectionTileService : TileService() {

    companion object {
        private const val TAG = "SleepProtectionTile"
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()

        val settingsManager = SettingsManager(this)
        val enabled = settingsManager.isProtectionEnabled()
        val nextState = !enabled

        settingsManager.setProtectionEnabled(nextState)

        if (!nextState) {
            DndHelper.disableDndNow(this)
        }

        // Start or stop service based on new state
        val dndIntent = if (nextState) {
            SleepDndService.createIntent(this, SleepDndService.ACTION_ENABLE_DND)
        } else {
            SleepDndService.createIntent(this, SleepDndService.ACTION_DISABLE_DND)
        }

        try {
            if (nextState) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(dndIntent)
                } else {
                    startService(dndIntent)
                }
            } else {
                startService(dndIntent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start/stop service from tile", e)
        }

        updateTileState()
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val enabled = SettingsManager(this).isProtectionEnabled()

        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (enabled) "Active" else "Inactive"
        }

        tile.updateTile()
    }
}
