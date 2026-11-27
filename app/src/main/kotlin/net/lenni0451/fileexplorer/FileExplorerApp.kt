package net.lenni0451.fileexplorer

import net.lenni0451.fileexplorer.data.TrashCleaner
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.ui.theme.DisplayFormat
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.elevated.ElevatedAccessManager
import javax.inject.Inject

@HiltAndroidApp
class FileExplorerApp : Application(), SingletonImageLoader.Factory {
    @Inject lateinit var operations: OperationsController
    @Inject lateinit var registry: Provider<VfsRegistry>
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var elevated: ElevatedAccessManager
    @Inject lateinit var trashCleaner: TrashCleaner
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        OperationService.ensureChannels(this)
        operations.attach()
        scope.launch { settings.display.collect(DisplayFormat::update) }
        elevated.start()
        trashCleaner.start()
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
