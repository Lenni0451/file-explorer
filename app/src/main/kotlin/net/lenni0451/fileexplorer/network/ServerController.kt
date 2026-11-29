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
import net.lenni0451.fileexplorer.server.http.WebOptions
import net.lenni0451.fileexplorer.server.http.WebTexts
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.ui.theme.DisplayFormat
import net.lenni0451.fileexplorer.data.TrashRepository
import net.lenni0451.fileexplorer.ops.RecycleBin
import net.lenni0451.fileexplorer.vfs.media.MediaIndex
import android.icu.text.PluralRules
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
    private val trash: TrashRepository,
    private val mediaIndex: MediaIndex,
) {
    private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)
    val state: StateFlow<ServerState> = _state.asStateFlow()

    private val _addresses = MutableStateFlow(findAddresses())

    /** This device's IPv4 addresses in local networks (Wi-Fi, hotspot, Ethernet), best one first. */
    val addresses: StateFlow<List<String>> = _addresses.asStateFlow()

    private val lock = Mutex()
    @Volatile private var job: Job? = null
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
            lock.withLock {
                // Started again in the meantime: that start replaces the servers itself.
                if (job != null) return@withLock
                stopServers()
                _state.value = ServerState.Stopped
            }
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
        val vfs = registry.get()
        val recycleBin = config.recycleBin && trash.supports(root)
        val access = ServerAccess(
            registry = vfs,
            root = root,
            readOnly = config.readOnly,
            showHidden = config.showHidden,
            followLinks = config.followLinks,
            credentials = if (config.anonymous) null else Credentials(config.username, config.password),
            remover = { path ->
                if (recycleBin) RecycleBin.moveToTrash(vfs, trash, path) else vfs.fileSystemFor(path).delete(path)
                // Gone from the gallery and the library, too.
                path.parent?.let { mediaIndex.scan(listOf(it)) }
            },
            keepsDeleted = recycleBin,
        )
        val web = WebOptions(
            viewInBrowser = config.viewInBrowser,
            binarySizes = DisplayFormat.current.binarySizes,
            texts = webTexts(),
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
                    HttpFileServer(access, config.httpPort, web).also { http = it }.start()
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

    /** The web page's texts in the app's language. */
    private fun webTexts(): WebTexts {
        val res = context.resources
        val strings = WEB_STRINGS.mapValues { (_, id) -> res.getString(id) }
        // The language of the texts actually used: the phone's may have no translation (English is used then).
        val locale = java.util.Locale.forLanguageTag(res.getString(R.string.web_language))
        val rules = PluralRules.forLocale(locale)
        // One text per plural category of the language, found by trying counts until each category showed up.
        fun plural(id: Int): Map<String, String> = buildMap {
            for (n in 0..PLURAL_PROBES) {
                val category = rules.select(n.toDouble())
                if (category !in this) put(category, res.getQuantityString(id, n))
            }
        }
        return WebTexts(locale.toLanguageTag(), strings, WEB_PLURALS.mapValues { (_, id) -> plural(id) })
    }

    fun rootOf(config: ServerSettings): VfsPath =
        config.root.takeIf { it.isNotEmpty() }?.let { runCatching { VfsPath.parse(it) }.getOrNull() }
            ?: @Suppress("DEPRECATION") VfsPath.local(Environment.getExternalStorageDirectory().absolutePath)

    suspend fun settingsNow(): ServerSettings = settings.server.first()

    private fun Throwable.isBindFailure(): Boolean =
        generateSequence(this) { it.cause }.any { it is BindException || it.message?.contains("Address already in use") == true }

    private companion object {
        const val TAG = "ServerController"
        const val PLURAL_PROBES = 200

        /** Keys of the web page's texts (see index.html) and their translations. */
        val WEB_STRINGS = mapOf(
            "app_name" to R.string.app_name,
            "home" to R.string.web_home,
            "upload" to R.string.web_upload,
            "new_folder" to R.string.web_new_folder,
            "download" to R.string.web_download,
            "download_zip" to R.string.web_download_zip,
            "rename" to R.string.web_rename,
            "delete" to R.string.web_delete,
            "select_all" to R.string.web_select_all,
            "name" to R.string.web_name,
            "size" to R.string.web_size,
            "modified" to R.string.web_modified,
            "empty" to R.string.web_empty,
            "drop" to R.string.web_drop,
            "open_failed" to R.string.web_open_failed,
            "folder_name" to R.string.web_folder_name,
            "new_name" to R.string.web_new_name,
            "delete_one" to R.string.web_delete_one,
            "trash_one" to R.string.web_trash_one,
            "replace" to R.string.web_replace,
            "already_exists" to R.string.web_already_exists,
            "failed" to R.string.web_failed,
            "connection_lost" to R.string.web_connection_lost,
            "close" to R.string.web_close,
            "open_anyway" to R.string.web_open_anyway,
            "no_preview" to R.string.web_no_preview,
        )
        val WEB_PLURALS = mapOf(
            "delete_many" to R.plurals.web_delete_many,
            "trash_many" to R.plurals.web_trash_many,
        )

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
