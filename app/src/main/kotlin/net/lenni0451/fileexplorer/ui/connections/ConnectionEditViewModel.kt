package net.lenni0451.fileexplorer.ui.connections

import net.lenni0451.fileexplorer.network.FoundServer
import net.lenni0451.fileexplorer.network.DiscoveryTarget
import net.lenni0451.fileexplorer.network.ServerDiscovery
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.data.ConnectionRepository
import net.lenni0451.fileexplorer.data.RemoteProviders
import net.lenni0451.fileexplorer.navigation.ConnectionEditRoute
import net.lenni0451.fileexplorer.vfs.VfsException
import javax.inject.Inject

sealed interface TestState {
    data object Idle : TestState
    data object Running : TestState
    data object Success : TestState
    data class Failed(val error: VfsException) : TestState
}

data class FoundServers(val servers: List<FoundServer>, val searching: Boolean)

data class ConnectionEditState(
    val loaded: Boolean = false,
    val isNew: Boolean = true,
    val form: RemoteConnection = RemoteConnection(protocol = RemoteProtocol.SMB, host = ""),
    val test: TestState = TestState.Idle,
    /** The server presented an identity that has to be confirmed before connecting. */
    val trustPrompt: VfsException.Untrusted? = null,
    val keyError: Boolean = false,
) {
    val canSave: Boolean get() = normalized(form).host.isNotBlank()
}

@HiltViewModel
class ConnectionEditViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repository: ConnectionRepository,
    private val providers: RemoteProviders,
    private val discovery: ServerDiscovery,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<ConnectionEditRoute>()

    private val _state = MutableStateFlow(ConnectionEditState())
    val state: StateFlow<ConnectionEditState> = _state.asStateFlow()

    private val _saved = Channel<Unit>(Channel.CONFLATED)
    val saved = _saved.receiveAsFlow()

    private var testJob: Job? = null

    /** Servers of the form's protocol found in the local network; null while that list isn't shown. */
    private val _found = MutableStateFlow<FoundServers?>(null)
    val found: StateFlow<FoundServers?> = _found.asStateFlow()
    private var findJob: Job? = null

    fun findServers() {
        findJob?.cancel()
        _found.value = FoundServers(emptyList(), searching = true)
        val form = _state.value.form
        // The protocol's usual port, and the one in the form if that's a different one (a server on 2222).
        val usual = form.copy(port = 0).effectivePort
        val target = DiscoveryTarget(form.protocol, listOf(usual, form.effectivePort).distinct(), https = form.webdavHttps)
        findJob = viewModelScope.launch {
            discovery.discover(target).collect { list -> _found.update { it?.copy(servers = list) } }
            _found.update { it?.copy(searching = false) }
        }
    }

    fun closeFinder() {
        findJob?.cancel()
        _found.value = null
    }

    /** Takes a found server's address (more dependable than its name on Android) and its name as the label. */
    fun pickServer(server: FoundServer) {
        edit { form ->
            val https = if (form.protocol == RemoteProtocol.WEBDAV) server.https else form.webdavHttps
            val usual = form.copy(port = 0, webdavHttps = https).effectivePort
            form.copy(
                host = listOfNotNull(server.address, server.path).joinToString("/"),
                port = if (server.port == usual) 0 else server.port,
                webdavHttps = https,
                label = form.label.ifBlank { server.name.orEmpty() },
            )
        }
        closeFinder()
    }

    init {
        viewModelScope.launch {
            val existing = if (route.id != 0L) repository.connection(route.id) else null
            _state.value = if (existing != null) {
                ConnectionEditState(loaded = true, isNew = false, form = existing)
            } else {
                val protocol = route.protocol?.let { runCatching { RemoteProtocol.valueOf(it) }.getOrNull() } ?: RemoteProtocol.SMB
                ConnectionEditState(loaded = true, form = RemoteConnection(protocol = protocol, host = ""))
            }
        }
    }

    fun edit(change: (RemoteConnection) -> RemoteConnection) {
        testJob?.cancel()
        _state.update { s ->
            val next = change(s.form).let { n ->
                // A WebDAV address typed with its scheme sets the HTTPS switch to match it right away.
                if (n.protocol != RemoteProtocol.WEBDAV || n.host == s.form.host) n
                else when {
                    n.host.trim().startsWith("https://", ignoreCase = true) -> n.copy(webdavHttps = true)
                    n.host.trim().startsWith("http://", ignoreCase = true) -> n.copy(webdavHttps = false)
                    else -> n
                }
            }
            // A different server (or protocol) has a different identity.
            val keepTrust = next.host == s.form.host && next.protocol == s.form.protocol && next.effectivePort == s.form.effectivePort
            s.copy(form = if (keepTrust) next else next.copy(trustedFingerprint = ""), test = TestState.Idle)
        }
    }

    fun importKey(uri: Uri) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        // Key files are small; anything big isn't a key.
                        val buffer = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(8192)
                        while (buffer.size() <= MAX_KEY_BYTES) {
                            val n = input.read(chunk)
                            if (n < 0) break
                            buffer.write(chunk, 0, n)
                        }
                        buffer.takeIf { it.size() <= MAX_KEY_BYTES }?.toByteArray()?.decodeToString()
                    }
                }.getOrNull()
            }
            val valid = text != null && "PRIVATE KEY" in text
            if (valid) edit { it.copy(privateKey = text) }
            _state.update { it.copy(keyError = !valid) }
        }
    }

    fun test() {
        testJob?.cancel()
        val connection = normalized(_state.value.form)
        _state.update { it.copy(test = TestState.Running) }
        testJob = viewModelScope.launch {
            val result = try {
                providers.test(connection)
                TestState.Success
            } catch (e: VfsException.Untrusted) {
                _state.update { it.copy(trustPrompt = e) }
                TestState.Idle
            } catch (e: VfsException) {
                TestState.Failed(e)
            }
            _state.update { it.copy(test = result) }
        }
    }

    fun trust(fingerprint: String) {
        _state.update { it.copy(form = it.form.copy(trustedFingerprint = fingerprint), trustPrompt = null) }
        test()
    }

    fun dismissTrust() = _state.update { it.copy(trustPrompt = null) }

    fun save() {
        val connection = normalized(_state.value.form)
        if (connection.host.isBlank()) return
        viewModelScope.launch {
            repository.save(connection)
            _saved.send(Unit)
        }
    }

    fun delete() {
        viewModelScope.launch {
            if (route.id != 0L) repository.delete(route.id)
            _saved.send(Unit)
        }
    }

    private companion object {
        const val MAX_KEY_BYTES = 64 * 1024
    }
}

/**
 * Accepts what people paste into the host field: `smb://host/share/dir`, `host/share`, `host:2121`. The
 * extra parts move into the port and path fields.
 */
internal fun normalized(form: RemoteConnection): RemoteConnection {
    if (form.protocol == RemoteProtocol.WEBDAV) return normalizedWebDav(form)
    var host = form.host.trim().substringAfter("://").replace('\\', '/').trimStart('/')
    var path = form.path.trim()
    var port = form.port
    val slash = host.indexOf('/')
    if (slash >= 0) {
        if (path.isEmpty()) path = host.substring(slash + 1)
        host = host.substring(0, slash)
    }
    host = host.substringAfter('@') // user@host
    val colon = host.lastIndexOf(':')
    // host:port, but not a bare IPv6 address
    if (colon > 0 && host.count { it == ':' } == 1) {
        host.substring(colon + 1).toIntOrNull()?.let { if (port == 0) port = it }
        host = host.substring(0, colon)
    }
    return form.copy(host = host.removePrefix("[").removeSuffix("]"), path = path.trim('/'), port = port)
}

/**
 * A WebDAV address keeps its path in the host field (it is the server's WebDAV root, like Nextcloud's
 * `/remote.php/dav/files/name`, not a folder to start in); "http://" or "https://" sets the HTTPS switch and a
 * port in it moves to the port field.
 */
private fun normalizedWebDav(form: RemoteConnection): RemoteConnection {
    val raw = form.host.trim()
    val https = when {
        raw.startsWith("https://", ignoreCase = true) -> true
        raw.startsWith("http://", ignoreCase = true) -> false
        else -> form.webdavHttps
    }
    val rest = raw.substringAfter("://").trimEnd('/')
    var hostPart = rest.substringBefore('/')
    val root = rest.substringAfter('/', "").trim('/')
    var port = form.port
    val colon = hostPart.lastIndexOf(':')
    if (colon > 0 && hostPart.count { it == ':' } == 1) {
        hostPart.substring(colon + 1).toIntOrNull()?.let { if (port == 0) port = it }
        hostPart = hostPart.substring(0, colon)
    }
    hostPart = hostPart.substringAfter('@')
    return form.copy(
        host = listOf(hostPart, root).filter { it.isNotEmpty() }.joinToString("/"),
        port = port,
        webdavHttps = https,
        path = form.path.trim().trim('/'),
    )
}
