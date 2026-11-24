package net.lenni0451.fileexplorer

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import dagger.hilt.android.HiltAndroidApp
import net.lenni0451.fileexplorer.ops.OperationService
import net.lenni0451.fileexplorer.ops.OperationsController
import javax.inject.Inject

@HiltAndroidApp
class FileExplorerApp : Application(), SingletonImageLoader.Factory {
    @Inject lateinit var operations: OperationsController

    override fun onCreate() {
        super.onCreate()
        OperationService.ensureChannels(this)
        operations.attach()
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true)
            .build()
}
