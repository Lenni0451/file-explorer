package net.lenni0451.fileexplorer.network

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager
import net.lenni0451.fileexplorer.core.model.Timing
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.cancellableIo
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A file server found in the local network: its address, the port it answered on and, if it told one, its name.
 * [https] and [path] only for WebDAV: whether it speaks HTTPS, and its WebDAV root if it announced one.
 */
data class FoundServer(
    val address: String,
    val name: String?,
    val port: Int,
    val https: Boolean = false,
    val path: String? = null,
)

/** What to look for: servers of [protocol] on [ports]; for WebDAV, [https] says how to talk to them. */
data class DiscoveryTarget(val protocol: RemoteProtocol, val ports: List<Int>, val https: Boolean = true)

/**
 * Finds file servers in the local network, several ways at once: devices announcing the protocol's DNS-SD
 * service (NAS boxes, Macs), a sweep of the own subnet for the protocol's ports (anything, Windows included),
 * and for what that finds the NetBIOS name it answers with (Windows, Samba), or the router's name for it
 * (reverse DNS). An open port alone isn't proof enough for most protocols: FTP and SSH servers must greet
 * like one, a web server must answer like WebDAV.
 */
@Singleton
class ServerDiscovery @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
) {
    /** The servers found so far (sorted, growing); completes when the search is over. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun discover(target: DiscoveryTarget): Flow<List<FoundServer>> = channelFlow {
        val found = LinkedHashMap<Pair<String, Int>, FoundServer>()
        val lock = Mutex()
        suspend fun add(server: FoundServer) {
            val key = server.address to server.port
            val list = lock.withLock {
                val known = found[key]
                if (known != null && (known.name != null || server.name == null) && (known.path != null || server.path == null)) return
                found[key] = server.copy(name = server.name ?: known?.name, path = server.path ?: known?.path)
                found.values.sortedWith(
                    compareBy<FoundServer> { it.name == null }.thenBy { it.name?.lowercase() }
                        .thenBy { sortKey(it.address) }.thenBy { it.port },
                )
            }
            send(list)
        }
        send(emptyList())
        val timings = settings.timings.first()
        coroutineScope {
            for ((type, https) in serviceTypes(target)) {
                launch {
                    withTimeoutOrNull(timings[Timing.SCAN_LISTEN]) {
                        announced(type) { info ->
                            val address = (info.host as? Inet4Address)?.hostAddress ?: return@announced
                            val path = info.attributes["path"]?.decodeToString()?.trim('/')?.takeIf { it.isNotEmpty() }
                            add(FoundServer(address, info.serviceName, info.port, https, path))
                        }
                    }
                }
            }
            launch {
                val names = mutableMapOf<String, kotlinx.coroutines.Deferred<String?>>()
                sweep(target, timings[Timing.SCAN_PROBE].toInt()).forEach { (address, port) ->
                    launch { add(FoundServer(address, null, port, target.https)) }
                    val name = names.getOrPut(address) { async { nameOf(address) } }
                    launch { name.await()?.let { add(FoundServer(address, it, port, target.https)) } }
                }
            }
        }
    }

    /** DNS-SD service types of [target]'s protocol, with whether they mean HTTPS (only WebDAV tells). */
    private fun serviceTypes(target: DiscoveryTarget): List<Pair<String, Boolean>> = when (target.protocol) {
        RemoteProtocol.SMB -> listOf("_smb._tcp" to false)
        RemoteProtocol.FTP -> listOf("_ftp._tcp" to false)
        RemoteProtocol.SFTP -> listOf("_sftp-ssh._tcp" to false, "_ssh._tcp" to false)
        RemoteProtocol.WEBDAV -> listOf("_webdav._tcp" to false, "_webdavs._tcp" to true)
    }

    // --- Subnet sweep ---

    /** Addresses in the own subnet (at most a /24 around this device) with a server of [target] on one of its ports. */
    private suspend fun sweep(target: DiscoveryTarget, probeMillis: Int): List<Pair<String, Int>> = withContext(Dispatchers.IO.limitedParallelism(SWEEP_PARALLEL)) {
        val own = ownAddress() ?: return@withContext emptyList()
        val base = own.address.copyOf()
        val ownLast = base[3].toInt() and 0xFF
        coroutineScope {
            (1..254).filter { it != ownLast }.flatMap { last ->
                val bytes = base.copyOf().also { it[3] = last.toByte() }
                val address = InetAddress.getByAddress(bytes)
                target.ports.distinct().map { port ->
                    async { (address.hostAddress!! to port).takeIf { probe(address, port, target, probeMillis) } }
                }
            }.mapNotNull { it.await() }
        }
    }

    private fun probe(address: InetAddress, port: Int, target: DiscoveryTarget, probeMillis: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(address, port), probeMillis)
            socket.soTimeout = GREETING_MILLIS
            when (target.protocol) {
                RemoteProtocol.SMB -> true
                // Implicit FTPS talks TLS first and greets only after the handshake: the open port has to do.
                RemoteProtocol.FTP -> port == IMPLICIT_FTPS_PORT || firstLine(socket).startsWith("220")
                RemoteProtocol.SFTP -> firstLine(socket).startsWith("SSH-")
                RemoteProtocol.WEBDAV -> isWebDav(socket, address, port, target.https)
            }
        }
    }.getOrDefault(false)

    private fun firstLine(socket: Socket): String {
        val input = socket.getInputStream()
        val line = StringBuilder()
        while (line.length < MAX_LINE) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            line.append(b.toChar())
        }
        return line.toString()
    }

    /**
     * Whether the web server behind [socket] looks like WebDAV: it says so (a `DAV` header, PROPFIND among the
     * allowed methods), or it wants a login on a port that isn't the usual web port (rclone and others answer
     * every request without a login with 401, which routers and printers do too, but on 80 and 443).
     */
    private fun isWebDav(socket: Socket, address: InetAddress, port: Int, https: Boolean): Boolean {
        val channel = if (https) probeTls.createSocket(socket, address.hostAddress, port, true) else socket
        channel.soTimeout = GREETING_MILLIS
        val request = "OPTIONS / HTTP/1.1\r\nHost: ${address.hostAddress}:$port\r\nConnection: close\r\n\r\n"
        channel.getOutputStream().apply { write(request.toByteArray(Charsets.US_ASCII)); flush() }
        val status = firstLine(channel).trim()
        if (!status.startsWith("HTTP/")) return false
        val code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: return false
        var header = firstLine(channel).trim()
        var lines = 0
        while (header.isNotEmpty() && lines++ < MAX_HEADERS) {
            val name = header.substringBefore(':').trim().lowercase()
            val value = header.substringAfter(':', "").uppercase()
            if (name == "dav" || (name == "allow" && "PROPFIND" in value)) return true
            header = firstLine(channel).trim()
        }
        return code == 401 && port != 80 && port != 443
    }

    /**
     * TLS for the WebDAV probe only: it must see what answers on HTTPS before anyone could have confirmed the
     * server's (usually self-signed) certificate. Nothing but an OPTIONS request without credentials goes over
     * it; connecting later checks or pins the certificate as always.
     */
    private val probeTls: SSLSocketFactory by lazy {
        @SuppressLint("CustomX509TrustManager")
        val acceptAll = object : X509TrustManager {
            @SuppressLint("TrustAllX509TrustManager")
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

            @SuppressLint("TrustAllX509TrustManager")
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(acceptAll), null) }.socketFactory
    }

    private fun ownAddress(): Inet4Address? {
        val connectivity = context.getSystemService<ConnectivityManager>() ?: return null
        val network = connectivity.activeNetwork ?: return null
        val link = connectivity.getLinkProperties(network) ?: return null
        return link.linkAddresses.map { it.address }.filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }
    }

    // --- Names ---

    /** The NetBIOS name [address] answers with, else what DNS (usually the router) calls it. */
    private suspend fun nameOf(address: String): String? = withContext(Dispatchers.IO) {
        netbiosName(address) ?: run {
            // A blocking lookup can't be cancelled: it is just not waited for too long.
            withTimeoutOrNull(DNS_MILLIS) {
                cancellableIo { runCatching { InetAddress.getByName(address).canonicalHostName }.getOrNull() }
            }
                ?.takeIf { it != address }
                // "nas.fritz.box", "nas.local": the device's own part.
                ?.substringBefore('.')
                // Routers name devices they don't know by their address ("192-168-178-1"): no name at all.
                ?.takeIf { it.isNotEmpty() && it.replace('-', '.') != address }
        }
    }

    /** NetBIOS node status query (what `nbtstat -A` does): the machine's own name, if it answers on UDP 137. */
    private fun netbiosName(address: String): String? = runCatching {
        DatagramSocket().use { socket ->
            socket.soTimeout = NETBIOS_MILLIS
            val query = nodeStatusQuery()
            socket.send(DatagramPacket(query, query.size, InetAddress.getByName(address), NETBIOS_PORT))
            val buffer = ByteArray(1024)
            val packet = DatagramPacket(buffer, buffer.size)
            socket.receive(packet)
            parseNodeStatus(buffer, packet.length)
        }
    }.getOrNull()

    private fun nodeStatusQuery(): ByteArray {
        val packet = ByteArray(50)
        packet[0] = 0x13; packet[1] = 0x37 // transaction id
        packet[5] = 1 // one question
        packet[12] = 0x20 // name length: 32 (the encoded "*")
        // "*" padded with zeros to 16 bytes, each byte as two letters ('A' + nibble).
        val name = ByteArray(16).also { it[0] = '*'.code.toByte() }
        for (i in 0 until 16) {
            val b = name[i].toInt() and 0xFF
            packet[13 + i * 2] = ('A'.code + (b shr 4)).toByte()
            packet[14 + i * 2] = ('A'.code + (b and 0x0F)).toByte()
        }
        // packet[45] = 0: end of name
        packet[47] = 0x21 // type NBSTAT
        packet[49] = 0x01 // class IN
        return packet
    }

    /** The first unique (not group) name of the answer's name table. */
    private fun parseNodeStatus(data: ByteArray, length: Int): String? {
        // Header (12) + name (34) + type, class, ttl, rdlength (10), then the number of names.
        val countAt = 12 + 34 + 10
        if (length <= countAt) return null
        val count = data[countAt].toInt() and 0xFF
        for (i in 0 until count) {
            val at = countAt + 1 + i * 18
            if (at + 18 > length) break
            val suffix = data[at + 15].toInt() and 0xFF
            val group = (data[at + 16].toInt() and 0x80) != 0
            if (!group && (suffix == 0x00 || suffix == 0x20)) {
                return String(data, at, 15, Charsets.US_ASCII).trim().takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    // --- mDNS ---

    /** Services announced as [type] (e.g. `_smb._tcp`), resolved; runs until cancelled. */
    @Suppress("DEPRECATION") // resolveService: its replacement needs API 34
    private suspend fun announced(type: String, onFound: suspend (NsdServiceInfo) -> Unit) = coroutineScope {
        val nsd = context.getSystemService<NsdManager>() ?: return@coroutineScope
        val results = kotlinx.coroutines.channels.Channel<NsdServiceInfo>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        results.trySend(resolved)
                    }

                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                })
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onServiceLost(info: NsdServiceInfo) {}
        }
        runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }.onFailure { return@coroutineScope }
        try {
            launch {
                for (info in results) onFound(info)
            }
            awaitCancellation()
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
            results.close()
        }
    }

    private fun sortKey(address: String): Long =
        address.split('.').fold(0L) { acc, part -> acc * 256 + (part.toIntOrNull() ?: 0) }

    private companion object {
        const val IMPLICIT_FTPS_PORT = 990
        const val NETBIOS_PORT = 137
        const val SWEEP_PARALLEL = 64
        const val GREETING_MILLIS = 2000
        const val MAX_LINE = 512
        const val MAX_HEADERS = 64
        const val NETBIOS_MILLIS = 800
        const val DNS_MILLIS = 1500L
    }
}
