package com.mihomo.tproxy

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.mihomo.tproxy.core.CoreManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Quick Settings tile: one tap to start / stop the proxy without opening the app.
 * Shares the application's [AppContainer] so pause state and DataStore settings stay consistent.
 */
class QuickTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        refreshTile()
    }

    override fun onClick() {
        scope.launch {
            val container = applicationContext.appContainer
            val core = container.coreRepo.core
            runCatching {
                if (core.status()) {
                    container.settingsRepo.setPaused(false)
                    core.stop()
                } else {
                    container.settingsRepo.setPaused(false)
                    core.start()
                }
            }
            delay(800)
            refreshTile()
        }
    }

    private fun refreshTile() {
        scope.launch {
            val container = applicationContext.appContainer
            val running = runCatching { CoreManager(applicationContext).status() }.getOrDefault(false)
            val paused = running && container.settingsRepo.paused.value
            withContext(Dispatchers.Main) {
                qsTile?.let { tile ->
                    tile.state = if (running && !paused) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    tile.label = "TunClash"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        tile.subtitle = when {
                            !running -> "未运行"
                            paused -> "已暂停"
                            else -> "已连接"
                        }
                    }
                    tile.updateTile()
                }
            }
        }
    }
}
