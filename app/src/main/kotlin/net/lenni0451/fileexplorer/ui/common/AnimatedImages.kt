package net.lenni0451.fileexplorer.ui.common

import android.os.Build
import coil3.Extras
import coil3.ImageLoader
import coil3.decode.BitmapFactoryDecoder
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.request.ImageRequest
import coil3.request.Options

/**
 * Decodes animated images (GIF, animated WebP/HEIF) only for requests that opt in via [allowAnimated].
 * Everything else (file-list thumbnails) gets a static first frame so folders full of GIFs stay cheap to scroll,
 * while also overriding coil-gif's auto-registered decoder.
 */
object AnimatedImages {
    private val ENABLED = Extras.Key(default = false)

    /** Opts an [ImageRequest] into animated decoding, with a distinct memory-cache key from static thumbnails. */
    fun ImageRequest.Builder.allowAnimated(): ImageRequest.Builder = apply {
        extras[ENABLED] = true
        memoryCacheKeyExtra("animated", "true")
    }

    class Factory : Decoder.Factory {
        private val animated: Decoder.Factory =
            if (Build.VERSION.SDK_INT >= 28) AnimatedImageDecoder.Factory() else GifDecoder.Factory()
        private val staticFallback = BitmapFactoryDecoder.Factory()

        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
            val decoder = animated.create(result, options, imageLoader) ?: return null
            return if (options.extras[ENABLED] == true) decoder else staticFallback.create(result, options, imageLoader)
        }
    }
}
