package net.lenni0451.fileexplorer.ui.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Point
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.selection.SelectionBoundary
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import net.lenni0451.fileexplorer.vfs.cancellableIo
import kotlin.coroutines.coroutineContext

/** Size of a page in PDF points (1/72 inch). */
data class PageSize(val width: Int, val height: Int) {
    val aspect: Float get() = if (width > 0) height.toFloat() / width else 1.414f
}

/** Text search, selection and links: the platform's renderer can read text only from Android 15 on. */
@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.VANILLA_ICE_CREAM)
fun pdfTextSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

/** A link on a page: [bounds] in PDF points from the page's top left; it goes to [page] (and [top]) or to [uri]. */
class PdfLink(val bounds: List<RectF>, val page: Int?, val top: Float?, val uri: String?)

/** Selected text on [page], and the [bounds] of its lines in PDF points. */
data class PdfSelection(val page: Int, val text: String, val bounds: List<RectF>)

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
    /** Small whole pages for the page overview, separate so they don't push the reading view's pages out. */
    private val thumbnailCache = object : LruCache<Int, Bitmap>(THUMBNAIL_CACHE_BYTES) {
        override fun sizeOf(key: Int, value: Bitmap) = value.allocationByteCount
    }
    private val linkCache = HashMap<Int, List<PdfLink>>()
    private var closed = false
    private val closeRequested = AtomicBoolean(false)

    fun cachedThumbnail(index: Int, width: Int): Bitmap? = thumbnailCache.get(index)?.takeIf { it.width == width }

    /** Page [index] as a thumbnail [width] pixels wide (cached separately from the reading view). */
    suspend fun renderThumbnail(index: Int, width: Int): Bitmap? {
        cachedThumbnail(index, width)?.let { return it }
        val size = pages[index]
        val height = (width * size.aspect).toInt().coerceAtLeast(1)
        val bitmap = render(index, width, height) { matrix ->
            matrix.setScale(width.toFloat() / size.width, height.toFloat() / size.height)
        } ?: return null
        thumbnailCache.put(index, bitmap)
        return bitmap
    }

    /** Where [query] is on page [index]: one list of line boxes per match, in PDF points. */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    suspend fun search(index: Int, query: String): List<List<RectF>> = onPage(index) { page ->
        page.searchText(query).map { it.bounds }
    } ?: emptyList()

    /** The links on page [index] (cached). */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    suspend fun links(index: Int): List<PdfLink> {
        linkCache[index]?.let { return it }
        return onPage(index) { page ->
            val gotos = page.gotoLinks.map { link ->
                val destination = link.destination
                PdfLink(link.bounds, destination.pageNumber, destination.yCoordinate, null)
            }
            val uris = page.linkContents.map { PdfLink(it.bounds, null, null, it.uri.toString()) }
            (gotos + uris).also { linkCache[index] = it }
        } ?: emptyList()
    }

    /** Selects the text on page [index] from [start] to [stop] (PDF points); the same point twice selects a word. */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    suspend fun select(index: Int, start: PointF, stop: PointF): PdfSelection? = onPage(index) { page ->
        val selection = page.selectContent(
            SelectionBoundary(Point(start.x.toInt(), start.y.toInt())),
            SelectionBoundary(Point(stop.x.toInt(), stop.y.toInt())),
        ) ?: return@onPage null
        selection.toModel(index)
    }

    /** All text on page [index]. */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    suspend fun selectPage(index: Int): PdfSelection? = onPage(index) { page ->
        val text = page.textContents.joinToString("") { it.text }
        if (text.isEmpty()) return@onPage null
        page.selectContent(SelectionBoundary(0), SelectionBoundary(text.length))?.toModel(index)
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun android.graphics.pdf.models.selection.PageSelection.toModel(index: Int): PdfSelection? {
        val contents = selectedTextContents
        val text = contents.joinToString("") { it.text }
        if (text.isBlank()) return null
        return PdfSelection(index, text, contents.flatMap { it.bounds })
    }

    /** Runs [block] with page [index] open, on the renderer's thread; null once closed or if the page fails. */
    private suspend fun <T> onPage(index: Int, block: (PdfRenderer.Page) -> T): T? = withContext(dispatcher) {
        coroutineContext.ensureActive()
        if (closed || index !in pages.indices) return@withContext null
        // A malformed page makes the native side throw; that page just has no text then.
        runCatching { renderer.openPage(index).use(block) }.getOrNull()
    }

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
        if (!closeRequested.compareAndSet(false, true)) return
        // After everything already queued, on the renderer's thread.
        dispatcher.executor.execute {
            closed = true
            runCatching { renderer.close() }
            pageCache.evictAll()
            thumbnailCache.evictAll()
            dispatcher.close()
        }
    }

    companion object {
        private const val CACHE_BYTES = 64 * 1024 * 1024
        private const val THUMBNAIL_CACHE_BYTES = 24 * 1024 * 1024

        /** Opens the PDF in [fd] (taking it over), with [password] if it is protected. */
        suspend fun open(fd: ParcelFileDescriptor, password: String?): PdfDocument = cancellableIo(alwaysStart = true) {
            val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "pdf-renderer") }.asCoroutineDispatcher()
            var document: PdfDocument? = null
            try {
                withContext(dispatcher) {
                    val renderer = try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && password != null) {
                            PdfRenderer(fd, LoadParams.Builder().setPassword(password).build())
                        } else {
                            PdfRenderer(fd)
                        }
                    } catch (e: SecurityException) {
                        throw if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                            PdfPasswordException(wrong = password != null)
                        } else {
                            PdfProtectedException()
                        }
                    }
                    try {
                        val pages = (0 until renderer.pageCount).map { i ->
                            coroutineContext.ensureActive()
                            renderer.openPage(i).use { PageSize(it.width, it.height) }
                        }
                        PdfDocument(renderer, dispatcher, pages).also { document = it }
                    } catch (e: Throwable) {
                        runCatching { renderer.close() }
                        throw e
                    }
                }
            } catch (e: Throwable) {
                // withContext can discard a completed result when switching back to a cancelled caller.
                // Keep ownership here until handoff; cancellableIo closes results abandoned after that.
                document?.close() ?: run {
                    runCatching { fd.close() }
                    dispatcher.close()
                }
                throw e
            }
        }
    }
}
