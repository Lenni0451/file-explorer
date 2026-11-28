package net.lenni0451.fileexplorer.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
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
import javax.inject.Inject
import javax.inject.Singleton

/** A file server found in the local network: its address and, if it told one, its name. */
data class FoundServer(val address: String, val name: String?)

/**
 * Finds SMB servers in the local network, three ways at once: devices announcing `_smb._tcp` (NAS boxes, Macs),
 * a sweep of the own subnet for the SMB port (anything, Windows included), and for what that finds the NetBIOS
 * name it answers with (Windows, Samba), or the router's name for it (reverse DNS).
 */
@Singleton
class SmbDiscovery @Inject constructor(@ApplicationContext private val context: Context) {
    /** The servers found so far (sorted, growing); completes when the search is over. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun discover(): Flow<List<FoundServer>> = channelFlow {
        val found = LinkedHashMap<String, FoundServer>()
        val lock = Mutex()
        suspend fun add(address: String, name: String?) {
            val list = lock.withLock {
                val known = found[address]
                if (known != null && (known.name != null || name == null)) return
                found[address] = FoundServer(address, name ?: known?.name)
                found.values.sortedWith(compareBy<FoundServer> { it.name == null }.thenBy { it.name?.lowercase() }.thenBy { sortKey(it.address) })
            }
            send(list)
        }
        send(emptyList())
        coroutineScope {
            launch { withTimeoutOrNull(MDNS_MILLIS) { announced { address, name -> add(address, name) } } }
            launch {
                sweep().forEach { address ->
                    launch { add(address, null) }
                    launch { nameOf(address)?.let { add(address, it) } }
                }
            }
        }
    }

    // --- Subnet sweep ---

    /** Addresses in the own subnet (at most a /24 around this device) with the SMB port open. */
    private suspend fun sweep(): List<String> = withContext(Dispatchers.IO.limitedParallelism(SWEEP_PARALLEL)) {
        val own = ownAddress() ?: return@withContext emptyList()
        val base = own.address.copyOf()
        val ownLast = base[3].toInt() and 0xFF
        coroutineScope {
            (1..254).filter { it != ownLast }.map { last ->
                async {
                    val bytes = base.copyOf().also { it[3] = last.toByte() }
                    val address = InetAddress.getByAddress(bytes)
                    val open = runCatching {
                        Socket().use { it.connect(InetSocketAddress(address, SMB_PORT), CONNECT_MILLIS) }
                    }.isSuccess
                    address.hostAddress.takeIf { open }
                }
            }.mapNotNull { it.await() }
        }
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
            // A blocking lookup can't be cancelled: it runs on its own, and is just not waited for too long.
            val lookup = CoroutineScope(Dispatchers.IO).async {
                runCatching { InetAddress.getByName(address).canonicalHostName }.getOrNull()
            }
            withTimeoutOrNull(DNS_MILLIS) { lookup.await() }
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

    /** Services announced as `_smb._tcp`, with their own names; runs until cancelled. */
    @Suppress("DEPRECATION") // resolveService: its replacement needs API 34
    private suspend fun announced(onFound: suspend (String, String) -> Unit) = coroutineScope {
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
        runCatching { nsd.discoverServices("_smb._tcp", NsdManager.PROTOCOL_DNS_SD, listener) }.onFailure { return@coroutineScope }
        try {
            launch {
                for (info in results) {
                    val address = (info.host as? Inet4Address)?.hostAddress ?: continue
                    onFound(address, info.serviceName)
                }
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
        const val SMB_PORT = 445
        const val NETBIOS_PORT = 137
        const val SWEEP_PARALLEL = 64
        const val CONNECT_MILLIS = 600
        const val NETBIOS_MILLIS = 800
        const val DNS_MILLIS = 1500L
        const val MDNS_MILLIS = 5000L
    }
}
