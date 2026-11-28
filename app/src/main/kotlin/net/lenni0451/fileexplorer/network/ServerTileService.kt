package net.lenni0451.fileexplorer.network

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.MainActivity
import net.lenni0451.fileexplorer.R
import javax.inject.Inject

/**
 * Quick settings tile for PC access: on and off without opening the app, with the address while it runs.
 * When a permission is still missing (notifications, local network access) it opens the PC access screen,
 * which asks for it.
 */
@AndroidEntryPoint
class ServerTileService : TileService() {
    @Inject lateinit var controller: ServerController

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listening: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        listening = scope.launch {
            combine(controller.state, controller.addresses, ::Pair).collect { (state, addresses) -> update(state, addresses) }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        when (controller.state.value) {
            is ServerState.Running, ServerState.Starting -> controller.stop()
            else -> if (permissionsMissing()) openScreen() else unlockAndRun { controller.start() }
        }
    }

    private fun update(state: ServerState, addresses: List<String>) {
        val tile = qsTile ?: return
        val on = state is ServerState.Running || state == ServerState.Starting
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.server_title_short)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (state) {
                is ServerState.Running -> {
                    val port = state.httpPort ?: state.ftpPort
                    addresses.firstOrNull()?.let { if (port != null) "$it:$port" else it } ?: getString(R.string.tile_server_on)
                }
                ServerState.Starting -> getString(R.string.tile_server_starting)
                else -> getString(R.string.tile_server_off)
            }
        }
        tile.updateTile()
    }

    private fun permissionsMissing(): Boolean {
        val notifications = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        val localNetwork = Build.VERSION.SDK_INT >= LOCAL_NETWORK_SDK &&
            ContextCompat.checkSelfPermission(this, LOCAL_NETWORK_PERMISSION) != PackageManager.PERMISSION_GRANTED
        return notifications || localNetwork
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openScreen() {
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(ServerService.EXTRA_SHOW_SERVER, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private companion object {
        const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
        const val LOCAL_NETWORK_SDK = 37
    }
}
