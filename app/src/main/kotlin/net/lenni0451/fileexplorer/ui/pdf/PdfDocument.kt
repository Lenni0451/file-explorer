package net.lenni0451.fileexplorer.ui.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.concurrent.Executors
import kotlin.coroutines.coroutineContext

/** Size of a page in PDF points (1/72 inch). */
data class PageSize(val width: Int, val height: Int) {
    val aspect: Float get() = if (width > 0) height.toFloat() / width else 1.414f
}

/** The document needs a password: none was given ([wrong] false) or the given one is wrong. */
class PdfPasswordException(val wrong: Boolean) : Exception()

/** A password-protected document on an Android version whose renderer can't open those (before Android 15). */
class PdfProtectedException : Exception()

/**
 * An open PDF, rendered with the platform's [PdfRenderer]. The renderer allows one open page at a time and isn't
 * thread-safe, so everything runs on a thread of its own, one call after another.
 */
class PdfDocument private constructor(
    private val renderer: PdfRenderer,
    private val dispatcher: ExecutorCoroutineDispatcher,
    val pages: List<PageSize>,
) : Closeable {
    /** Whole pages at the fit-to-width resolution, by page; drawn first and while zooming. */
    private val pageCache = object : LruCache<Int, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: Int, value: Bitmap) = value.allocationByteCount
    }
    private var closed = false

    fun cachedPage(index: Int, width: Int): Bitmap? = pageCache.get(index)?.takeIf { it.width == width }

    /** Page [index] as a whole, [width] pixels wide (cached). */
    suspend fun renderPage(index: Int, width: Int): Bitmap? {
        cachedPage(index, width)?.let { return it }
        val size = pages[index]
        val height = (width * size.aspect).toInt().coerceAtLeast(1)
        val bitmap = render(index, width, height) { matrix ->
            matrix.setScale(width.toFloat() / size.width, height.toFloat() / size.height)
        } ?: return null
        pageCache.put(index, bitmap)
        return bitmap
    }

    /**
     * The part of page [index] at ([left], [top]) of size [width] x [height] pixels, with the whole page laid out
     * [pageWidth] pixels wide: what is on screen of a zoomed-in page, at full sharpness.
     */
    suspend fun renderRegion(index: Int, pageWidth: Int, left: Int, top: Int, width: Int, height: Int): Bitmap? {
        val size = pages[index]
        val scale = pageWidth.toFloat() / size.width
        return render(index, width, height) { matrix ->
            matrix.setScale(scale, scale)
            matrix.postTranslate(-left.toFloat(), -top.toFloat())
        }
    }

    private suspend fun render(index: Int, width: Int, height: Int, transform: (Matrix) -> Unit): Bitmap? =
        withContext(dispatcher) {
            // Requests queue up while scrolling fast; ones whose page left the screen meanwhile are dropped here.
            coroutineContext.ensureActive()
            if (closed || width <= 0 || height <= 0) return@withContext null
            val bitmap = createBitmap(width, height)
            // Pages are rendered onto transparency; paper is white.
            bitmap.eraseColor(Color.WHITE)
            renderer.openPage(index).use { page ->
                val matrix = Matrix().also(transform)
                page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
            bitmap
        }

    override fun close() {
        // After everything already queued, on the renderer's thread.
        dispatcher.executor.execute {
            closed = true
            runCatching { renderer.close() }
            pageCache.evictAll()
            dispatcher.close()
        }
    }

    companion object {
        private const val CACHE_BYTES = 64 * 1024 * 1024

        /** Opens the PDF in [fd] (taking it over), with [password] if it is protected. */
        suspend fun open(fd: ParcelFileDescriptor, password: String?): PdfDocument {
            val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "pdf-renderer") }.asCoroutineDispatcher()
            try {
                return withContext(dispatcher) {
                    val renderer = try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && password != null) {
                            PdfRenderer(fd, LoadParams.Builder().setPassword(password).build())
                        } else {
                            PdfRenderer(fd)
                        }
                    } catch (e: SecurityException) {
                        // The renderer took the descriptor only if it succeeded.
                        runCatching { fd.close() }
                        throw if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                            PdfPasswordException(wrong = password != null)
                        } else {
                            PdfProtectedException()
                        }
                    }
                    val pages = (0 until renderer.pageCount).map { i ->
                        renderer.openPage(i).use { PageSize(it.width, it.height) }
                    }
                    PdfDocument(renderer, dispatcher, pages)
                }
            } catch (e: Throwable) {
                dispatcher.close()
                throw e
            }
        }
    }
}
