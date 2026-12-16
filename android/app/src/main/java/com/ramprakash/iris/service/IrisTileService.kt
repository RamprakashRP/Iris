package com.ramprakash.iris.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.ramprakash.iris.IrisApplication
import com.ramprakash.iris.MainActivity
import com.ramprakash.iris.diagnostics.IrisDiagnostics

/**
 * Samsung Quick Settings tile (Module 5 M5.5) allowing 1-tap toggle between Iris background mode
 * and normal stock Ray-Ban Meta behavior from anywhere on the phone.
 */
class IrisTileService : TileService() {
  companion object {
    fun requestRefresh(context: Context) {
      runCatching {
        requestListeningState(context, ComponentName(context, IrisTileService::class.java))
      }
    }
  }

  override fun onStartListening() {
    super.onStartListening()
    syncTile()
  }

  override fun onClick() {
    super.onClick()
    val app = applicationContext as? IrisApplication ?: return
    val currentlyOn = app.runtime.uiState.value.masterEnabled
    if (currentlyOn) {
      app.runtime.setMasterActive(false)
      syncTile()
    } else {
      val started = app.runtime.setMasterActive(true)
      syncTile()
      if (!started) {
        // Android 14+ requires foreground context to start microphone FGS if permissions or top-state block it.
        val intent =
            Intent(this, MainActivity::class.java).apply {
              addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        runCatching {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi =
                PendingIntent.getActivity(
                    this,
                    1,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            startActivityAndCollapse(pi)
          } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
          }
        }.onFailure { e -> IrisDiagnostics.log("Tile", "Could not open MainActivity: ${e.message}") }
      }
    }
  }

  private fun syncTile() {
    val tile = qsTile ?: return
    val app = applicationContext as? IrisApplication
    val active = app?.runtime?.uiState?.value?.masterEnabled == true
    tile.label = "Iris Glasses"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      tile.subtitle = if (active) "Active" else "Stock Mode"
    }
    tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
    tile.updateTile()
  }
}
