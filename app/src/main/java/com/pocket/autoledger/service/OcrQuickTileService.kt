package com.pocket.autoledger.service

import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

/**
 * Android Quick Settings Tile ("识图记账"):
 * Lets the user pull down Control Center / Quick Settings and tap once to dismiss the shade
 * and run offline OCR screen capture on the underlying payment screen without opening the app.
 */
class OcrQuickTileService : TileService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val started = AutoLedgerAccessibilityService.requestShadeDismissAndRecognize()
        if (!started) {
            mainHandler.post {
                Toast.makeText(
                    applicationContext,
                    "请先开启 HarvestBill 无障碍服务后再使用快捷识图",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val alive = AutoLedgerAccessibilityService.isRunning
        tile.label = "识图记账"
        tile.state = if (alive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
