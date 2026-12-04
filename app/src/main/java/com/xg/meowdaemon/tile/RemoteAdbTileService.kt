package com.xg.meowdaemon.tile

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.xg.meowdaemon.root.RemoteAdbController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 下拉快捷设置磁贴：一键开启/关闭远程 ADB 调试（端口 5555）。
 */
@RequiresApi(Build.VERSION_CODES.N)
class RemoteAdbTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        super.onStartListening()
        scope.launch {
            val status = RemoteAdbController.queryStatus()
            withContext(Dispatchers.Main) {
                applyTileState(status.enabled, status.port)
            }
        }
    }

    override fun onClick() {
        super.onClick()
        val currentlyActive = qsTile?.state == Tile.STATE_ACTIVE
        scope.launch {
            val result = RemoteAdbController.setRemoteAdbEnabled(!currentlyActive)
            withContext(Dispatchers.Main) {
                applyTileState(result.status.enabled, result.status.port)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun applyTileState(enabled: Boolean, port: Int) {
        qsTile?.apply {
            state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = if (enabled) "远程ADB:$port" else "远程 ADB"
            updateTile()
        }
    }
}
