package net.lenni0451.fileexplorer.network

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.os.Environment
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.ServerSettings
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.server.Credentials
import net.lenni0451.fileexplorer.server.ServerAccess
import net.lenni0451.fileexplorer.server.ftp.VfsFtpServer
import net.lenni0451.fileexplorer.server.http.HttpFileServer
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.net.BindException
import java.net.Inet4Address
import java.net.NetworkInterface
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

sealed interface ServerState {
    data object Stopped : ServerState
    data object Starting : ServerState

    /** Ports are null for servers that are turned off. */
    data class Running(val ftpPort: Int?, val httpPort: Int?, val settings: ServerSettings, val root: VfsPath) : ServerState

    sealed interface Failure : ServerState
    data class PortInUse(val port: Int) : Failure
    data class Failed(val message: String) : Failure
}

/**
 * Runs the FTP and web server. They live here, process-wide, and [ServerService] only keeps the process in the
 * foreground while they run. Changing a setting while running restarts them with the new one.
 */
@Singleton
class ServerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val registry: Provider<VfsRegistry>,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)
    val state: StateFlow<ServerState> = _state.asStateFlow()

    private val _addresses = MutableStateFlow(findAddresses())

    /** This device's IPv4 addresses in local networks (Wi-Fi, hotspot, Ethernet), best one first. */
    val addresses: StateFlow<List<String>> = _addresses.asStateFlow()

    private val lock = Mutex()
    private var job: Job? = null
    private var ftp: VfsFtpServer? = null
    private var http: HttpFileServer? = null

    init {
        // The addresses change when Wi-Fi or the hotspot go on or off.
        context.getSystemService<ConnectivityManager>()?.registerNetworkCallback(
            NetworkRequest.Builder().build(),
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = refreshAddresses()
                override fun onLost(network: Network) = refreshAddresses()
                override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) = refreshAddresses()
            },
        )
    }

    fun refreshAddresses() {
        _addresses.value = findAddresses()
    }

    fun start() {
        if (job?.isActive == true) return
        _state.value = ServerState.Starting
        ContextCompat.startForegroundService(context, Intent(context, ServerService::class.java))
        job = scope.launch {
            settings.ensureServerPassword()
            // Each settings change restarts the servers with it.
            settings.server.collect { config -> lock.withLock { restart(config) } }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        scope.launch {
            lock.withLock { stopServers() }
            _state.value = ServerState.Stopped
        }
    }

    /** Clears a failure shown on the screen. */
    fun dismissFailure() {
        if (_state.value is ServerState.Failure) _state.value = ServerState.Stopped
    }

    private suspend fun restart(config: ServerSettings) {
        stopServers()
        if (!config.anyEnabled) {
            stop()
            return
        }
        val root = rootOf(config)
        val access = ServerAccess(
            registry = registry.get(),
            root = root,
            readOnly = config.readOnly,
            showHidden = config.showHidden,
            credentials = if (config.anonymous) null else Credentials(config.username, config.password),
        )
        var port = 0
        try {
            withContext(Dispatchers.IO) {
                val ftpPort = if (config.ftpEnabled) {
                    port = config.ftpPort
                    VfsFtpServer(access, config.ftpPort).also { ftp = it }.start()
                } else null
                val httpPort = if (config.httpEnabled) {
                    port = config.httpPort
                    HttpFileServer(access, config.httpPort).also { http = it }.start()
                } else null
                _state.value = ServerState.Running(ftpPort, httpPort, config, root)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Starting the servers failed", e)
            stopServers()
            job?.cancel()
            job = null
            _state.value = if (e.isBindFailure()) ServerState.PortInUse(port) else ServerState.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun stopServers() = withContext(Dispatchers.IO) {
        runCatching { ftp?.stop() }
        runCatching { http?.stop() }
        ftp = null
        http = null
    }

    fun rootOf(config: ServerSettings): VfsPath =
        config.root.takeIf { it.isNotEmpty() }?.let { runCatching { VfsPath.parse(it) }.getOrNull() }
            ?: @Suppress("DEPRECATION") VfsPath.local(Environment.getExternalStorageDirectory().absolutePath)

    suspend fun settingsNow(): ServerSettings = settings.server.first()

    private fun Throwable.isBindFailure(): Boolean =
        generateSequence(this) { it.cause }.any { it is BindException || it.message?.contains("Address already in use") == true }

    private companion object {
        const val TAG = "ServerController"

        /** Mobile data and VPN interfaces: other devices can't reach the phone there. */
        val IGNORED_INTERFACES = listOf("rmnet", "ccmni", "v4-", "tun", "dummy", "ipsec", "clat")

        fun findAddresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && IGNORED_INTERFACES.none { prefix -> it.name.startsWith(prefix) } }
                .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
                .flatMap { nif -> nif.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress } }
                .mapNotNull { it.hostAddress }
                .distinct()
        }.getOrDefault(emptyList())
    }
}
