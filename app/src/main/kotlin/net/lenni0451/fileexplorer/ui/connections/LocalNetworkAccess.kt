package net.lenni0451.fileexplorer.ui.connections

import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import net.lenni0451.fileexplorer.R

/** Android 17 asks before apps may talk to devices in the local network. */
private const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
private const val LOCAL_NETWORK_SDK = 37

/**
 * Wraps [action] so that it first asks for local network access where Android requires it. The action runs
 * either way: servers on the internet don't need the permission.
 */
@Composable
fun <T> rememberLocalNetworkAccess(action: (T) -> Unit): (T) -> Unit {
    val context = LocalContext.current
    val current by rememberUpdatedState(action)
    var pending by remember { mutableStateOf<List<T>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(context, R.string.permission_local_network_denied, Toast.LENGTH_LONG).show()
        pending.forEach { current(it) }
        pending = emptyList()
    }
    return remember(launcher) {
        { value: T ->
            val needed = Build.VERSION.SDK_INT >= LOCAL_NETWORK_SDK &&
                ContextCompat.checkSelfPermission(context, LOCAL_NETWORK_PERMISSION) != PackageManager.PERMISSION_GRANTED
            if (needed) {
                pending = pending + value
                launcher.launch(LOCAL_NETWORK_PERMISSION)
            } else {
                current(value)
            }
        }
    }
}
