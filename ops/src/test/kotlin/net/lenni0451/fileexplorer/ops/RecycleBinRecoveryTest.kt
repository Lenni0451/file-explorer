package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.FileEntry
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
import java.io.IOException

class RecycleBinRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val local = LocalFileSystem()
    private fun path(file: File) = VfsPath.local(file.absolutePath)
    private fun registry(fs: FileSystem = local): VfsRegistry = VfsRegistry(listOf(object : FileSystemProvider {
        override val scheme = VfsPath.SCHEME_FILE
        override fun fileSystemFor(path: VfsPath) = fs
    }))

    @Test
    fun metadataFailureBeforeMovingLeavesTheOriginalUntouched(): Unit = runBlocking {
        val source = tmp.newFile("original").apply { writeText("keep") }
        val store = FakeTrash(path(File(tmp.root, "trash")))
        val broken = object : TrashStore by store {
            override suspend fun add(record: TrashRecord) { throw IOException("database unavailable") }
        }
        assertThat(runCatching { RecycleBin.moveToTrash(registry(), broken, path(source)) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(source.readText()).isEqualTo("keep")
        assertThat(store.records).isEmpty()
    }

    @Test
    fun cancellationAfterMovingStillFinalizesMetadata(): Unit = runBlocking {
        val source = tmp.newFile("original").apply { writeText("keep") }
        val store = FakeTrash(path(File(tmp.root, "trash")))
        val task = async {
            val job = currentCoroutineContext()[Job]!!
            val fs = object : FileSystem by local {
                override suspend fun move(source: VfsPath, target: VfsPath) {
                    assertThat(store.records.single().pending).isTrue()
                    local.move(source, target)
                    job.cancel()
                }
            }
            RecycleBin.moveToTrash(registry(fs), store, path(source))
        }
        runCatching { task.await() }
        val record = store.records.single()
        assertThat(record.pending).isFalse()
        assertThat(File(record.trashPath.path).readText()).isEqualTo("keep")
        assertThat(source.exists()).isFalse()
    }

    @Test
    fun cancelledFolderSizingAlreadyHasARestorableRecord(): Unit = runBlocking {
        val folder = tmp.newFolder("folder")
        File(folder, "keep").writeText("keep")
        val store = FakeTrash(path(File(tmp.root, "trash")))
        val fs = object : FileSystem by local {
            override suspend fun list(dir: VfsPath): List<FileEntry> {
                assertThat(store.records.single().pending).isFalse()
                throw CancellationException("cancel sizing")
            }
        }
        assertThat(runCatching { RecycleBin.moveToTrash(registry(fs), store, path(folder)) }.exceptionOrNull())
            .isInstanceOf(CancellationException::class.java)
        val record = store.records.single()
        assertThat(File(record.trashPath.path, "keep").readText()).isEqualTo("keep")
    }

    @Test
    fun failedFinalizationIsRecoverableAfterRestart(): Unit = runBlocking {
        val source = tmp.newFile("original").apply { writeText("keep") }
        val store = FakeTrash(path(File(tmp.root, "trash")))
        val broken = object : TrashStore by store {
            override suspend fun add(record: TrashRecord) {
                if (!record.pending) throw IOException("database full")
                store.add(record)
            }
        }
        assertThat(runCatching { RecycleBin.moveToTrash(registry(), broken, path(source)) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
        val intent = store.records.single()
        assertThat(intent.pending).isTrue()
        assertThat(File(intent.trashPath.path).readText()).isEqualTo("keep")
        RecycleBin.recoverPending(registry(), store)
        assertThat(store.records.single()).isEqualTo(intent.copy(pending = false))
    }

    @Test
    fun moveFailureAndLostResponseAreReconciled(): Unit = runBlocking {
        for (moved in listOf(false, true)) {
            val folder = tmp.newFolder()
            val source = File(folder, "original").apply { writeText("keep") }
            val store = FakeTrash(path(File(folder, "trash")))
            val fs = object : FileSystem by local {
                override suspend fun move(source: VfsPath, target: VfsPath) {
                    if (moved) local.move(source, target)
                    throw VfsException.Io("connection lost")
                }
            }
            assertThat(runCatching { RecycleBin.moveToTrash(registry(fs), store, path(source)) }.exceptionOrNull()).isInstanceOf(VfsException.Io::class.java)
            if (moved) {
                assertThat(store.records.single().pending).isFalse()
                assertThat(File(store.records.single().trashPath.path).readText()).isEqualTo("keep")
            } else {
                assertThat(store.records).isEmpty()
                assertThat(source.readText()).isEqualTo("keep")
            }
        }
    }

    @Test
    fun recoveryRetainsUnavailableIntentsAndRemovesOnlyUnperformedMoves(): Unit = runBlocking {
        val source = tmp.newFile("original").apply { writeText("keep") }
        val store = FakeTrash(path(File(tmp.root, "trash")))
        val intent = TrashRecord("id", path(source), path(File(tmp.root, "trash/id")), false, 4, 1, pending = true)
        store.add(intent)
        RecycleBin.recoverPending(registry(), store, available = { false })
        assertThat(store.records).containsExactly(intent)
        RecycleBin.recoverPending(registry(), store)
        assertThat(store.records).isEmpty()
        assertThat(source.readText()).isEqualTo("keep")
    }

    @Test
    fun sizeUpdateCannotResurrectARestoredRecord(): Unit = runBlocking {
        val folder = tmp.newFolder("folder")
        File(folder, "keep").writeText("keep")
        val store = FakeTrash(path(File(tmp.root, "trash")))
        val fs = object : FileSystem by local {
            override suspend fun list(dir: VfsPath): List<FileEntry> {
                val entries = local.list(dir)
                store.remove(listOf(store.records.single().id))
                return entries
            }
        }
        RecycleBin.moveToTrash(registry(fs), store, path(folder))
        assertThat(store.records).isEmpty()
    }
}
