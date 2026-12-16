package dev.inkframe

import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Android Quick Settings Tile ("Inkframe Focus") letting users toggle their favorite
 * offline procedural ambient soundscape straight from the notification shade.
 * Long-pressing the tile opens [FocusStudioActivity].
 */
class InkframeFocusTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        if (AmbientSoundscapeEngine.activePreset != null) {
            AmbientSoundscapeEngine.stop()
        } else {
            val savedName = getSharedPreferences("reader", Context.MODE_PRIVATE)
                .getString("last-soundscape", null)
            val preset = SoundscapePreset.entries.firstOrNull { it.name == savedName }
                ?: SoundscapePreset.GENTLE_RAIN
            AmbientSoundscapeEngine.start(this, preset)
        }
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val active = AmbientSoundscapeEngine.activePreset
        tile.state = if (active != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Inkframe Focus"
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = active?.label ?: "Off · Tap for Rain"
        }
        tile.updateTile()
    }
}

