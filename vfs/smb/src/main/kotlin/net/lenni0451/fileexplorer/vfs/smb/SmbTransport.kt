package net.lenni0451.fileexplorer.vfs.smb

import com.hierynomus.protocol.transport.PacketHandlers
import com.hierynomus.protocol.transport.PacketReceiver
import com.hierynomus.protocol.transport.TransportLayer
import com.hierynomus.smb.SMBPacket
import com.hierynomus.smb.SMBPacketData
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.transport.TransportLayerFactory
import com.hierynomus.smbj.transport.tcp.direct.DirectTcpTransportFactory

/**
 * smbj's TCP transport, but disconnected as soon as reading from it fails. smbj itself first logs off, on the very
 * thread that would have to read the answers: every step waits for its full timeout, and until then the connection
 * claims to be connected while nothing sent over it is ever answered. One factory serves one connection.
 */
internal class SmbTransportFactory : TransportLayerFactory<SMBPacketData<*>, SMBPacket<*, *>> {
    @Volatile private var transport: TransportLayer<SMBPacket<*, *>>? = null

    override fun createTransportLayer(
        handlers: PacketHandlers<SMBPacketData<*>, SMBPacket<*, *>>,
        config: SmbConfig,
    ): TransportLayer<SMBPacket<*, *>> {
        val receiver = object : PacketReceiver<SMBPacketData<*>> {
            override fun handle(packet: SMBPacketData<*>) = handlers.receiver.handle(packet)

            override fun handleError(t: Throwable) {
                disconnect()
                handlers.receiver.handleError(t)
            }
        }
        return DirectTcpTransportFactory<SMBPacketData<*>, SMBPacket<*, *>>()
            .createTransportLayer(PacketHandlers(handlers.serializer, receiver, handlers.packetFactory), config)
            .also { transport = it }
    }

    fun disconnect() {
        runCatching { transport?.disconnect() }
    }
}
