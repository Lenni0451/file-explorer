package net.lenni0451.fileexplorer.ui.common

import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.getValue
import androidx.core.graphics.createBitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import coil3.size.pxOrElse
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import net.lenni0451.fileexplorer.core.model.ThumbnailType
import okio.Buffer
import org.w3c.dom.Element
import java.io.File
import java.net.URI
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/** The kinds of thumbnails turned off in the settings; snapshot state, so thumbnails follow a change right away. */
object ThumbnailTypes {
    var off by mutableStateOf(emptySet<ThumbnailType>())
}

/** Coil model for the cover of a song: embedded in the file, or the album's cover picture in its folder. */
data class AudioCover(val file: File)

/** Coil model for the first page of a PDF. */
data class PdfPage(val file: File)

/** Coil model for the cover of an e-book or the preview an office document carries. */
data class DocumentCover(val file: File)

/** Cache key for a thumbnail model of [file]: with its modification time, so a changed file gets a new thumbnail. */
class FileModelKeyer<T : Any>(private val prefix: String, private val file: (T) -> File) : Keyer<T> {
    override fun key(data: T, options: Options): String = file(data).let { "$prefix:${it.path}:${it.lastModified()}" }
}

private fun bytesResult(bytes: ByteArray, options: Options): FetchResult = SourceFetchResult(
    source = ImageSource(source = Buffer().write(bytes), fileSystem = options.fileSystem),
    mimeType = null,
    dataSource = DataSource.DISK,
)

class AudioCoverFetcher(private val cover: AudioCover, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val embedded = runCatching {
            MediaMetadataRetriever().let { retriever ->
                try {
                    retriever.setDataSource(cover.file.path)
                    retriever.embeddedPicture
                } finally {
                    retriever.release()
                }
            }
        }.getOrNull()
        if (embedded != null) return bytesResult(embedded, options)
        // Music collections often keep one picture per album next to the songs instead.
        val folder = cover.file.parentFile ?: return null
        val picture = FOLDER_COVERS.asSequence().map { File(folder, it) }.firstOrNull { it.isFile } ?: return null
        return bytesResult(picture.readBytes(), options)
    }

    class Factory : Fetcher.Factory<AudioCover> {
        override fun create(data: AudioCover, options: Options, imageLoader: ImageLoader): Fetcher = AudioCoverFetcher(data, options)
    }

    private companion object {
        val FOLDER_COVERS = listOf(
            "cover.jpg", "cover.png", "folder.jpg", "folder.png", "front.jpg", "front.png", "albumart.jpg", "AlbumArt.jpg",
            "Cover.jpg", "Folder.jpg",
        )
    }
}

class PdfPageFetcher(private val page: PdfPage, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult = rendering.withPermit {
        ParcelFileDescriptor.open(page.file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                renderer.openPage(0).use { first ->
                    // As big as the tile asks for (but never huge), keeping the page's proportions.
                    val wanted = minOf(options.size.width.pxOrElse { DEFAULT_PX }, options.size.height.pxOrElse { DEFAULT_PX })
                        .coerceIn(1, MAX_PX)
                    val scale = wanted.toFloat() / maxOf(first.width, first.height)
                    val width = (first.width * scale).toInt().coerceAtLeast(1)
                    val height = (first.height * scale).toInt().coerceAtLeast(1)
                    val bitmap = createBitmap(width, height)
                    // Pages are transparent where nothing is printed; paper is white.
                    bitmap.eraseColor(Color.WHITE)
                    first.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    ImageFetchResult(image = bitmap.asImage(), isSampled = true, dataSource = DataSource.DISK)
                }
            }
        }
    }

    class Factory : Fetcher.Factory<PdfPage> {
        override fun create(data: PdfPage, options: Options, imageLoader: ImageLoader): Fetcher = PdfPageFetcher(data, options)
    }

    private companion object {
        const val DEFAULT_PX = 256
        const val MAX_PX = 512

        // Each renderer holds the document in native memory: a folder full of PDFs shouldn't open them all at once.
        val rendering = Semaphore(2)
    }
}

class DocumentCoverFetcher(private val cover: DocumentCover, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val bytes = ZipFile(cover.file).use(DocumentCovers::find) ?: return null
        return bytesResult(bytes, options)
    }

    class Factory : Fetcher.Factory<DocumentCover> {
        override fun create(data: DocumentCover, options: Options, imageLoader: ImageLoader): Fetcher = DocumentCoverFetcher(data, options)
    }
}

/** Finds the picture that stands for a zip-based document: an e-book's cover, an office document's preview. */
object DocumentCovers {
    /** Extensions of documents that can have one. */
    val extensions = setOf("epub", "odt", "ods", "odp", "odg", "docx", "xlsx", "pptx")

    /** Bigger pictures aren't read (a damaged or hostile file shouldn't take all the memory). */
    private const val MAX_BYTES = 16L * 1024 * 1024

    private val imageExtensions = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")

    fun find(zip: ZipFile): ByteArray? {
        // OpenDocument files carry a preview of their first page; Office files one when saved with it.
        val preview = listOf("Thumbnails/thumbnail.png", "docProps/thumbnail.jpeg", "docProps/thumbnail.jpg", "docProps/thumbnail.png")
            .firstNotNullOfOrNull { read(zip, it) }
        return preview ?: epubCover(zip)
    }

    private fun read(zip: ZipFile, name: String): ByteArray? {
        val entry = zip.getEntry(name) ?: return null
        if (entry.isDirectory || entry.size > MAX_BYTES) return null
        return zip.getInputStream(entry).use { input ->
            val bytes = input.readNBytesCompat(MAX_BYTES + 1)
            bytes.takeIf { it.size <= MAX_BYTES }
        }
    }

    /** EPUB: the package document (named in META-INF/container.xml) names the cover in one of several ways. */
    private fun epubCover(zip: ZipFile): ByteArray? {
        val container = read(zip, "META-INF/container.xml")?.let(::parse) ?: return null
        val opfPath = container.getElementsByTagNameNS("*", "rootfile").item(0)?.let { (it as Element).getAttribute("full-path") }
            ?.takeIf { it.isNotEmpty() } ?: return null
        val opf = read(zip, opfPath)?.let(::parse) ?: return null
        val items = opf.getElementsByTagNameNS("*", "item").let { list -> (0 until list.length).map { list.item(it) as Element } }
        val coverId = opf.getElementsByTagNameNS("*", "meta").let { list -> (0 until list.length).map { list.item(it) as Element } }
            .firstOrNull { it.getAttribute("name") == "cover" }?.getAttribute("content")
        val item = items.firstOrNull { "cover-image" in it.getAttribute("properties").split(' ') } // EPUB 3
            ?: items.firstOrNull { coverId != null && it.getAttribute("id") == coverId } // EPUB 2
            // Many books name it without saying so.
            ?: items.firstOrNull { it.getAttribute("media-type").startsWith("image/") && "cover" in it.getAttribute("id").lowercase() }
            ?: items.firstOrNull { it.getAttribute("media-type").startsWith("image/") && "cover" in it.getAttribute("href").lowercase() }
            ?: return null
        val href = item.getAttribute("href").takeIf { it.isNotEmpty() } ?: return null
        if (href.substringAfterLast('.').lowercase() !in imageExtensions && !item.getAttribute("media-type").startsWith("image/")) return null
        // Relative to the package document, and URL-encoded.
        val base = opfPath.substringBeforeLast('/', "")
        val resolved = runCatching { URI(null, null, if (base.isEmpty()) "/" else "/$base/", null).resolve(URI(href)).path.removePrefix("/") }
            .getOrNull() ?: return null
        return read(zip, resolved)
    }

    private fun parse(bytes: ByteArray): org.w3c.dom.Document? = runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // No external entities or DTDs: a document must not make us read other files or the network.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            isExpandEntityReferences = false
        }
        factory.newDocumentBuilder().parse(bytes.inputStream())
    }.getOrNull()
}

/** readNBytes needs Android 13 (API 33); this reads up to [limit] bytes on any version. */
private fun java.io.InputStream.readNBytesCompat(limit: Long): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (total < limit) {
        val n = read(buffer, 0, minOf(buffer.size.toLong(), limit - total).toInt())
        if (n < 0) break
        out.write(buffer, 0, n)
        total += n
    }
    return out.toByteArray()
}
