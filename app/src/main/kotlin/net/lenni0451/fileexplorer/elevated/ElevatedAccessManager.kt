package net.lenni0451.fileexplorer.elevated

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.BuildConfig
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.ElevatedMode
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.vfs.local.ElevatedAccess
import net.lenni0451.fileexplorer.vfs.local.ElevatedFiles
import rikka.shizuku.Shizuku
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ElevatedState {
    data object Off : ElevatedState
    data object Connecting : ElevatedState
    data object Connected : ElevatedState
    data object ShizukuNotInstalled : ElevatedState
    data object ShizukuNotRunning : ElevatedState
    data object ShizukuPermissionNeeded : ElevatedState
    data object ShizukuPermissionDenied : ElevatedState
    data object NoRoot : ElevatedState
    data class Failed(val message: String) : ElevatedState
}

/**
 * Connects [ElevatedFileService] through Shizuku or root, as the user chose, and hands it to the local file
 * system. Reconnects when Shizuku starts later or the service dies.
 */
@Singleton
class ElevatedAccessManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) : ElevatedAccess {
    @Volatile private var files: ElevatedFiles? = null
    override fun current(): ElevatedFiles? = files

    /** The connected service itself, for what isn't file access (installing apps). */
    @Volatile var service: IElevatedFileService? = null
        private set

    private val _state = MutableStateFlow<ElevatedState>(ElevatedState.Off)
    val state: StateFlow<ElevatedState> = _state.asStateFlow()

    private var mode = ElevatedMode.OFF
    private var shizukuBound = false
    private var rootBound = false

    /** The connection of the current binding; callbacks of an earlier one are ignored. */
    private var active: ServiceConnection? = null

    /**
     * A connection for one binding. libsu reports a disconnect also when the app unbinds on purpose (right away,
     * inside `unbind`): that must not bind again, or switching root off would keep it on.
     */
    private fun newConnection() = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (active !== this) return
            if (binder == null || !binder.pingBinder()) {
                _state.value = ElevatedState.Failed("The service didn't start")
                return
            }
            val connected = IElevatedFileService.Stub.asInterface(binder)
            service = connected
            files = BinderElevatedFiles(connected)
            _state.value = ElevatedState.Connected
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            if (active !== this) return
            active = null
            files = null
            service = null
            shizukuBound = false
            rootBound = false
            // Shizuku stopped, or the service process died: try again (Shizuku's listener catches a restart).
            if (mode != ElevatedMode.OFF) connect()
        }
    }

    private val shizukuArgs by lazy {
        // A new version after each install, so Shizuku doesn't keep a service with old code running.
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        Shizuku.UserServiceArgs(ComponentName(context.packageName, ElevatedFileService::class.java.name))
            .daemon(false)
            .processNameSuffix("elevated")
            .debuggable(BuildConfig.DEBUG)
            .version((installed / 1000 % Int.MAX_VALUE).toInt())
    }

    /** Called once by the application. */
    fun start() {
        Shizuku.addBinderReceivedListenerSticky { if (mode == ElevatedMode.SHIZUKU) connect() }
        Shizuku.addBinderDeadListener { if (mode == ElevatedMode.SHIZUKU) connect() }
        Shizuku.addRequestPermissionResultListener { code, result ->
            if (code == PERMISSION_REQUEST && mode == ElevatedMode.SHIZUKU) {
                if (result == PackageManager.PERMISSION_GRANTED) connect() else _state.value = ElevatedState.ShizukuPermissionDenied
            }
        }
        scope.launch {
            settings.elevatedMode.collect { newMode ->
                withContext(Dispatchers.Main) {
                    if (newMode != mode) {
                        disconnect()
                        mode = newMode
                        connect()
                    }
                }
            }
        }
    }

    /** Tries again, e.g. after the user started Shizuku. */
    fun retry() {
        scope.launch(Dispatchers.Main) { connect() }
    }

    /** Asks Shizuku for permission; the answer arrives in the listener above. */
    fun requestShizukuPermission() {
        runCatching { Shizuku.requestPermission(PERMISSION_REQUEST) }
            .onFailure { _state.value = ElevatedState.ShizukuNotRunning }
    }

    /** Opens the Shizuku app (to start it), if it is installed. */
    fun shizukuLaunchIntent(): Intent? = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)

    private fun connect() {
        if (files != null) {
            _state.value = ElevatedState.Connected
            return
        }
        when (mode) {
            ElevatedMode.OFF -> _state.value = ElevatedState.Off
            ElevatedMode.SHIZUKU -> connectShizuku()
            ElevatedMode.ROOT -> connectRoot()
        }
    }

    private fun connectShizuku() {
        _state.value = when {
            !Shizuku.pingBinder() ->
                if (shizukuLaunchIntent() == null && !isInstalled(SHIZUKU_PACKAGE)) ElevatedState.ShizukuNotInstalled
                else ElevatedState.ShizukuNotRunning
            Shizuku.isPreV11() -> ElevatedState.Failed("Shizuku is too old; please update it")
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> ElevatedState.ShizukuPermissionNeeded
            else -> {
                if (!shizukuBound) {
                    val connection = newConnection().also { active = it }
                    try {
                        Shizuku.bindUserService(shizukuArgs, connection)
                        shizukuBound = true
                    } catch (e: Exception) {
                        active = null
                        Log.w(TAG, "Binding the Shizuku service failed", e)
                        return run { _state.value = ElevatedState.Failed(e.message ?: e.javaClass.simpleName) }
                    }
                }
                ElevatedState.Connecting
            }
        }
    }

    private fun connectRoot() {
        _state.value = ElevatedState.Connecting
        // libsu keeps its first shell: one without root (denied, or not allowed yet) would answer every retry.
        Shell.getCachedShell()?.takeIf { !it.isRoot }?.let { runCatching { it.close() } }
        // Asking su may show the root manager's prompt and takes a moment.
        Shell.getShell { shell ->
            if (mode != ElevatedMode.ROOT) return@getShell
            if (!shell.isRoot) {
                _state.value = ElevatedState.NoRoot
                return@getShell
            }
            if (!rootBound) {
                val connection = newConnection().also { active = it }
                RootService.bind(Intent(context, ElevatedRootService::class.java), connection)
                rootBound = true
            }
        }
    }

    private fun disconnect() {
        val connection = active
        // First, so the disconnect that unbinding reports is ignored.
        active = null
        files = null
        service = null
        if (connection != null) {
            if (shizukuBound) runCatching { Shizuku.unbindUserService(shizukuArgs, connection, true) }
            if (rootBound) runCatching { RootService.unbind(connection) }
        }
        shizukuBound = false
        rootBound = false
    }

    private fun isInstalled(packageName: String) =
        runCatching { context.packageManager.getPackageInfo(packageName, 0) }.isSuccess

    private companion object {
        const val TAG = "ElevatedAccess"
        const val PERMISSION_REQUEST = 4711
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}
