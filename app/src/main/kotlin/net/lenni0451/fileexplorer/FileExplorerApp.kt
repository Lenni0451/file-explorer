package net.lenni0451.fileexplorer

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import dagger.hilt.android.HiltAndroidApp
import net.lenni0451.fileexplorer.ui.common.ApkIconFetcher
import net.lenni0451.fileexplorer.ui.common.VfsFetcher
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.io.File
import javax.inject.Provider
import net.lenni0451.fileexplorer.ops.OperationService
import net.lenni0451.fileexplorer.ops.OperationsController
import javax.inject.Inject

@HiltAndroidApp
class FileExplorerApp : Application(), SingletonImageLoader.Factory {
    @Inject lateinit var operations: OperationsController
    @Inject lateinit var registry: Provider<VfsRegistry>

    override fun onCreate() {
        super.onCreate()
        OperationService.ensureChannels(this)
        operations.attach()
        pruneCopies()
    }

    /** Local copies of archive entries are only needed while another app has them open. */
    private fun pruneCopies() {
        Thread {
            val cutoff = System.currentTimeMillis() - COPY_MAX_AGE_MS
            File(cacheDir, "copies").listFiles()?.forEach { dir ->
                if (dir.lastModified() < cutoff) dir.deleteRecursively()
            }
        }.start()
    }

    private companion object {
        const val COPY_MAX_AGE_MS = 24 * 60 * 60 * 1000L
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(VideoFrameDecoder.Factory())
                add(VfsFetcher.Factory(registry))
                add(VfsFetcher.PathKeyer())
                add(ApkIconFetcher.Factory(this@FileExplorerApp))
                add(ApkIconFetcher.IconKeyer())
            }
            .crossfade(true)
            .build()
}
