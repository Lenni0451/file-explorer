package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.lenni0451.fileexplorer.core.model.CompressFormat
import net.lenni0451.fileexplorer.core.model.CompressLevel
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.archive.ArchiveFileSystem
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ArchiveOperationsTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var root: File
    private lateinit var scope: CoroutineScope
    private lateinit var archives: ArchiveFileSystem
    private lateinit var engine: OperationEngine

    @Before
    fun setUp() {
        root = tmp.newFolder("root")
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        archives = ArchiveFileSystem(localFile = { File(it.path) }, tempDir = tmp.newFolder("temp"))
        val trash = FakeTrash(VfsPath.local(File(root, ".trash").absolutePath))
        engine = OperationEngine(VfsRegistry(listOf(LocalFileSystem(), archives)), trash, scope)
    }

    @After
    fun tearDown() = scope.cancel()

    private fun file(rel: String, content: String) = File(root, rel).apply { parentFile.mkdirs(); writeText(content) }
    private fun path(rel: String) = VfsPath.local(File(root, rel).absolutePath)

    private fun runJob(request: OperationRequest, policy: ConflictPolicy = ConflictPolicy.ASK): JobInfo = runBlocking {
        val id = engine.enqueue(request, policy)
        withTimeout(10_000) { engine.jobs.first { jobs -> !jobs.first { it.id == id }.status.isActive }.first { it.id == id } }
    }

    private fun tree(rel: String): List<String> {
        val base = File(root, rel)
        return base.walkTopDown().filter { it != base }
            .map { it.relativeTo(base).invariantSeparatorsPath + if (it.isDirectory) "/" else "=" + it.readText() }.sorted().toList()
    }

    private fun createSources() {
        file("src/a.txt", "A")
        file("src/folder/b.txt", "B".repeat(5000))
        file("src/folder/sub/c.txt", "C")
        File(root, "out").mkdirs()
    }

    @Test
    fun compressThenExtractIntoFolder() {
        createSources()
        val compress = runJob(OperationRequest.Compress(listOf(path("src/a.txt"), path("src/folder")), path("out/pack.zip")))
        assertThat(compress.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(File(root, "out").list()).asList().containsExactly("pack.zip") // no temp file left

        val extract = runJob(OperationRequest.Extract(path("out/pack.zip"), path("out"), intoFolder = true))
        assertThat(extract.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("out/pack")).containsExactly(
            "a.txt=A", "folder/", "folder/b.txt=" + "B".repeat(5000), "folder/sub/", "folder/sub/c.txt=C",
        )

        // A second extraction doesn't merge into the existing folder.
        runJob(OperationRequest.Extract(path("out/pack.zip"), path("out"), intoFolder = true))
        assertThat(File(root, "out/pack (1)/a.txt").readText()).isEqualTo("A")
    }

    @Test
    fun zippedFolderExtractsWithoutASecondFolderInside() {
        createSources()
        runJob(OperationRequest.Compress(listOf(path("src/folder")), path("out/folder.zip")))
        val extract = runJob(OperationRequest.Extract(path("out/folder.zip"), path("out"), intoFolder = true))
        assertThat(extract.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("out/folder")).containsExactly("b.txt=" + "B".repeat(5000), "sub/", "sub/c.txt=C")

        // Directly: the folder itself lands in the destination.
        File(root, "out2").mkdirs()
        runJob(OperationRequest.Extract(path("out/folder.zip"), path("out2"), intoFolder = false))
        assertThat(tree("out2")).containsExactly("folder/", "folder/b.txt=" + "B".repeat(5000), "folder/sub/", "folder/sub/c.txt=C")
    }

    @Test
    fun everyFormatAndLevelRoundTrips() {
        createSources()
        for (format in CompressFormat.entries) {
            for (level in format.levels.ifEmpty { listOf(CompressLevel.NORMAL) }) {
                val name = "pack-${level.name.lowercase()}${format.extension}"
                val compress = runJob(OperationRequest.Compress(listOf(path("src/a.txt"), path("src/folder")), path("out/$name"), format = format, level = level))
                assertWithMessage("$name: ${compress.errors}").that(compress.status).isEqualTo(JobStatus.COMPLETED)
                val extract = runJob(OperationRequest.Extract(path("out/$name"), path("out"), intoFolder = true))
                assertThat(extract.status).isEqualTo(JobStatus.COMPLETED)
                assertThat(tree("out/" + ArchivePaths.baseName(name))).containsExactly(
                    "a.txt=A", "folder/", "folder/b.txt=" + "B".repeat(5000), "folder/sub/", "folder/sub/c.txt=C",
                )
            }
        }
        assertThat(File(root, "out").list()!!.filter { it.endsWith(Operations.TEMP_SUFFIX) }).isEmpty()
    }

    @Test
    fun strongerLevelsMakeSmallerArchives() {
        file("src/text.txt", (1..20_000).joinToString("\n") { "line $it of some fairly repetitive text" })
        File(root, "out").mkdirs()
        for (format in CompressFormat.entries.filter { CompressLevel.STORE in it.levels }) {
            val sizes = listOf(CompressLevel.STORE, CompressLevel.MAXIMUM).map { level ->
                val target = "out/l-${level.name}${format.extension}"
                runJob(OperationRequest.Compress(listOf(path("src/text.txt")), path(target), format = format, level = level))
                File(root, target).length()
            }
            assertWithMessage("$format: $sizes").that(sizes[1]).isLessThan(sizes[0] / 4)
        }
    }

    @Test
    fun encryptedZipRoundTrip() {
        createSources()
        runJob(OperationRequest.Compress(listOf(path("src")), path("out/secret.zip"), password = "s3cret"))

        val withoutPassword = runJob(OperationRequest.Extract(path("out/secret.zip"), path("out"), intoFolder = false))
        assertThat(withoutPassword.status).isEqualTo(JobStatus.FAILED)

        File(root, "out/src").deleteRecursively()
        archives.setPassword(path("out/secret.zip"), "s3cret")
        val withPassword = runJob(OperationRequest.Extract(path("out/secret.zip"), path("out"), intoFolder = false))
        assertThat(withPassword.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("out/src")).contains("folder/sub/c.txt=C")
    }

    @Test
    fun wrongZipPasswordIsNoticedRightAway() {
        createSources()
        runJob(OperationRequest.Compress(listOf(path("src")), path("out/secret.zip"), password = "s3cret"))
        val archive = path("out/secret.zip")
        runBlocking {
            archives.setPassword(archive, "wrong")
            assertThat(archives.passwordWorks(archive)).isFalse()
            archives.setPassword(archive, "s3cret")
            assertThat(archives.passwordWorks(archive)).isTrue()
        }
    }

    @Test
    fun existingZipFollowsConflictPolicy() {
        createSources()
        file("out/pack.zip", "old")
        runJob(OperationRequest.Compress(listOf(path("src/a.txt")), path("out/pack.zip")), ConflictPolicy.KEEP_BOTH)
        assertThat(File(root, "out/pack.zip").readText()).isEqualTo("old")
        assertThat(File(root, "out/pack (1).zip").exists()).isTrue()
    }

    @Test
    fun baseNames() {
        assertThat(ArchivePaths.baseName("photos.tar.gz")).isEqualTo("photos")
        assertThat(ArchivePaths.baseName("a.zip")).isEqualTo("a")
        assertThat(ArchivePaths.baseName("noext")).isEqualTo("noext")
    }

    @Test
    fun passwordIsNotInToString() {
        assertThat(OperationRequest.Compress(listOf(path("a")), path("b.zip"), "hunter2").toString()).doesNotContain("hunter2")
    }

    // --- Editing zips through the engine ---

    private fun zipNames(rel: String) = net.lingala.zip4j.ZipFile(File(root, rel)).use { zip -> zip.fileHeaders.map { it.fileName }.sorted() }

    @Test
    fun copyIntoDeleteInAndMoveOutOfAZip() {
        createSources()
        runJob(OperationRequest.Compress(listOf(path("src/a.txt")), path("out/box.zip")))
        val box = ArchivePaths.root(path("out/box.zip"))

        val copy = runJob(OperationRequest.Copy(listOf(path("src/folder")), box))
        assertThat(copy.status).isEqualTo(JobStatus.COMPLETED)
        // Straight to the real names: no temporary entries left behind.
        assertThat(zipNames("out/box.zip").filter { !it.endsWith("/") }).containsExactly("a.txt", "folder/b.txt", "folder/sub/c.txt")

        val delete = runJob(OperationRequest.Delete(listOf(box.child("folder").child("sub"))))
        assertThat(delete.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(zipNames("out/box.zip").none { it.startsWith("folder/sub") }).isTrue()

        File(root, "moved").mkdirs()
        val move = runJob(OperationRequest.Move(listOf(box.child("folder")), path("moved")))
        assertThat(move.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("moved")).containsExactly("folder/", "folder/b.txt=" + "B".repeat(5000))
        assertThat(zipNames("out/box.zip")).containsExactly("a.txt")
    }
}
