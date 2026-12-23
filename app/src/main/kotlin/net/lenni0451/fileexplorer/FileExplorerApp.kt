package net.lenni0451.fileexplorer

import net.lenni0451.fileexplorer.vfs.remote.RemoteTimings
import net.lenni0451.fileexplorer.core.model.Timing
import net.lenni0451.fileexplorer.data.CacheCleaner
import net.lenni0451.fileexplorer.data.TrashCleaner
import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import dagger.hilt.android.HiltAndroidApp
import net.lenni0451.fileexplorer.ui.common.AnimatedImages
import net.lenni0451.fileexplorer.ui.common.ApkIconFetcher
import net.lenni0451.fileexplorer.ui.common.AppIconFetcher
import net.lenni0451.fileexplorer.ui.common.VfsFetcher
import net.lenni0451.fileexplorer.vfs.VfsRegistry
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
import coil3.svg.SvgDecoder
import net.lenni0451.fileexplorer.ui.common.AudioCover
import net.lenni0451.fileexplorer.ui.common.AudioCoverFetcher
import net.lenni0451.fileexplorer.ui.common.DocumentCover
import net.lenni0451.fileexplorer.ui.common.DocumentCoverFetcher
import net.lenni0451.fileexplorer.ui.common.FileModelKeyer
import net.lenni0451.fileexplorer.ui.common.PdfPage
import net.lenni0451.fileexplorer.ui.common.PdfPageFetcher
import net.lenni0451.fileexplorer.ui.common.ThumbnailTypes

@HiltAndroidApp
class FileExplorerApp : Application(), SingletonImageLoader.Factory {
    @Inject lateinit var operations: OperationsController
    @Inject lateinit var registry: Provider<VfsRegistry>
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var elevated: ElevatedAccessManager
    @Inject lateinit var trashCleaner: TrashCleaner
    @Inject lateinit var cacheCleaner: CacheCleaner
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        OperationService.ensureChannels(this)
        operations.attach()
        scope.launch { settings.display.collect(DisplayFormat::update) }
        scope.launch {
            settings.timings.collect {
                RemoteTimings.connectMillis = it[Timing.NETWORK_CONNECT]
                RemoteTimings.responseMillis = it[Timing.NETWORK_RESPONSE]
                RemoteTimings.idleMillis = it[Timing.NETWORK_IDLE]
            }
        }
        scope.launch { settings.viewers.collect { ThumbnailTypes.off = it.thumbnailsOff } }
        elevated.start()
        trashCleaner.start()
        cacheCleaner.start()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(AnimatedImages.Factory())
                add(VideoFrameDecoder.Factory())
                add(VfsFetcher.Factory(registry))
                add(VfsFetcher.PathKeyer())
                add(ApkIconFetcher.Factory(this@FileExplorerApp))
                add(ApkIconFetcher.IconKeyer())
                add(AppIconFetcher.Factory(this@FileExplorerApp))
                add(AppIconFetcher.IconKeyer())
                add(SvgDecoder.Factory())
                add(AudioCoverFetcher.Factory())
                add(FileModelKeyer<AudioCover>("audio") { it.file })
                add(PdfPageFetcher.Factory())
                add(FileModelKeyer<PdfPage>("pdf") { it.file })
                add(DocumentCoverFetcher.Factory())
                add(FileModelKeyer<DocumentCover>("doc") { it.file })
            }
            .crossfade(true)
            .build()
}
