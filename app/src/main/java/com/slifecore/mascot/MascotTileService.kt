package com.slifecore.mascot

import android.content.Intent
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** クイック設定（通知パネルを下ろしたところ）のタイル：タップで出す／しまう */
class MascotTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        render()
    }

    override fun onClick() {
        super.onClick()
        if (MascotService.running) {
            MascotService.send(this, MascotService.ACTION_QUIT)
        } else {
            // 裏から常駐を始めることはできないので、設定画面を一瞬開いて出してもらう
            val i = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_AUTO_SHOW, Settings.canDrawOverlays(this))
            startActivityAndCollapseCompat(i)
        }
        qsTile?.let {
            it.state = if (MascotService.running) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            it.updateTile()
        }
    }

    private fun render() {
        val t = qsTile ?: return
        t.state = if (MascotService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.updateTile()
    }

    @Suppress("DEPRECATION")
    private fun startActivityAndCollapseCompat(i: Intent) {
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            val pi = android.app.PendingIntent.getActivity(
                this, 0, i, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pi)
        } else {
            startActivityAndCollapse(i)
        }
    }
}
