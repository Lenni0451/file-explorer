package net.lenni0451.fileexplorer.server.http

import com.google.common.truth.Truth.assertThat
import io.ktor.client.request.basicAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import net.lenni0451.fileexplorer.server.Credentials
import net.lenni0451.fileexplorer.server.ServerAccess
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.FileSystemProvider
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

class HttpFileServerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun serve(
        readOnly: Boolean = false,
        credentials: Credentials? = null,
        web: WebOptions = WebOptions(),
        remover: (suspend (VfsPath) -> Unit)? = null,
        provider: FileSystemProvider = LocalFileSystem(),
        block: suspend ApplicationTestBuilder.(File) -> Unit,
    ) {
        val root = tmp.newFolder("root")
        val access = ServerAccess(
            VfsRegistry(listOf(provider)), VfsPath.local(root.absolutePath), readOnly, false, credentials,
            remover = remover, keepsDeleted = remover != null,
        )
        testApplication {
            application { fileServer(access, web) }
            block(root)
        }
    }

    @Test
    fun listAndDownload() = serve { root ->
        File(root, "Videos").mkdirs()
        File(root, "Videos/clip \"1\".mp4").writeBytes(ByteArray(1000) { it.toByte() })
        File(root, ".nomedia").writeText("")

        assertThat(client.get("/").bodyAsText()).contains("<title>File Explorer</title>")
        val list = client.get("/api/list?path=/").bodyAsText()
        assertThat(list).isEqualTo("{\"path\":\"/\",\"readOnly\":false,\"recycleBin\":false,\"viewInBrowser\":false,\"binarySizes\":true,\"entries\":[{\"name\":\"Videos\",\"dir\":true,\"size\":-1,\"modified\":${File(root, "Videos").lastModified()}}]}")
        assertThat(client.get("/api/list?path=/.nomedia").status).isEqualTo(HttpStatusCode.NotFound)
        assertThat(client.get("/api/list?path=/../..").bodyAsText()).contains("\"path\":\"/\"")
        val missing = client.get("/api/list?path=/missing")
        assertThat(missing.status).isEqualTo(HttpStatusCode.NotFound)
        assertThat(missing.bodyAsText()).doesNotContain(root.absolutePath)

        val whole = client.get("/file?path=/Videos/clip%20%221%22.mp4")
        assertThat(whole.status).isEqualTo(HttpStatusCode.OK)
        assertThat(whole.headers[HttpHeaders.ContentType]).isEqualTo("video/mp4")
        assertThat(whole.headers[HttpHeaders.AcceptRanges]).isEqualTo("bytes")
        assertThat(whole.bodyAsBytes().size).isEqualTo(1000)

        val part = client.get("/file?path=/Videos/clip%20%221%22.mp4&download=1") { header(HttpHeaders.Range, "bytes=100-199") }
        assertThat(part.status).isEqualTo(HttpStatusCode.PartialContent)
        assertThat(part.headers[HttpHeaders.ContentRange]).isEqualTo("bytes 100-199/1000")
        assertThat(part.headers[HttpHeaders.ContentDisposition]).isEqualTo("attachment; filename=\"clip _1_.mp4\"; filename*=UTF-8''clip%20%221%22.mp4")
        assertThat(part.bodyAsBytes()).isEqualTo(ByteArray(100) { (it + 100).toByte() })

        val tail = client.get("/file?path=/Videos/clip%20%221%22.mp4") { header(HttpHeaders.Range, "bytes=-10") }
        assertThat(tail.bodyAsBytes().size).isEqualTo(10)
        val bad = client.get("/file?path=/Videos/clip%20%221%22.mp4") { header(HttpHeaders.Range, "bytes=5000-") }
        assertThat(bad.status).isEqualTo(HttpStatusCode.RequestedRangeNotSatisfiable)
    }

    @Test
    fun zipFolder() = serve { root ->
        File(root, "A/B").mkdirs()
        File(root, "A/one.txt").writeText("1")
        File(root, "A/B/two.txt").writeText("22")
        File(root, "A/.secret").writeText("s")
        val bytes = client.get("/zip?path=/&name=A").bodyAsBytes()
        val names = ZipInputStream(bytes.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.map { it.name to zip.readBytes().decodeToString() }.toList()
        }
        assertThat(names).containsExactly("A/" to "", "A/B/" to "", "A/B/two.txt" to "22", "A/one.txt" to "1")
    }

    @Test
    fun linksCannotEscapeSharedFolder() = serve { root ->
        val outside = tmp.newFolder("outside")
        val secret = File(outside, "secret.txt").apply { writeText("keep") }
        File(root, "ordinary.txt").writeText("ordinary")
        Files.createSymbolicLink(File(root, "link").toPath(), outside.toPath())
        Files.createSymbolicLink(File(root, "alias.txt").toPath(), secret.toPath())

        for (url in listOf("/file?path=/link/secret.txt", "/raw/link/secret.txt", "/api/list?path=/link", "/file?path=/alias.txt")) {
            assertThat(client.get(url).status).isEqualTo(HttpStatusCode.Forbidden)
        }
        assertThat(client.put("/api/upload?path=/link/new.txt") {
            header("X-Requested-With", "fe")
            setBody("bad")
        }.status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(client.post("/api/delete?path=/link/secret.txt") {
            header("X-Requested-With", "fe")
        }.status).isEqualTo(HttpStatusCode.Forbidden)
        val listing = client.get("/api/list?path=/").bodyAsText()
        assertThat(listing).contains("alias.txt")
        assertThat(listing).contains("\"link\":true")
        val bytes = client.get("/zip?path=/").bodyAsBytes()
        val names = ZipInputStream(bytes.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.map { it.name }.toList()
        }
        assertThat(names).containsExactly("ordinary.txt")
        assertThat(secret.readText()).isEqualTo("keep")
        assertThat(outside.list()).asList().containsExactly("secret.txt")
    }

    @Test
    fun zipFollowsLinksInsideTheShareWithoutGoingRoundInCircles() = serve { root ->
        File(root, "A").mkdir()
        File(root, "A/one.txt").writeText("1")
        Files.createSymbolicLink(File(root, "A/back").toPath(), root.toPath())
        Files.createSymbolicLink(File(root, "A/copy.txt").toPath(), File(root, "A/one.txt").toPath())
        Files.createSymbolicLink(File(root, "A/broken").toPath(), File(root, "missing").toPath())

        val bytes = client.get("/zip?path=/").bodyAsBytes()
        val names = ZipInputStream(bytes.inputStream()).use { zip -> generateSequence { zip.nextEntry }.map { it.name }.toList() }

        assertThat(names).containsExactly("A/", "A/copy.txt", "A/one.txt")
    }

    @Test
    fun changes() = serve { root ->
        File(root, "a.txt").writeText("old")
        // Without the header (e.g. a form on another web site) nothing changes.
        assertThat(client.post("/api/mkdir?path=/New").status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(client.post("/api/mkdir?path=/New") { header("X-Requested-With", "fe") }.status).isEqualTo(HttpStatusCode.Created)
        assertThat(File(root, "New").isDirectory).isTrue()

        val upload = client.put("/api/upload?path=/New/ü.bin") { header("X-Requested-With", "fe"); setBody(ByteArray(300_000) { 7 }) }
        assertThat(upload.status).isEqualTo(HttpStatusCode.Created)
        assertThat(File(root, "New/ü.bin").length()).isEqualTo(300_000)
        assertThat(File(root, "New").list()!!.toList()).containsExactly("ü.bin")

        val conflict = client.put("/api/upload?path=/a.txt") { header("X-Requested-With", "fe"); setBody("new") }
        assertThat(conflict.status).isEqualTo(HttpStatusCode.Conflict)
        client.put("/api/upload?path=/a.txt&overwrite=1") { header("X-Requested-With", "fe"); setBody("new") }
        assertThat(File(root, "a.txt").readText()).isEqualTo("new")

        assertThat(client.post("/api/rename?path=/a.txt&name=b.txt") { header("X-Requested-With", "fe") }.status).isEqualTo(HttpStatusCode.NoContent)
        assertThat(client.post("/api/rename?path=/b.txt&name=New") { header("X-Requested-With", "fe") }.status).isEqualTo(HttpStatusCode.Conflict)
        assertThat(client.post("/api/delete?path=/b.txt&path=/New") { header("X-Requested-With", "fe") }.status).isEqualTo(HttpStatusCode.NoContent)
        assertThat(root.list()!!.toList()).isEmpty()
        assertThat(client.post("/api/delete?path=/") { header("X-Requested-With", "fe") }.status).isEqualTo(HttpStatusCode.BadRequest)
    }

    @Test
    fun shortStoredUploadPreservesOriginalAndCleansStaging() {
        val local = LocalFileSystem()
        val shortWrites = object : FileSystem by local, FileSystemProvider {
            override val scheme = VfsPath.SCHEME_FILE
            override fun fileSystemFor(path: VfsPath): FileSystem = this
            override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream {
                val output = local.openWrite(path, append)
                return object : FilterOutputStream(output) {
                    override fun write(bytes: ByteArray, offset: Int, length: Int) {
                        out.write(bytes, offset, minOf(1, length))
                    }
                }
            }
        }
        serve(provider = shortWrites) { root ->
            val target = File(root, "a.txt").apply { writeText("old") }
            val response = client.put("/api/upload?path=/a.txt&overwrite=1") {
                header("X-Requested-With", "fe")
                setBody("new content")
            }
            assertThat(response.status).isEqualTo(HttpStatusCode.InternalServerError)
            assertThat(target.readText()).isEqualTo("old")
            assertThat(root.listFiles()).asList().containsExactly(target)
        }
    }

    @Test
    fun failedUploadCommitRestoresOriginalAndKeepsCompletedUpload() {
        val local = LocalFileSystem()
        val failing = object : FileSystem by local, FileSystemProvider {
            override val scheme = VfsPath.SCHEME_FILE
            private var previous: VfsPath? = null
            override fun fileSystemFor(path: VfsPath): FileSystem = this
            override suspend fun rename(path: VfsPath, newName: String): VfsPath {
                if (newName == "a.txt" && path != previous) throw VfsException.Io("Commit refused")
                return local.rename(path, newName).also { if (path.name == "a.txt") previous = it }
            }
        }
        serve(provider = failing) { root ->
            val target = File(root, "a.txt").apply { writeText("old") }
            val response = client.put("/api/upload?path=/a.txt&overwrite=1") {
                header("X-Requested-With", "fe")
                setBody("new")
            }

            assertThat(response.status).isEqualTo(HttpStatusCode.InternalServerError)
            assertThat(target.readText()).isEqualTo("old")
            assertThat(root.listFiles()!!.filter { it != target }.single().readText()).isEqualTo("new")
        }
    }

    @Test
    fun concurrentUploadsDoNotShareStagingFilesOrLoseData() {
        val local = LocalFileSystem()
        val bothWriting = CountDownLatch(2)
        val staging = ConcurrentLinkedQueue<VfsPath>()
        val concurrent = object : FileSystem by local, FileSystemProvider {
            override val scheme = VfsPath.SCHEME_FILE
            override fun fileSystemFor(path: VfsPath): FileSystem = this
            override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream {
                staging += path
                val output = local.openWrite(path, append)
                return object : FilterOutputStream(output) {
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        bothWriting.countDown()
                        if (!bothWriting.await(10, TimeUnit.SECONDS)) throw IOException("Uploads did not overlap")
                        out.write(b, off, len)
                    }
                }
            }
        }
        serve(provider = concurrent) { root ->
            val target = File(root, "a.txt").apply { writeText("old") }
            val responses = coroutineScope {
                listOf("first", "second").map { body ->
                    async {
                        client.put("/api/upload?path=/a.txt&overwrite=1") {
                            header("X-Requested-With", "fe")
                            setBody(body)
                        }
                    }
                }.map { it.await() }
            }

            assertThat(responses.map { it.status }).containsExactly(HttpStatusCode.Created, HttpStatusCode.Created)
            assertThat(staging.toSet()).hasSize(2)
            assertThat(target.readText()).isAnyOf("first", "second")
            assertThat(root.listFiles()).asList().containsExactly(target)
        }
    }

    @Test
    fun readOnlyAndAuth() = serve(readOnly = true, credentials = Credentials("user", "pä")) { root ->
        File(root, "a.txt").writeText("a")
        val anonymous = client.get("/api/list")
        assertThat(anonymous.status).isEqualTo(HttpStatusCode.Unauthorized)
        assertThat(anonymous.headers[HttpHeaders.WWWAuthenticate]).startsWith("Basic")
        assertThat(client.get("/api/list") { basicAuth("user", "wrong") }.status).isEqualTo(HttpStatusCode.Unauthorized)
        assertThat(client.get("/api/list") { basicAuth("user", "pä") }.bodyAsText()).contains("\"readOnly\":true")
        val delete = client.post("/api/delete?path=/a.txt") { basicAuth("user", "pä"); header("X-Requested-With", "fe") }
        assertThat(delete.status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(File(root, "a.txt").exists()).isTrue()
    }

    @Test
    fun portInUseFailsStart() {
        val access = ServerAccess(VfsRegistry(listOf(LocalFileSystem())), VfsPath.local(tmp.root.absolutePath), false, false, null)
        java.net.ServerSocket(0).use { taken ->
            val error = runCatching { HttpFileServer(access, taken.localPort).start() }.exceptionOrNull()
            assertThat(generateSequence(error) { it.cause }.any { it is java.net.BindException }).isTrue()
        }
        // Real sockets work as well.
        val server = HttpFileServer(access, 0)
        val port = server.start()
        try {
            val code = (java.net.URI("http://127.0.0.1:$port/").toURL().openConnection() as java.net.HttpURLConnection).responseCode
            assertThat(code).isEqualTo(200)
        } finally {
            server.stop()
        }
    }

    @Test
    fun ranges() {
        assertThat(parseRange("bytes=0-", 10)).isEqualTo(0L..9L)
        assertThat(parseRange("bytes=2-100", 10)).isEqualTo(2L..9L)
        assertThat(parseRange("bytes=-3", 10)).isEqualTo(7L..9L)
        assertThat(parseRange("bytes=10-", 10)).isEqualTo(LongRange.EMPTY)
        assertThat(parseRange("bytes=0-1,4-5", 10)).isNull()
        assertThat(parseRange("items=0-1", 10)).isNull()
    }

    @Test
    fun rawAddressesShowFiles() = serve(web = WebOptions(viewInBrowser = true)) { root ->
        File(root, "My Photos").mkdirs()
        File(root, "My Photos/a b.jpg").writeBytes(byteArrayOf(1, 2, 3))
        File(root, "notes.cfg").writeText("key = välue\n")
        File(root, "blob.bin").writeBytes(byteArrayOf(0, 1, 2, 0))

        val list = client.get("/api/list?path=/").bodyAsText()
        assertThat(list).contains("\"viewInBrowser\":true")
        assertThat(list).contains("\"name\":\"blob.bin\",\"dir\":false,\"size\":4,\"modified\":${File(root, "blob.bin").lastModified()},\"view\":false")

        val image = client.get("/raw/My%20Photos/a%20b.jpg")
        assertThat(image.headers[HttpHeaders.ContentType]).isEqualTo("image/jpeg")
        assertThat(image.headers[HttpHeaders.ContentDisposition]).startsWith("inline")
        assertThat(image.bodyAsBytes()).isEqualTo(byteArrayOf(1, 2, 3))
        // Unknown types that are text are shown as text, binary ones keep the generic type.
        assertThat(client.get("/raw/notes.cfg").headers[HttpHeaders.ContentType]).isEqualTo("text/plain; charset=utf-8")
        assertThat(client.get("/raw/blob.bin").headers[HttpHeaders.ContentType]).isEqualTo("application/octet-stream")
        assertThat(client.get("/raw/My%20Photos").status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(client.get("/raw/..%2F..%2Fetc/passwd").status).isEqualTo(HttpStatusCode.NotFound)
    }

    @Test
    fun sharedDocumentsAreSandboxedWithoutRestrictingTheManager() = serve(web = WebOptions(viewInBrowser = true)) { root ->
        val attack = "<script>fetch('/api/delete?path=/keep.txt',{method:'POST',headers:{'X-Requested-With':'fe'}})</script>"
        File(root, "attack.html").writeText(attack)
        File(root, "attack.svg").writeText("<svg xmlns=\"http://www.w3.org/2000/svg\">$attack</svg>")
        File(root, "keep.txt").writeText("keep")
        for (url in listOf("/raw/attack.html", "/raw/attack.svg", "/file?path=/attack.html", "/file?path=/attack.html&download=1")) {
            val response = client.get(url)
            assertThat(response.status).isEqualTo(HttpStatusCode.OK)
            assertThat(response.headers["Content-Security-Policy"]).isEqualTo(
                "sandbox; default-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'",
            )
            assertThat(response.headers["X-Content-Type-Options"]).isEqualTo("nosniff")
        }
        val range = client.get("/raw/attack.html") { header(HttpHeaders.Range, "bytes=0-9") }
        assertThat(range.status).isEqualTo(HttpStatusCode.PartialContent)
        assertThat(range.headers["Content-Security-Policy"]).startsWith("sandbox;")
        // A sandboxed video or sound file opened on its own would never play.
        for (name in listOf("clip.mp4", "song.mp3")) {
            File(root, name).writeText("media")
            val media = client.get("/raw/$name")
            assertThat(media.headers["Content-Security-Policy"]).isNull()
            assertThat(media.headers["X-Content-Type-Options"]).isEqualTo("nosniff")
        }
        assertThat(client.get("/").headers["Content-Security-Policy"]).isNull()
        assertThat(client.get("/api/list").headers["Content-Security-Policy"]).isNull()
    }

    @Test
    fun deletingUsesTheRemover() {
        val removed = mutableListOf<String>()
        serve(remover = { removed += it.name }) { root ->
            File(root, "a.txt").writeText("a")
            assertThat(client.get("/api/list?path=/").bodyAsText()).contains("\"recycleBin\":true")
            val r = client.post("/api/delete?path=/a.txt") { header("X-Requested-With", "test") }
            assertThat(r.status).isEqualTo(HttpStatusCode.NoContent)
            assertThat(removed).containsExactly("a.txt")
            // The remover decides what happens to the file.
            assertThat(File(root, "a.txt").exists()).isTrue()
        }
    }

    @Test
    fun pageGetsTheAppsTexts() = serve(
        web = WebOptions(texts = WebTexts("de", mapOf("upload" to "Hochladen </script>"), mapOf("delete_many" to mapOf("one" to "x", "other" to "y")))),
    ) {
        val page = client.get("/").bodyAsText()
        assertThat(page).contains("<html lang=\"de\">")
        assertThat(page).contains("\"upload\":\"Hochladen <\\/script>\"")
        assertThat(page).contains("\"delete_many\":{\"one\":\"x\",\"other\":\"y\"}")
        assertThat(page).doesNotContain("/*TEXTS*/")
    }
}
