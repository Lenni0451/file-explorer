package net.lenni0451.fileexplorer.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.io.IOException
import java.io.InputStream

/**
 * Streams media from any file system (network shares) by reading at offsets; seeking reopens the stream at
 * the new position. Media URIs of non-local files are `fevfs://vfs?p=<VfsPath>`.
 */
@OptIn(UnstableApi::class)
class VfsDataSource(private val registry: VfsRegistry) : BaseDataSource(/* isNetwork = */ true) {
    private var uri: Uri? = null
    private var input: InputStream? = null
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val path = pathOf(dataSpec.uri) ?: throw DataSourceException(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        try {
            val fs = registry.fileSystemFor(path)
            val size = runBlocking { fs.stat(path) }?.size ?: throw DataSourceException(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
            if (size >= 0 && dataSpec.position > size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            input = runBlocking { fs.openRead(path, dataSpec.position) }
            bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length
            else if (size >= 0) size - dataSpec.position else C.LENGTH_UNSET.toLong()
        } catch (e: VfsException) {
            throw DataSourceException(
                e,
                if (e is VfsException.NotFound) PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
                else if (e is VfsException.Unreachable) PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                else PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            )
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val toRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), bytesRemaining).toInt()
        val read = try {
            input!!.read(buffer, offset, toRead)
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        if (read < 0) return C.RESULT_END_OF_INPUT
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try {
            input?.close()
        } catch (_: IOException) {
        } finally {
            input = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    class Factory(private val registry: VfsRegistry) : DataSource.Factory {
        override fun createDataSource(): DataSource = VfsDataSource(registry)
    }

    companion object {
        const val SCHEME = "fevfs"
        private const val PARAM = "p"

        fun uriFor(path: VfsPath): Uri = Uri.Builder().scheme(SCHEME).authority("vfs").appendQueryParameter(PARAM, path.toString()).build()

        fun pathOf(uri: Uri): VfsPath? =
            if (uri.scheme == SCHEME) uri.getQueryParameter(PARAM)?.let { runCatching { VfsPath.parse(it) }.getOrNull() } else null
    }
}
