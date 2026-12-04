package com.xg.meowdaemon.tile

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.xg.meowdaemon.common.DaemonPrefs

/**
 * 下拉快捷设置磁贴：一键切换伪息屏。
 */
@RequiresApi(Build.VERSION_CODES.N)
class FakeScreenTileService : TileService() {

    private var isFakeOff = false

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (isFakeOff) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "伪息屏"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        isFakeOff = !isFakeOff
        DaemonPrefs.toggleFakeScreen(this)
        qsTile?.apply {
            state = if (isFakeOff) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
