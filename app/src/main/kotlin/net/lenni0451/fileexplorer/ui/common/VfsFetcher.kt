package net.lenni0451.fileexplorer.ui.common

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import net.lenni0451.fileexplorer.vfs.MimeTypes
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import okio.buffer
import okio.source
import javax.inject.Provider

/** Lets Coil load images from any file system (inside archives now, network shares later). */
class VfsFetcher(private val path: VfsPath, private val options: Options, private val registry: VfsRegistry) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val input = registry.fileSystemFor(path).openRead(path)
        return SourceFetchResult(
            source = ImageSource(source = input.source().buffer(), fileSystem = options.fileSystem),
            mimeType = MimeTypes.forExtension(path.extension),
            dataSource = DataSource.DISK,
        )
    }

    class Factory(private val registry: Provider<VfsRegistry>) : Fetcher.Factory<VfsPath> {
        override fun create(data: VfsPath, options: Options, imageLoader: ImageLoader): Fetcher? =
            // Local files go through Coil's own (faster, seekable) file fetcher.
            if (data.scheme == VfsPath.SCHEME_FILE) null else VfsFetcher(data, options, registry.get())
    }

    /** Memory cache key. */
    class PathKeyer : Keyer<VfsPath> {
        override fun key(data: VfsPath, options: Options): String = data.toString()
    }
}
