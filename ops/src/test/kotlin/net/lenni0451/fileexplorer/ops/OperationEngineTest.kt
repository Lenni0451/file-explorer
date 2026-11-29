package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.FileSystemProvider
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class OperationEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var root: File
    private lateinit var scope: CoroutineScope
    private lateinit var trash: FakeTrash
    private lateinit var engine: OperationEngine

    @Before
    fun setUp() {
        root = tmp.newFolder("root")
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        trash = FakeTrash(VfsPath.local(File(root, ".trash").absolutePath))
        engine = OperationEngine(VfsRegistry(listOf(LocalFileSystem())), trash, scope)
    }

    @After
    fun tearDown() = scope.cancel()

    private fun file(rel: String, content: String = rel): File =
        File(root, rel).apply { parentFile.mkdirs(); writeText(content) }

    private fun dir(rel: String): File = File(root, rel).apply { mkdirs() }
    private fun path(rel: String) = VfsPath.local(File(root, rel).absolutePath)

    private fun runJob(request: OperationRequest, policy: ConflictPolicy = ConflictPolicy.ASK): JobInfo = runBlocking {
        val id = engine.enqueue(request, policy)
        awaitDone(id)
    }

    private suspend fun awaitDone(id: Long): JobInfo = withTimeout(10_000) {
        engine.jobs.first { jobs -> jobs.first { it.id == id }.status.isActive.not() }.first { it.id == id }
    }

    private fun tree(rel: String): List<String> {
        val base = File(root, rel)
        return base.walkTopDown().filter { it != base }.map { it.relativeTo(base).invariantSeparatorsPath + if (it.isDirectory) "/" else "=" + it.readText() }.sorted().toList()
    }

    @Test
    fun copiesFilesAndFolderTrees() {
        file("src/a.txt", "A")
        file("src/folder/b.txt", "B")
        file("src/folder/sub/c.txt", "C")
        dir("dst")
        val job = runJob(OperationRequest.Copy(listOf(path("src/a.txt"), path("src/folder")), path("dst")))
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("dst")).containsExactly("a.txt=A", "folder/", "folder/b.txt=B", "folder/sub/", "folder/sub/c.txt=C")
        assertThat(tree("src")).hasSize(5) // originals untouched
        assertThat(job.filesTotal).isEqualTo(5)
        assertThat(job.filesDone).isEqualTo(5)
        assertThat(job.bytesDone).isEqualTo(3)
        assertThat(job.fraction).isEqualTo(1f)
    }

    @Test
    fun copyingAFolderIntoItsOwnFolderDuplicatesIt() {
        file("src/my.folder/a.txt", "A")
        val job = runJob(OperationRequest.Copy(listOf(path("src/my.folder")), path("src")))
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("src")).containsExactly("my.folder/", "my.folder/a.txt=A", "my.folder (1)/", "my.folder (1)/a.txt=A")
    }

    @Test
    fun aMissingSourceIsReportedOnce() {
        dir("dst")
        val job = runJob(OperationRequest.Copy(listOf(path("gone")), path("dst")))
        assertThat(job.status).isEqualTo(JobStatus.FAILED)
        assertThat(job.errors.map { it.path }).containsExactly(path("gone"))
    }

    @Test
    fun deletingFolderDoesNotDeleteDirectorySymlinkTargets() {
        val outside = dir("outside")
        val kept = file("outside/keep.txt", "keep")
        val selected = dir("selected")
        file("selected/remove.txt")
        Files.createSymbolicLink(File(selected, "link").toPath(), outside.toPath())

        val job = runJob(OperationRequest.Delete(listOf(path("selected"))))

        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(selected.exists()).isFalse()
        assertThat(kept.readText()).isEqualTo("keep")
    }

    @Test
    fun deletingDirectorySymlinkDoesNotDeleteItsTarget() {
        val outside = dir("outside")
        val kept = file("outside/keep.txt", "keep")
        val link = File(root, "link").toPath()
        Files.createSymbolicLink(link, outside.toPath())

        val job = runJob(OperationRequest.Delete(listOf(path("link"))))

        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(Files.exists(link, LinkOption.NOFOLLOW_LINKS)).isFalse()
        assertThat(kept.readText()).isEqualTo("keep")
    }

    @Test
    fun deletingFolderWithSymlinkCycleFinishes() {
        val selected = dir("selected")
        file("selected/remove.txt")
        Files.createSymbolicLink(File(selected, "loop").toPath(), selected.toPath())

        val job = runJob(OperationRequest.Delete(listOf(path("selected"))))

        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(selected.exists()).isFalse()
    }

    @Test
    fun deletesDanglingSymlink() {
        val link = File(root, "link").toPath()
        Files.createSymbolicLink(link, File(root, "missing").toPath())

        val job = runJob(OperationRequest.Delete(listOf(path("link"))))

        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(Files.exists(link, LinkOption.NOFOLLOW_LINKS)).isFalse()
    }

    @Test
    fun copyingDirectorySymlinkFailsBeforeWriting() {
        val source = dir("src")
        file("src/keep.txt", "keep")
        Files.createSymbolicLink(File(source, "loop").toPath(), source.toPath())
        dir("dst")

        val job = runJob(OperationRequest.Copy(listOf(path("src")), path("dst")))

        assertThat(job.status).isEqualTo(JobStatus.FAILED)
        assertThat(tree("dst")).isEmpty()
        assertThat(File(source, "keep.txt").readText()).isEqualTo("keep")
    }

    @Test
    fun compressingDirectorySymlinkFailsBeforeWriting() {
        val source = dir("src")
        file("src/keep.txt", "keep")
        Files.createSymbolicLink(File(source, "loop").toPath(), source.toPath())
        dir("dst")

        val job = runJob(OperationRequest.Compress(listOf(path("src")), path("dst/archive.zip")))

        assertThat(job.status).isEqualTo(JobStatus.FAILED)
        assertThat(tree("dst")).isEmpty()
        assertThat(File(source, "keep.txt").readText()).isEqualTo("keep")
    }

    @Test
    fun movingDirectorySymlinkDoesNotMergeItsTargetsContents() {
        val outside = dir("outside")
        val kept = file("outside/keep.txt", "keep")
        dir("src")
        val link = File(root, "src/link").toPath()
        Files.createSymbolicLink(link, outside.toPath())
        file("dst/link/existing.txt", "existing")

        val job = runJob(OperationRequest.Move(listOf(path("src/link")), path("dst")), ConflictPolicy.SKIP)

        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(job.skipped).isEqualTo(1)
        assertThat(Files.isSymbolicLink(link)).isTrue()
        assertThat(kept.readText()).isEqualTo("keep")
        assertThat(tree("dst")).containsExactly("link/", "link/existing.txt=existing")
    }

    /** Local storage that reports only [free] bytes of free space. */
    private class SmallDisk(private val local: LocalFileSystem, private val free: Long) : FileSystem by local, FileSystemProvider {
        override val scheme = VfsPath.SCHEME_FILE
        override fun fileSystemFor(path: VfsPath): FileSystem = this
        override suspend fun freeSpace(path: VfsPath): Long = free
    }

    @Test
    fun copyThatDoesNotFitFailsBeforeWriting() {
        file("src/big.bin", "x".repeat(1000))
        file("src/folder/more.bin", "y".repeat(500))
        dir("dst")
        engine = OperationEngine(VfsRegistry(listOf(SmallDisk(LocalFileSystem(), free = 1200))), trash, scope)
        val job = runJob(OperationRequest.Copy(listOf(path("src/big.bin"), path("src/folder")), path("dst")))
        assertThat(job.status).isEqualTo(JobStatus.FAILED)
        assertThat(job.errors.single().reason).isEqualTo(JobErrorReason.NotEnoughSpace(needed = 1500, available = 1200))
        assertThat(tree("dst")).isEmpty()
        // A copy that fits goes through.
        val fits = runJob(OperationRequest.Copy(listOf(path("src/big.bin")), path("dst")))
        assertThat(fits.status).isEqualTo(JobStatus.COMPLETED)
    }

    @Test
    fun fileTooLargeForTheDestinationFailsBeforeWriting() {
        file("src/small.bin", "x".repeat(10))
        file("src/folder/big.bin", "y".repeat(100))
        dir("dst")
        val fat = object : FileSystem by LocalFileSystem(), FileSystemProvider {
            override val scheme = VfsPath.SCHEME_FILE
            override fun fileSystemFor(path: VfsPath): FileSystem = this
            override suspend fun maxFileSize(path: VfsPath): Long = 50
        }
        engine = OperationEngine(VfsRegistry(listOf(fat)), trash, scope)
        val job = runJob(OperationRequest.Copy(listOf(path("src/small.bin"), path("src/folder")), path("dst")))
        assertThat(job.status).isEqualTo(JobStatus.FAILED)
        assertThat(job.errors.single().path).isEqualTo(path("src/folder/big.bin"))
        assertThat(job.errors.single().reason).isEqualTo(JobErrorReason.FileTooLarge(size = 100, limit = 50))
        assertThat(tree("dst")).isEmpty()
    }

    @Test
    fun moveWithinFileSystemIsARename() {
        file("src/folder/b.txt", "B")
        dir("dst")
        val job = runJob(OperationRequest.Move(listOf(path("src/folder")), path("dst")))
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("dst")).containsExactly("folder/", "folder/b.txt=B")
        assertThat(File(root, "src/folder").exists()).isFalse()
    }

    @Test
    fun moveMergesIntoExistingFolder() {
        file("src/folder/new.txt", "N")
        file("dst/folder/old.txt", "O")
        val job = runJob(OperationRequest.Move(listOf(path("src/folder")), path("dst")))
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("dst")).containsExactly("folder/", "folder/new.txt=N", "folder/old.txt=O")
        assertThat(File(root, "src/folder").exists()).isFalse()
    }

    @Test
    fun copyMergesFoldersAndAsksForFileConflicts() = runBlocking<Unit> {
        file("src/folder/same.txt", "new")
        file("src/folder/other.txt", "other")
        file("dst/folder/same.txt", "old")
        val id = engine.enqueue(OperationRequest.Copy(listOf(path("src/folder")), path("dst")))
        val waiting = withTimeout(10_000) { engine.jobs.first { it.single().status == JobStatus.WAITING } }.single()
        assertThat(waiting.conflict!!.target).isEqualTo(path("dst/folder/same.txt"))
        engine.resolveConflict(id, ConflictAction.KEEP_BOTH, applyToAll = false)
        val job = awaitDone(id)
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("dst")).containsExactly("folder/", "folder/other.txt=other", "folder/same (1).txt=new", "folder/same.txt=old")
    }

    @Test
    fun overwriteReplacesContent() {
        file("src/a.txt", "new")
        file("dst/a.txt", "old")
        val job = runJob(OperationRequest.Copy(listOf(path("src/a.txt")), path("dst")), ConflictPolicy.OVERWRITE)
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("dst")).containsExactly("a.txt=new")
    }

    @Test
    fun skipLeavesTargetAndCountsSkipped() {
        file("src/a.txt", "new")
        file("dst/a.txt", "old")
        val job = runJob(OperationRequest.Copy(listOf(path("src/a.txt")), path("dst")), ConflictPolicy.SKIP)
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(job.skipped).isEqualTo(1)
        assertThat(tree("dst")).containsExactly("a.txt=old")
    }

    @Test
    fun applyToAllAnswersLaterConflicts() = runBlocking<Unit> {
        file("src/a.txt", "1")
        file("src/b.txt", "2")
        file("dst/a.txt", "x")
        file("dst/b.txt", "y")
        val id = engine.enqueue(OperationRequest.Copy(listOf(path("src/a.txt"), path("src/b.txt")), path("dst")))
        withTimeout(10_000) { engine.jobs.first { it.single().status == JobStatus.WAITING } }
        engine.resolveConflict(id, ConflictAction.OVERWRITE, applyToAll = true)
        val job = awaitDone(id)
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("dst")).containsExactly("a.txt=1", "b.txt=2")
    }

    @Test
    fun copyIntoSameFolderDuplicates() {
        file("dir/a.txt", "A")
        val job = runJob(OperationRequest.Copy(listOf(path("dir/a.txt")), path("dir")))
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("dir")).containsExactly("a (1).txt=A", "a.txt=A")
    }

    @Test
    fun folderCannotBeCopiedIntoItself() {
        file("dir/a.txt")
        val job = runJob(OperationRequest.Copy(listOf(path("dir")), path("dir")))
        assertThat(job.status).isEqualTo(JobStatus.FAILED)
        assertThat(job.errors).hasSize(1)
    }

    /**
     * Local storage that holds the copy of `big.bin` after its first chunk until [release]. Pausing a job right after
     * enqueueing it races the job, which may be done before the pause arrives.
     */
    private class HeldCopy(private val local: LocalFileSystem = LocalFileSystem()) : FileSystem by local, FileSystemProvider {
        private val held = CompletableDeferred<Unit>()
        private val gate = CountDownLatch(1)

        override val scheme = VfsPath.SCHEME_FILE
        override fun fileSystemFor(path: VfsPath): FileSystem = this

        override suspend fun openRead(path: VfsPath, offset: Long): InputStream {
            val input = local.openRead(path, offset)
            if (path.name != "big.bin") return input
            return object : FilterInputStream(input) {
                private var reads = 0

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (reads++ == 1) {
                        held.complete(Unit)
                        check(gate.await(10, TimeUnit.SECONDS)) { "The copy was never released" }
                    }
                    return super.read(b, off, len)
                }
            }
        }

        suspend fun awaitHeld() = withTimeout(10_000) { held.await() }
        fun release() = gate.countDown()
    }

    private fun holdCopy(): HeldCopy = HeldCopy().also { engine = OperationEngine(VfsRegistry(listOf(it)), trash, scope) }

    @Test
    fun cancelledCopyLeavesNoPartialFile() = runBlocking<Unit> {
        File(root, "big.bin").writeBytes(Random.nextBytes(8 * Operations.BUFFER_SIZE))
        dir("dst")
        val copy = holdCopy()
        val id = engine.enqueue(OperationRequest.Copy(listOf(path("big.bin")), path("dst")))
        copy.awaitHeld()
        engine.pause(id) // stops at the next chunk boundary
        copy.release()
        withTimeout(10_000) { engine.jobs.first { it.single().status == JobStatus.PAUSED } }
        engine.cancel(id)
        val job = awaitDone(id)
        assertThat(job.status).isEqualTo(JobStatus.CANCELLED)
        assertThat(File(root, "dst").list()).isEmpty()
    }

    @Test
    fun pausedJobResumesAndFinishes() = runBlocking<Unit> {
        val data = Random.nextBytes(4 * Operations.BUFFER_SIZE)
        File(root, "big.bin").writeBytes(data)
        dir("dst")
        val copy = holdCopy()
        val id = engine.enqueue(OperationRequest.Copy(listOf(path("big.bin")), path("dst")))
        copy.awaitHeld()
        engine.pause(id)
        copy.release()
        withTimeout(10_000) { engine.jobs.first { it.single().status == JobStatus.PAUSED } }
        engine.resume(id)
        val job = awaitDone(id)
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(File(root, "dst/big.bin").readBytes()).isEqualTo(data)
    }

    @Test
    fun pausedQueuedJobLetsOthersRun() = runBlocking<Unit> {
        File(root, "big.bin").writeBytes(Random.nextBytes(4 * Operations.BUFFER_SIZE))
        file("a.txt")
        file("b.txt")
        dir("dst")
        // A running job holds the file system, so the next ones are queued behind it.
        val copy = holdCopy()
        val blocker = engine.enqueue(OperationRequest.Copy(listOf(path("big.bin")), path("dst")))
        copy.awaitHeld()
        engine.pause(blocker)
        copy.release()
        withTimeout(10_000) { engine.jobs.first { it.single().status == JobStatus.PAUSED } }
        val first = engine.enqueue(OperationRequest.Copy(listOf(path("a.txt")), path("dst")))
        engine.pause(first)
        val second = engine.enqueue(OperationRequest.Copy(listOf(path("b.txt")), path("dst")))
        engine.resume(blocker)
        assertThat(awaitDone(blocker).status).isEqualTo(JobStatus.COMPLETED)
        assertThat(awaitDone(second).status).isEqualTo(JobStatus.COMPLETED)
        assertThat(engine.jobs.value.first { it.id == first }.status).isEqualTo(JobStatus.PAUSED)
        engine.resumeAll()
        assertThat(awaitDone(first).status).isEqualTo(JobStatus.COMPLETED)
        assertThat(File(root, "dst").list()!!.sorted()).containsExactly("a.txt", "b.txt", "big.bin").inOrder()
    }

    @Test
    fun largeFileCopiesByteExact() {
        val data = Random.nextBytes(3 * Operations.BUFFER_SIZE + 123)
        File(root, "big.bin").writeBytes(data)
        dir("dst")
        val job = runJob(OperationRequest.Copy(listOf(path("big.bin")), path("dst")))
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(File(root, "dst/big.bin").readBytes()).isEqualTo(data)
        assertThat(job.bytesDone).isEqualTo(data.size.toLong())
    }

    @Test
    fun deleteRemovesTrees() {
        file("dir/sub/a.txt")
        file("dir/b.txt")
        val job = runJob(OperationRequest.Delete(listOf(path("dir"))))
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(job.filesDone).isEqualTo(4)
        assertThat(File(root, "dir").exists()).isFalse()
    }

    @Test
    fun trashAndRestoreRoundTrip() {
        file("dir/a.txt", "A")
        file("dir/folder/b.txt", "B")
        val trashed = runJob(OperationRequest.Trash(listOf(path("dir/a.txt"), path("dir/folder"))))
        assertThat(trashed.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(File(root, "dir").list()).isEmpty()
        assertThat(trash.records).hasSize(2)
        assertThat(File(root, ".trash/.nomedia").exists()).isTrue()

        file("dir/a.txt", "newer") // the original name got reused meanwhile
        val restored = runJob(OperationRequest.Restore(trash.records.toList()))
        assertThat(restored.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(trash.records).isEmpty()
        assertThat(tree("dir")).containsExactly("a (1).txt=A", "a.txt=newer", "folder/", "folder/b.txt=B")
    }

    @Test
    fun purgeDeletesTrashedItems() {
        file("dir/a.txt", "A")
        runJob(OperationRequest.Trash(listOf(path("dir/a.txt"))))
        val purged = runJob(OperationRequest.PurgeTrash(trash.records.toList()))
        assertThat(purged.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(trash.records).isEmpty()
        assertThat(File(root, ".trash").list()!!.toList()).containsExactly(".nomedia")
    }

    @Test
    fun reportsChangedFolders() = runBlocking<Unit> {
        file("src/a.txt")
        dir("dst")
        val changes = mutableListOf<Set<VfsPath>>()
        val collector = scope.launch { engine.changes.collect { changes += it } }
        kotlinx.coroutines.delay(50)
        val id = engine.enqueue(OperationRequest.Move(listOf(path("src/a.txt")), path("dst")))
        awaitDone(id)
        kotlinx.coroutines.delay(50)
        collector.cancel()
        assertThat(changes.flatten()).containsAtLeast(path("src"), path("dst"))
    }

    @Test
    fun importsUnderGivenNamesAndResolvesConflicts() {
        file("shared/12345", "photo")
        file("shared/67890", "doc")
        file("dst/photo.jpg", "existing")
        val job = runJob(
            OperationRequest.Import(
                listOf(ImportItem(path("shared/12345"), "photo.jpg"), ImportItem(path("shared/67890"), "a/b.txt")),
                path("dst"),
            ),
            ConflictPolicy.KEEP_BOTH,
        )
        assertThat(job.status).isEqualTo(JobStatus.COMPLETED)
        assertThat(tree("dst")).containsExactly("photo.jpg=existing", "photo (1).jpg=photo", "a_b.txt=doc")
    }
}
