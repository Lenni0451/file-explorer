package net.lenni0451.fileexplorer.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.util.concurrent.ConcurrentHashMap

/**
 * Plays BDAV transport streams (`.m2ts`/`.mts` from camcorders and Blu-rays): their packets are 192 bytes, a
 * 4-byte timestamp in front of every normal 188-byte TS packet, which the player's TS extractor doesn't know.
 * This source drops the timestamps, so the player sees a plain transport stream. Positions are in that plain
 * stream; everything else passes through [upstream] unchanged.
 */
@OptIn(UnstableApi::class)
class M2tsDataSource(private val upstream: DataSource) : DataSource {
    private var active = false
    private val packet = ByteArray(BDAV)
    private var packetFill = 0 // valid bytes in packet
    private var packetPos = 0 // next byte of packet to hand out (4 to skip the timestamp)
    private var remaining = C.LENGTH_UNSET.toLong()

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        active = isBdav(dataSpec)
        if (!active) return upstream.open(dataSpec)
        val packetIndex = dataSpec.position / TS
        val skip = (dataSpec.position % TS).toInt()
        val upstreamLength = upstream.open(dataSpec.buildUpon().setPosition(packetIndex * BDAV).setLength(C.LENGTH_UNSET.toLong()).build())
        packetFill = 0
        packetPos = TIMESTAMP + skip
        val available = if (upstreamLength == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong() else upstreamLength / BDAV * TS - skip
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            if (available == C.LENGTH_UNSET.toLong()) dataSpec.length else minOf(dataSpec.length, available)
        } else {
            available
        }
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!active) return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        if (packetPos >= BDAV || packetFill < BDAV) {
            if (packetPos >= BDAV) {
                packetFill = 0
                packetPos = TIMESTAMP
            }
            while (packetFill < BDAV) {
                val read = upstream.read(packet, packetFill, BDAV - packetFill)
                if (read == C.RESULT_END_OF_INPUT) return C.RESULT_END_OF_INPUT
                packetFill += read
            }
        }
        var count = minOf(length, BDAV - packetPos)
        if (remaining != C.LENGTH_UNSET.toLong()) count = minOf(count.toLong(), remaining).toInt()
        System.arraycopy(packet, packetPos, buffer, offset, count)
        packetPos += count
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= count
        return count
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() = upstream.close()

    /** Only for names that suggest it, and only if the first packets really have the 192-byte layout. */
    private fun isBdav(dataSpec: DataSpec): Boolean {
        val uri = dataSpec.uri
        val name = (VfsDataSource.pathOf(uri)?.name ?: uri.lastPathSegment ?: "").lowercase()
        if (EXTENSIONS.none { name.endsWith(it) }) return false
        return known.getOrPut(uri.toString()) {
            try {
                upstream.open(dataSpec.buildUpon().setPosition(0).setLength(BDAV + TIMESTAMP + 1L).build())
                val head = ByteArray(BDAV + TIMESTAMP + 1)
                var fill = 0
                while (fill < head.size) {
                    val read = upstream.read(head, fill, head.size - fill)
                    if (read == C.RESULT_END_OF_INPUT) break
                    fill += read
                }
                fill == head.size && head[TIMESTAMP] == SYNC && head[BDAV + TIMESTAMP] == SYNC
            } catch (_: Exception) {
                false
            } finally {
                runCatching { upstream.close() }
            }
        }
    }

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = M2tsDataSource(upstream.createDataSource())
    }

    private companion object {
        const val TS = 188
        const val BDAV = 192
        const val TIMESTAMP = 4
        const val SYNC = 0x47.toByte()
        val EXTENSIONS = listOf(".m2ts", ".mts", ".m2t")
        val known = ConcurrentHashMap<String, Boolean>()
    }
}
