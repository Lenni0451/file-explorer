package net.lenni0451.fileexplorer.server.http

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.application.serverConfig
import kotlinx.coroutines.CoroutineExceptionHandler
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.server.ServerAccess
import net.lenni0451.fileexplorer.server.isValidChildName
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileReplacement
import net.lenni0451.fileexplorer.vfs.MimeTypes
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.io.FilterInputStream
import java.io.InputStream
import java.net.URLEncoder
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A small web server for the folder of [access]: a single page to browse it ([INDEX]) and a JSON/streaming API.
 *
 * - `GET /api/list?path=` lists a folder.
 * - `GET /file?path=[&download=1]` sends a file, with `Range` support so videos can be seeked in the browser.
 * - `GET /raw/<path>` sends a file at a readable address, always to be shown (see [WebOptions.viewInBrowser]).
 * - `GET /zip?path=&name=…` sends a zip of the folder, or of the named entries in it.
 * - `PUT /api/upload?path=[&overwrite=1]` stores the request body.
 * - `POST /api/mkdir|rename|delete` change files (not when read-only).
 *
 * Changes need an `X-Requested-With` header: browsers only send it after a CORS check, which this server never
 * passes, so other web sites can't make the visitor's browser change files here.
 */
class HttpFileServer(private val access: ServerAccess, private val port: Int, private val web: WebOptions = WebOptions()) {
    private var server: EmbeddedServer<*, *>? = null

    /** Starts listening on all interfaces and returns the port (useful when [port] is 0). */
    /** Throws (e.g. a [java.net.BindException] when the port is taken) if the server can't listen. */
    fun start(): Int {
        // Ktor reports a taken port only on a background coroutine (and its startup may then never finish),
        // so check it here first.
        if (port != 0) java.net.ServerSocket().use { it.reuseAddress = true; it.bind(java.net.InetSocketAddress(port)) }
        // Ktor binds on a background coroutine; without a handler its failure would crash the process.
        var failure: Throwable? = null
        val config = serverConfig(applicationEnvironment()) {
            parentCoroutineContext = CoroutineExceptionHandler { _, e -> failure = e }
            module { fileServer(access, web) }
        }
        val server = embeddedServer(CIO, config) {
            connector {
                port = this@HttpFileServer.port
                host = "0.0.0.0"
            }
        }
        server.start(wait = false)
        this.server = server
        try {
            return runBlocking { withTimeout(START_TIMEOUT_MILLIS) { server.engine.resolvedConnectors().first().port } }
        } catch (e: Exception) {
            stop()
            throw failure ?: e
        }
    }

    fun stop() {
        server?.stop(gracePeriodMillis = 200, timeoutMillis = 1000)
        server = null
    }

    private companion object {
        const val START_TIMEOUT_MILLIS = 10_000L
    }
}

private class HttpError(val status: HttpStatusCode, message: String) : Exception(message)

/** How the web page looks and behaves. */
data class WebOptions(
    /** Files open in the browser at `/raw/<path>`; ones it can't show get a Download button instead. */
    val viewInBrowser: Boolean = false,
    /** Sizes in KiB/MiB (powers of 1024) instead of kB/MB (powers of 1000), like the app shows them. */
    val binarySizes: Boolean = true,
    /** The page's texts in the app's language; null keeps the page's own English. */
    val texts: WebTexts? = null,
)

/**
 * Translations for the web page: [strings] by key, and [plurals] by key and CLDR plural category ("one",
 * "few", "other", ...), which the page picks with the browser's `Intl.PluralRules` for [language].
 */
data class WebTexts(val language: String, val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>) {
    internal fun toJson(): String = buildString {
        append("{\"language\":").append(jsonString(language))
        append(",\"strings\":{")
        strings.entries.joinTo(this, ",") { (k, v) -> jsonString(k) + ":" + jsonString(v) }
        append("},\"plurals\":{")
        plurals.entries.joinTo(this, ",") { (k, forms) ->
            jsonString(k) + ":{" + forms.entries.joinToString(",") { (c, v) -> jsonString(c) + ":" + jsonString(v) } + "}"
        }
        append("}}")
    }
}

fun Application.fileServer(access: ServerAccess, web: WebOptions = WebOptions()) {
    val index = indexPage(web)

    intercept(ApplicationCallPipeline.Plugins) {
        if (!call.authorized(access)) {
            call.response.header(HttpHeaders.WWWAuthenticate, "Basic realm=\"File Explorer\", charset=\"UTF-8\"")
            call.respond(HttpStatusCode.Unauthorized)
            finish()
            return@intercept
        }
        val changes = call.request.httpMethod != HttpMethod.Get && call.request.httpMethod != HttpMethod.Head
        if (changes && call.request.headers["X-Requested-With"].isNullOrEmpty()) {
            call.respond(HttpStatusCode.Forbidden)
            finish()
            return@intercept
        }
        try {
            proceed()
        } catch (e: HttpError) {
            call.respondText(e.message ?: "", status = e.status)
        } catch (e: VfsException) {
            // Only the status: the message contains the path on the phone, which clients have no business seeing.
            val status = e.status()
            call.respondText(status.description, status = status)
        }
    }

    routing {
        get("/") {
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            call.respondBytes(index, ContentType.Text.Html.withParameter("charset", "utf-8"))
        }

        get("/favicon.ico") { call.respond(HttpStatusCode.NoContent) }

        get("/api/list") {
            val path = call.path(access)
            val entries = access.fileSystem.list(path).filter(access::isVisible)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondText(listJson(access, web, path, entries), ContentType.Application.Json)
        }

        get("/file") {
            val path = call.path(access)
            val entry = access.fileSystem.stat(path) ?: throw VfsException.NotFound(path)
            if (entry.isDirectory) throw HttpError(HttpStatusCode.BadRequest, "Is a folder")
            call.sendFile(access, entry, download = call.parameters["download"] == "1")
        }

        get("/raw/{path...}") {
            val segments = call.parameters.getAll("path").orEmpty()
            val path = access.resolve("/" + segments.joinToString("/")) ?: throw HttpError(HttpStatusCode.NotFound, "Not found")
            val entry = access.fileSystem.stat(path) ?: throw VfsException.NotFound(path)
            if (entry.isDirectory) throw HttpError(HttpStatusCode.BadRequest, "Is a folder")
            call.sendFile(access, entry, download = false, sniffText = true)
        }

        get("/zip") {
            val dir = call.path(access)
            val names = call.parameters.getAll("name").orEmpty()
            val fs = access.fileSystem
            val roots = if (names.isEmpty()) listOf(dir) else names.map { name ->
                if (!access.isValidChildName(name)) throw HttpError(HttpStatusCode.BadRequest, "Invalid name")
                dir.child(name)
            }
            val zipName = (if (names.size == 1) names.single() else dir.name.ifEmpty { "files" }) + ".zip"
            call.response.header(HttpHeaders.ContentDisposition, contentDisposition(zipName, attachment = true))
            call.respondOutputStream(ContentType.parse("application/zip")) {
                ZipOutputStream(this).use { zip ->
                    zip.setLevel(ZIP_LEVEL)
                    for (root in roots) {
                        // A link that may not be followed is left out, like inside a folder.
                        val entry = runCatching { fs.stat(root) }.getOrNull() ?: continue
                        addToZip(access, zip, entry, if (names.isEmpty()) "" else entry.name)
                    }
                }
            }
        }

        put("/api/upload") {
            access.requireWritable()
            val target = call.path(access)
            if (target.isRoot || target == access.root) throw HttpError(HttpStatusCode.BadRequest, "No file name")
            val fs = access.fileSystem
            val existing = fs.stat(target)
            if (existing != null && (existing.isDirectory || call.parameters["overwrite"] != "1")) {
                throw VfsException.AlreadyExists(target)
            }
            // Written to a temporary name first, so an interrupted upload never leaves a half file under the real one.
            val temp = FileReplacement.temporarySibling(target, ".upload")
            val body = call.receiveChannel()
            try {
                withContext(Dispatchers.IO) {
                    fs.openWrite(temp).use { out -> body.toInputStream().use { it.copyTo(out, BUFFER) } }
                }
            } catch (e: Throwable) {
                runCatching { fs.delete(temp) }
                throw e
            }
            FileReplacement.commit(fs, temp, target, overwrite = call.parameters["overwrite"] == "1", discardIfNew = true)
            call.respond(HttpStatusCode.Created)
        }

        post("/api/mkdir") {
            access.requireWritable()
            val target = call.path(access)
            if (target == access.root) throw VfsException.AlreadyExists(target)
            access.fileSystem.createDirectory(target)
            call.respond(HttpStatusCode.Created)
        }

        post("/api/rename") {
            access.requireWritable()
            val path = call.path(access)
            val name = call.parameters["name"]?.takeIf(access::isValidChildName)
                ?: throw HttpError(HttpStatusCode.BadRequest, "Invalid name")
            if (path == access.root) throw HttpError(HttpStatusCode.BadRequest, "Can't rename the shared folder")
            // A new spelling of the same name "exists" where case is ignored; the file system tells those apart.
            val onlyCase = name != path.name && name.equals(path.name, ignoreCase = true)
            if (!onlyCase && access.fileSystem.stat(path.sibling(name)) != null) throw VfsException.AlreadyExists(path.sibling(name))
            access.fileSystem.rename(path, name)
            call.respond(HttpStatusCode.NoContent)
        }

        post("/api/delete") {
            access.requireWritable()
            val paths = call.parameters.getAll("path").orEmpty().map {
                access.resolve(it) ?: throw HttpError(HttpStatusCode.NotFound, "Not found")
            }
            if (access.root in paths) throw HttpError(HttpStatusCode.BadRequest, "Can't delete the shared folder")
            paths.forEach { access.remove(it) }
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

private fun ApplicationCall.authorized(access: ServerAccess): Boolean {
    if (access.anonymous) return true
    val header = request.headers[HttpHeaders.Authorization] ?: return false
    if (!header.startsWith("Basic ", ignoreCase = true)) return false
    val decoded = runCatching { String(Base64.getDecoder().decode(header.substring(6).trim()), Charsets.UTF_8) }.getOrNull() ?: return false
    val colon = decoded.indexOf(':')
    if (colon < 0) return false
    return access.checkLogin(decoded.substring(0, colon), decoded.substring(colon + 1))
}

private fun ApplicationCall.path(access: ServerAccess): VfsPath =
    access.resolve(parameters["path"] ?: "/") ?: throw HttpError(HttpStatusCode.NotFound, "Not found")

private fun ServerAccess.requireWritable() {
    if (readOnly) throw HttpError(HttpStatusCode.Forbidden, "Read-only")
}

private fun VfsException.status(): HttpStatusCode = when (this) {
    is VfsException.NotFound -> HttpStatusCode.NotFound
    is VfsException.AccessDenied -> HttpStatusCode.Forbidden
    is VfsException.AlreadyExists -> HttpStatusCode.Conflict
    is VfsException.Unsupported -> HttpStatusCode.NotImplemented
    is VfsException.Unreachable, is VfsException.AuthFailed, is VfsException.Untrusted -> HttpStatusCode.BadGateway
    else -> HttpStatusCode.InternalServerError
}

/** Sends [entry], or the part of it a `Range: bytes=a-b` header asks for. */
private suspend fun ApplicationCall.sendFile(access: ServerAccess, entry: FileEntry, download: Boolean, sniffText: Boolean = false) {
    val size = entry.size
    val seekable = Capability.SEEKABLE_READ in access.fileSystem.capabilities
    val range = request.headers[HttpHeaders.Range]?.takeIf { seekable && size >= 0 }?.let { parseRange(it, size) }
    if (range == LongRange.EMPTY) {
        response.header(HttpHeaders.ContentRange, "bytes */$size")
        respond(HttpStatusCode.RequestedRangeNotSatisfiable)
        return
    }
    if (seekable && size >= 0) response.header(HttpHeaders.AcceptRanges, "bytes")
    response.header(HttpHeaders.ContentDisposition, contentDisposition(entry.name, attachment = download))
    response.header(HttpHeaders.CacheControl, "no-cache")
    response.header("X-Content-Type-Options", "nosniff")
    val offset = range?.first ?: 0
    val length = range?.let { it.last - it.first + 1 } ?: size.takeIf { it >= 0 }
    val input = access.fileSystem.openRead(entry.path, offset)
    var mime = MimeTypes.forExtension(entry.extension)
    // Unknown types would be downloaded; logs, configs and the like are worth showing as text.
    if (sniffText && mime == MimeTypes.FALLBACK && looksLikeText(access, entry)) mime = "text/plain"
    val type = ContentType.parse(if (mime.startsWith("text/")) "$mime; charset=utf-8" else mime)
    // Shared files are untrusted documents, even when their owner chose to view them in the browser.
    // An opaque sandbox origin and no scripts/network prevent them from using the manager's login. Video and
    // sound can't run scripts (nosniff keeps them what they claim to be) and must stay out of the sandbox: the
    // player page a browser builds around them couldn't load the file from an opaque origin.
    if (!type.match(ContentType.Video.Any) && !type.match(ContentType.Audio.Any)) {
        response.header("Content-Security-Policy", "sandbox; default-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'")
    }
    respond(object : OutgoingContent.ReadChannelContent() {
        override val contentType = type
        override val contentLength = length
        override val status = if (range != null) HttpStatusCode.PartialContent else HttpStatusCode.OK
        override val headers = io.ktor.http.Headers.build {
            if (range != null) append(HttpHeaders.ContentRange, "bytes ${range.first}-${range.last}/$size")
        }
        override fun readFrom(): ByteReadChannel =
            (if (length != null) LimitedInputStream(input, length) else input).toByteReadChannel(Dispatchers.IO)
    })
}

/** The single range of `bytes=a-b`, `bytes=a-` or `bytes=-n`; null to send everything, [LongRange.EMPTY] if unsatisfiable. */
internal fun parseRange(header: String, size: Long): LongRange? {
    val spec = header.trim().takeIf { it.startsWith("bytes=") }?.substring(6) ?: return null
    if (',' in spec) return null // Several ranges: sending the whole file is allowed.
    val (startText, endText) = spec.split('-', limit = 2).takeIf { it.size == 2 }?.map(String::trim) ?: return null
    val range = when {
        startText.isEmpty() -> {
            val suffix = endText.toLongOrNull() ?: return null
            if (suffix <= 0) return LongRange.EMPTY
            (size - suffix).coerceAtLeast(0) until size
        }
        else -> {
            val start = startText.toLongOrNull() ?: return null
            val end = if (endText.isEmpty()) size - 1 else endText.toLongOrNull()?.coerceAtMost(size - 1) ?: return null
            start..end
        }
    }
    return if (range.first >= size || range.isEmpty()) LongRange.EMPTY else range
}

private class LimitedInputStream(input: InputStream, private var remaining: Long) : FilterInputStream(input) {
    override fun read(): Int = if (remaining <= 0) -1 else super.read().also { if (it >= 0) remaining-- }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (remaining <= 0) return -1
        val n = super.read(b, off, minOf(len.toLong(), remaining).toInt())
        if (n > 0) remaining -= n
        return n
    }
}

/** [above] are the real folders being packed, so that a link back into one of them doesn't go round forever. */
private suspend fun addToZip(
    access: ServerAccess,
    zip: ZipOutputStream,
    entry: FileEntry,
    name: String,
    above: Set<VfsPath> = emptySet(),
) {
    val fs = access.fileSystem
    if (entry.isSymlink && !access.canOpen(entry.path)) return
    if (entry.isDirectory) {
        val real = access.realPath(entry.path)
        // Where a folder link leads can't always be told; then it isn't entered at all.
        if (entry.isSymlink && (real == null || real in above)) return
        if (name.isNotEmpty()) zip.putNextEntry(ZipEntry("$name/").apply { if (entry.lastModified > 0) time = entry.lastModified })
        for (child in fs.list(entry.path).filter(access::isVisible).sortedBy { it.name }) {
            addToZip(access, zip, child, if (name.isEmpty()) child.name else "$name/${child.name}", above + listOfNotNull(real))
        }
    } else {
        withContext(Dispatchers.IO) {
            // Opened first: a link that leads nowhere leaves no entry behind.
            val input = try {
                fs.openRead(entry.path)
            } catch (e: VfsException) {
                if (entry.isSymlink) return@withContext
                throw e
            }
            input.use {
                zip.putNextEntry(ZipEntry(name).apply { if (entry.lastModified > 0) time = entry.lastModified })
                it.copyTo(zip, BUFFER)
                zip.closeEntry()
            }
        }
    }
}

/** Both forms of the file name: plain ASCII for old browsers, and the exact UTF-8 one. */
private fun contentDisposition(name: String, attachment: Boolean): String {
    val ascii = name.map { if (it.code in 0x20..0x7e && it != '"' && it != '\\') it else '_' }.joinToString("")
    val encoded = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    return "${if (attachment) "attachment" else "inline"}; filename=\"$ascii\"; filename*=UTF-8''$encoded"
}

/** Whether the start of [entry] is UTF-8 text without control characters other than whitespace. */
private suspend fun looksLikeText(access: ServerAccess, entry: FileEntry): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        // (readNBytes and CharBuffer.flip() returning CharBuffer don't exist on older Android.)
        val head = ByteArray(SNIFF_BYTES)
        var size = 0
        access.fileSystem.openRead(entry.path).use { input ->
            while (size < head.size) {
                val n = input.read(head, size, head.size - size)
                if (n < 0) break
                size += n
            }
        }
        val out = java.nio.CharBuffer.allocate(size)
        // Not the end of input: a character cut off at the end of the sample is left alone instead of failing.
        val result = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(head, 0, size), out, false)
        val text = out.array().concatToString(0, out.position())
        !result.isError && text.none { it < ' ' && it != '\n' && it != '\r' && it != '\t' && it != '\u000c' }
    }.getOrDefault(false)
}

/** Types browsers show themselves rather than download. */
private fun isViewable(mime: String): Boolean =
    mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/") || mime.startsWith("text/") ||
        mime in setOf("application/pdf", "application/json", "application/xml", "application/javascript")

private fun listJson(access: ServerAccess, web: WebOptions, dir: VfsPath, entries: List<FileEntry>): String = buildString {
    append("{\"path\":").append(jsonString(access.clientPath(dir)))
    append(",\"readOnly\":").append(access.readOnly)
    append(",\"recycleBin\":").append(access.keepsDeleted)
    append(",\"viewInBrowser\":").append(web.viewInBrowser)
    append(",\"binarySizes\":").append(web.binarySizes)
    append(",\"entries\":[")
    entries.forEachIndexed { i, e ->
        if (i > 0) append(',')
        append("{\"name\":").append(jsonString(e.name))
        append(",\"dir\":").append(e.isDirectory)
        append(",\"size\":").append(e.size)
        append(",\"modified\":").append(e.lastModified)
        if (e.isSymlink) append(",\"link\":true")
        if (!e.isDirectory) append(",\"view\":").append(isViewable(MimeTypes.forExtension(e.extension)))
        append('}')
    }
    append("]}")
}

internal fun jsonString(value: String): String = buildString {
    append('"')
    for (c in value) {
        when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < ' ' || c == ' ' || c == ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
    }
    append('"')
}

private const val BUFFER = 1 shl 16

/** Fastest compression: phones are slow at it, and most large files (media) don't compress anyway. */
private const val ZIP_LEVEL = 1

private const val SNIFF_BYTES = 4096

// An absolute name: release builds move the classes to other packages, which breaks names relative to them.
private val INDEX: String by lazy {
    requireNotNull(HttpFileServer::class.java.getResourceAsStream("/net/lenni0451/fileexplorer/server/http/index.html")) { "Web page missing" }.use { it.readBytes().decodeToString() }
}

/** The page with its texts filled in. */
private fun indexPage(web: WebOptions): ByteArray {
    val texts = web.texts ?: return INDEX.encodeToByteArray()
    // "</" would end the script element early.
    val json = texts.toJson().replace("</", "<\\/")
    return INDEX
        .replace("<html lang=\"en\">", "<html lang=${jsonString(texts.language)}>")
        .replace("/*TEXTS*/null", json)
        .encodeToByteArray()
}
