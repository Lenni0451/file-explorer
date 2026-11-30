package net.lenni0451.fileexplorer.vfs.webdav

import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.renameAllowingCaseChange
import net.lenni0451.fileexplorer.vfs.skipFully
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import okhttp3.Call
import okhttp3.Callback
import net.lenni0451.fileexplorer.vfs.DiscardableStream
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.remote.RemoteTimings
import net.lenni0451.fileexplorer.vfs.remote.ConnectionSource
import net.lenni0451.fileexplorer.vfs.remote.RemoteFileSystemProvider
import net.lenni0451.fileexplorer.vfs.remote.remoteIo
import net.lenni0451.fileexplorer.vfs.remote.toVfsException
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.internal.tls.OkHostnameVerifier
import okio.BufferedSink
import okio.source
import org.w3c.dom.Element
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSession
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import javax.xml.parsers.DocumentBuilderFactory

/**
 * WebDAV (Nextcloud, ownCloud, NAS boxes, Apache/nginx): paths are `webdav://<id>/<path below the base URL>`.
 * The host field may hold a whole URL (`https://cloud.example.com/remote.php/dav/files/me`): its path becomes the
 * base that browsing starts from. Basic authentication; certificates the system doesn't trust (self-signed) are
 * confirmed once and pinned, like for FTPS.
 */
class WebDavFileSystemProvider(connections: ConnectionSource) : RemoteFileSystemProvider(connections) {
    override val protocol = RemoteProtocol.WEBDAV

    /** One HTTP client per connection: its own trust (pinned certificate) and login. */
    private class Session(val client: OkHttpClient, val base: HttpUrl, val presented: () -> String?)

    private val sessions = ConcurrentHashMap<Long, Session>()

    override fun createFileSystem(id: Long): FileSystem = WebDavFileSystem(id)

    override fun invalidate(id: Long) {
        sessions.remove(id)?.client?.let { client ->
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    override suspend fun startPath(connection: RemoteConnection): VfsPath =
        pathOf(connection, connection.pathSegments.joinToString("/", "/"))

    override suspend fun test(connection: RemoteConnection) = remoteIo {
        val session = open(connection)
        try {
            val start = connection.pathSegments.joinToString("/", "/")
            propfind(session, connection, start, depth = 0)
            Unit
        } finally {
            session.client.dispatcher.executorService.shutdown()
            session.client.connectionPool.evictAll()
        }
    }

    private fun session(connection: RemoteConnection): Session = sessions.getOrPut(connection.id) { open(connection) }

    private fun open(connection: RemoteConnection): Session {
        var presented: String? = null
        val pinned = connection.trustedFingerprint
        val system = systemTrust()
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = throw CertificateException()
            override fun getAcceptedIssuers(): Array<X509Certificate> = system?.acceptedIssuers ?: emptyArray()
            override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
                val fingerprint = fingerprint(chain.first())
                if (pinned.isNotEmpty() && fingerprint == pinned) return
                try {
                    system?.checkServerTrusted(chain, authType) ?: throw CertificateException("No system trust store")
                } catch (e: CertificateException) {
                    presented = fingerprint
                    throw e
                }
            }
        }
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
        val base = baseUrl(connection)
        val builder = OkHttpClient.Builder()
            .connectTimeout(RemoteTimings.connectMillis, TimeUnit.MILLISECONDS)
            .readTimeout(RemoteTimings.responseMillis, TimeUnit.MILLISECONDS)
            .writeTimeout(RemoteTimings.responseMillis, TimeUnit.MILLISECONDS)
            .sslSocketFactory(ssl.socketFactory, trust)
            // A pinned (self-signed) certificate rarely names the host it is used for.
            .hostnameVerifier { host, session: SSLSession ->
                val cert = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
                (pinned.isNotEmpty() && cert != null && fingerprint(cert) == pinned) || OkHostnameVerifier.verify(host, session)
            }
        if (!connection.anonymous) {
            val credentials = Credentials.basic(connection.username, connection.password, Charsets.UTF_8)
            builder.addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("Authorization", credentials).build()) }
        }
        return Session(builder.build(), base) { presented }
    }

    /** `https://host:port/prefix` from the host field (a name or a whole URL), the HTTPS switch and the port. */
    private fun baseUrl(connection: RemoteConnection): HttpUrl {
        val raw = connection.host.trim()
        val https = when {
            raw.startsWith("https://", ignoreCase = true) -> true
            raw.startsWith("http://", ignoreCase = true) -> false
            else -> connection.webdavHttps
        }
        val rest = raw.substringAfter("://", raw).trimEnd('/')
        // A port in the host field ("nas:8080") counts unless the port field says otherwise.
        val parsed = "${if (https) "https" else "http"}://$rest/".toHttpUrlOrNull()
            ?: throw VfsException.Unreachable("Not a valid address: ${connection.host}")
        return if (connection.port in 1..65535) parsed.newBuilder().port(connection.port).build() else parsed
    }

    /** The URL of server path [path] ("/a/b"); folders end with "/" (some servers redirect otherwise). */
    private fun urlOf(session: Session, path: String, directory: Boolean = false): HttpUrl {
        val builder = session.base.newBuilder()
        // The base ends with an empty segment ("/prefix/"): replace it, then add the path's own.
        if (session.base.pathSegments.lastOrNull() == "") builder.removePathSegment(session.base.pathSegments.size - 1)
        path.split('/').filter { it.isNotEmpty() }.forEach { builder.addPathSegment(it) }
        if (directory) builder.addPathSegment("")
        return builder.build()
    }

    // --- Requests ---

    private fun execute(session: Session, connection: RemoteConnection, path: VfsPath, request: Request): Response {
        val response = try {
            session.client.newCall(request).execute()
        } catch (e: IOException) {
            throw requestFailure(session, connection, e)
        }
        return checkedResponse(connection, path, response)
    }

    private fun requestFailure(session: Session, connection: RemoteConnection, error: IOException): VfsException {
        if (error is SSLException) {
            val seen = session.presented()
            if (seen != null && seen != connection.trustedFingerprint) {
                return VfsException.Untrusted(connection.id.toString(), seen, changed = connection.trustedFingerprint.isNotEmpty())
            }
        }
        return error.toVfsException()
    }

    private fun checkedResponse(connection: RemoteConnection, path: VfsPath, response: Response): Response {
        if (response.code in 200..299) return response
        val code = response.code
        response.close()
        throw when (code) {
            401 -> VfsException.AuthFailed(connection.id.toString())
            403 -> VfsException.AccessDenied(path)
            404, 409 -> VfsException.NotFound(path)
            405, 412 -> VfsException.AlreadyExists(path)
            else -> VfsException.Io("HTTP $code for ${path.path.ifEmpty { "/" }}")
        }
    }

    private fun propfind(session: Session, connection: RemoteConnection, serverPath: String, depth: Int): List<Pair<List<String>, DavProps>> {
        val path = pathOf(connection, serverPath)
        val request = Request.Builder()
            .url(urlOf(session, serverPath, directory = depth > 0))
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML))
            .header("Depth", depth.toString())
            .build()
        execute(session, connection, path, request).use { response ->
            val body = response.body ?: return emptyList()
            return parseMultistatus(body.byteStream(), response.request.url)
        }
    }

    private data class DavProps(val isDirectory: Boolean, val size: Long, val modified: Long)

    /** The responses of a multistatus: each one's decoded path segments and properties. */
    private fun parseMultistatus(input: InputStream, requestUrl: HttpUrl): List<Pair<List<String>, DavProps>> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // A server's XML must not reach out for anything else.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            isExpandEntityReferences = false
        }
        val doc = try {
            factory.newDocumentBuilder().parse(input)
        } catch (e: Exception) {
            throw VfsException.Io("Not a WebDAV answer: ${e.message}", e)
        }
        val result = mutableListOf<Pair<List<String>, DavProps>>()
        val responses = doc.getElementsByTagNameNS(DAV, "response")
        for (i in 0 until responses.length) {
            val response = responses.item(i) as Element
            val href = response.firstText("href") ?: continue
            val url = href.toHttpUrlOrNull() ?: requestUrl.resolve(href) ?: continue
            var isDirectory = false
            var size = -1L
            var modified = 0L
            val propstats = response.getElementsByTagNameNS(DAV, "propstat")
            for (j in 0 until propstats.length) {
                val propstat = propstats.item(j) as Element
                if (propstat.firstText("status")?.contains(" 200 ") == false) continue
                if (propstat.getElementsByTagNameNS(DAV, "collection").length > 0) isDirectory = true
                propstat.firstText("getcontentlength")?.trim()?.toLongOrNull()?.let { size = it }
                propstat.firstText("getlastmodified")?.let { text ->
                    runCatching { ZonedDateTime.parse(text.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
                        .getOrNull()?.let { modified = it }
                }
            }
            result += url.pathSegments.filter { it.isNotEmpty() } to DavProps(isDirectory, if (isDirectory) -1 else size, modified)
        }
        return result
    }

    private fun Element.firstText(local: String): String? = getElementsByTagNameNS(DAV, local).item(0)?.textContent

    /** Server path segments below the base, for a response's segments (null if outside it). */
    private fun relative(session: Session, segments: List<String>): List<String>? {
        val base = session.base.pathSegments.filter { it.isNotEmpty() }
        if (segments.size < base.size || segments.subList(0, base.size) != base) return null
        return segments.drop(base.size)
    }

    // --- File system ---

    private inner class WebDavFileSystem(private val id: Long) : FileSystem {
        override val capabilities = setOf(Capability.WRITE, Capability.SEEKABLE_READ, Capability.MOVE_WITHIN, Capability.DELETE_TREE, Capability.NO_SYMLINKS)

        private suspend fun <T> withSession(path: VfsPath, block: (Session, RemoteConnection) -> T): T = remoteIo {
            val connection = connection(id, path)
            block(session(connection), connection)
        }

        private fun entryOf(connection: RemoteConnection, relative: List<String>, props: DavProps) = FileEntry(
            path = pathOf(connection, relative.joinToString("/", "/")),
            isDirectory = props.isDirectory,
            size = props.size,
            lastModified = props.modified,
        )

        override suspend fun list(dir: VfsPath): List<FileEntry> = withSession(dir) { session, connection ->
            val own = relativeSegments(dir)
            propfind(session, connection, dir.path, depth = 1).mapNotNull { (segments, props) ->
                val rel = relative(session, segments) ?: return@mapNotNull null
                // The folder itself is part of the answer.
                if (rel == own) return@mapNotNull null
                if (rel.size != own.size + 1) return@mapNotNull null
                entryOf(connection, rel, props)
            }
        }

        override suspend fun stat(path: VfsPath): FileEntry? = withSession(path) { session, connection ->
            try {
                propfind(session, connection, path.path, depth = 0).firstOrNull()?.let { (segments, props) ->
                    entryOf(connection, relative(session, segments) ?: relativeSegments(path), props)
                }
            } catch (_: VfsException.NotFound) {
                null
            }
        }

        private fun relativeSegments(path: VfsPath) = path.path.split('/').filter { it.isNotEmpty() }

        // Checked first: not every server answers MKCOL on an existing folder with 405 (rclone succeeds), and a
        // PUT would replace an existing file.
        override suspend fun createDirectory(path: VfsPath) {
            if (stat(path) != null) throw VfsException.AlreadyExists(path)
            withSession(path) { session, connection ->
                val request = Request.Builder().url(urlOf(session, path.path, directory = true)).method("MKCOL", null).build()
                execute(session, connection, path, request).close()
            }
        }

        override suspend fun createFile(path: VfsPath) {
            if (stat(path) != null) throw VfsException.AlreadyExists(path)
            withSession(path) { session, connection ->
                val request = Request.Builder().url(urlOf(session, path.path)).put(ByteArray(0).toRequestBody(null)).build()
                execute(session, connection, path, request).close()
            }
        }

        override suspend fun rename(path: VfsPath, newName: String): VfsPath =
            renameAllowingCaseChange(path, newName, ::list, ::move)

        override suspend fun move(source: VfsPath, target: VfsPath) = withSession(source) { session, connection ->
            val directory = propfind(session, connection, source.path, depth = 0).firstOrNull()?.second?.isDirectory == true
            val request = Request.Builder()
                .url(urlOf(session, source.path, directory))
                .method("MOVE", null)
                .header("Destination", urlOf(session, target.path, directory).toString())
                .header("Overwrite", "F")
                .build()
            execute(session, connection, target, request).close()
        }

        /** Folders with everything in them, in one request. */
        override suspend fun delete(path: VfsPath) = withSession(path) { session, connection ->
            val directory = propfind(session, connection, path.path, depth = 0).firstOrNull()?.second?.isDirectory == true
            val request = Request.Builder().url(urlOf(session, path.path, directory)).delete().build()
            execute(session, connection, path, request).close()
        }

        override suspend fun openRead(path: VfsPath, offset: Long): InputStream = withSession(path) { session, connection ->
            val builder = Request.Builder().url(urlOf(session, path.path)).get()
            if (offset > 0) builder.header("Range", "bytes=$offset-")
            val response = try {
                execute(session, connection, path, builder.build())
            } catch (e: VfsException.Io) {
                // 416: asked for the end of the file.
                if (offset > 0 && e.message?.contains("HTTP 416") == true) return@withSession java.io.ByteArrayInputStream(ByteArray(0))
                throw e
            }
            val input = response.body?.byteStream() ?: java.io.ByteArrayInputStream(ByteArray(0))
            // A server that ignores ranges sends the whole file.
            if (offset > 0 && response.code == 200) {
                try {
                    input.skipFully(offset)
                } catch (e: IOException) {
                    response.close()
                    throw e
                }
            }
            object : FilterInputStream(input) {
                override fun close() {
                    runCatching { super.close() }
                    response.close()
                }
            }
        }

        /** Streams the upload while it is written (no temporary copy); the server's answer comes with [close]. */
        override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream {
            val owner = currentCoroutineContext().job
            return withSession(path) { session, connection ->
                if (append) throw VfsException.Unsupported("appending over WebDAV")
                UploadStream(session, connection, path, urlOf(session, path.path), owner)
            }
        }
    }

    /** Streams a PUT through OkHttp's dispatcher; cancellation aborts transport and both pipe endpoints. */
    @OptIn(InternalCoroutinesApi::class)
    private inner class UploadStream(
        session: Session,
        connection: RemoteConnection,
        path: VfsPath,
        url: HttpUrl,
        owner: Job,
    ) : OutputStream(), DiscardableStream {
        private val input = PipedInputStream(PIPE_SIZE)
        private val output = PipedOutputStream(input)
        private val failure = AtomicReference<Throwable?>(null)
        private val completion = CountDownLatch(1)
        private val closed = AtomicBoolean(false)
        private val finished = AtomicBoolean(false)
        private val call: Call
        private val cancellation: DisposableHandle
        private val finishTimeoutMillis = session.client.readTimeoutMillis.toLong().takeIf { it > 0 } ?: 60_000L

        init {
            val body = object : RequestBody() {
                override fun contentType() = OCTET
                override fun contentLength() = -1L
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) {
                    sink.writeAll(input.source())
                }
            }
            call = session.client.newCall(Request.Builder().url(url).put(body).build())
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = complete(requestFailure(session, connection, e))
                override fun onResponse(call: Call, response: Response) {
                    val error = runCatching { checkedResponse(connection, path, response).close() }.exceptionOrNull()
                    complete(error)
                }
            })
            // Ordinary completion handlers run only after a blocked writer exits. Observe cancellation
            // when it starts, so aborting the call/pipe is what lets that writer exit in the first place.
            cancellation = owner.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
                if (cause != null) abort(IOException("Upload cancelled", cause))
            }
        }

        private fun complete(error: Throwable?) {
            if (error != null) failure.compareAndSet(null, error)
            runCatching { input.close() }
            completion.countDown()
        }

        private fun abort(error: Throwable) {
            if (finished.get()) return
            failure.compareAndSet(null, error)
            call.cancel()
            runCatching { output.close() }
            complete(error)
        }

        override fun discard() {
            abort(IOException("Upload discarded"))
            cancellation.dispose()
        }

        override fun write(b: Int) = guarded { output.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) = guarded { output.write(b, off, len) }
        override fun flush() = guarded { output.flush() }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                output.close()
                // Bound the server acknowledgement wait; this does not limit the duration of the upload.
                if (!completion.await(finishTimeoutMillis, TimeUnit.MILLISECONDS)) {
                    abort(IOException("Timed out waiting for upload acknowledgement"))
                }
                failure.get()?.let { throw IOException(it.message, it) }
            } catch (e: IOException) {
                abort(e)
                throw failure.get()?.let { IOException(it.message, it) } ?: e
            } catch (e: InterruptedException) {
                abort(e)
                Thread.currentThread().interrupt()
                throw IOException("Upload interrupted", e)
            } finally {
                finished.set(true)
                cancellation.dispose()
                runCatching { input.close() }
            }
        }

        private inline fun guarded(block: () -> Unit) {
            try {
                failure.get()?.let { throw IOException(it.message, it) }
                block()
            } catch (e: IOException) {
                abort(e)
                throw failure.get()?.let { IOException(it.message, it) } ?: e
            }
        }
    }

    companion object {
        private const val DAV = "DAV:"
        private const val PIPE_SIZE = 1 shl 20
        private val XML = "application/xml; charset=utf-8".toMediaType()
        private val OCTET = "application/octet-stream".toMediaType()
        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"""

        private fun systemTrust(): X509TrustManager? = runCatching {
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
                .trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
        }.getOrNull()

        /** `SHA256:` + colon separated hex of the certificate, like browsers show it (same as for FTPS). */
        fun fingerprint(cert: X509Certificate): String =
            "SHA256:" + MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":") { "%02X".format(it) }
    }
}
