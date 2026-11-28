package net.lenni0451.fileexplorer.server

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.Capability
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
import java.nio.file.Files

class ServerContainmentTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun directoryLinksCannotBeReadWrittenMovedOrDeleted(): Unit = runBlocking {
        val shared = tmp.newFolder("shared")
        val outside = tmp.newFolder("outside")
        val secret = File(outside, "secret.txt").apply { writeText("keep") }
        Files.createSymbolicLink(File(shared, "link").toPath(), outside.toPath())
        val ordinary = File(shared, "ordinary.txt").apply { writeText("ordinary") }
        var removed = false
        val access = access(shared, remover = { removed = true })
        val fs = access.fileSystem
        val link = access.root.child("link")

        assertThat(fs.list(access.root).map { it.name }).containsExactly("ordinary.txt")
        denied { fs.stat(link) }
        denied { fs.list(link) }
        denied { fs.openRead(link.child("secret.txt")).close() }
        denied { fs.openWrite(link.child("secret.txt")).use { it.write("bad".toByteArray()) } }
        denied { fs.createFile(link.child("new.txt")) }
        denied { fs.createDirectory(link.child("new")) }
        denied { fs.rename(link.child("secret.txt"), "renamed.txt") }
        denied { fs.move(access.root.child("ordinary.txt"), link.child("moved.txt")) }
        denied { fs.delete(link.child("secret.txt")) }
        denied { access.remove(link.child("secret.txt")) }

        assertThat(removed).isFalse()
        assertThat(secret.readText()).isEqualTo("keep")
        assertThat(ordinary.readText()).isEqualTo("ordinary")
        assertThat(outside.list()).asList().containsExactly("secret.txt")
    }

    @Test
    fun fileAndDanglingLinksStayHiddenEvenWhenHiddenFilesAreShown(): Unit = runBlocking {
        val shared = tmp.newFolder("shared")
        val secret = tmp.newFile("secret.txt").apply { writeText("keep") }
        Files.createSymbolicLink(File(shared, "alias.txt").toPath(), secret.toPath())
        Files.createSymbolicLink(File(shared, "broken").toPath(), File(tmp.root, "missing").toPath())
        val access = access(shared)

        assertThat(access.fileSystem.list(access.root)).isEmpty()
        denied { access.fileSystem.openRead(access.root.child("alias.txt")).close() }
        denied { access.fileSystem.stat(access.root.child("broken")) }
    }

    @Test
    fun removalRejectsNestedLinksBeforeCallingCustomRemover(): Unit = runBlocking {
        val shared = tmp.newFolder("shared")
        val folder = File(shared, "folder").apply { mkdir() }
        val outside = tmp.newFolder("outside")
        Files.createSymbolicLink(File(folder, "link").toPath(), outside.toPath())
        var called = false
        val access = access(shared, remover = { called = true })

        denied { access.remove(access.root.child("folder")) }
        denied { access.fileSystem.delete(access.root.child("folder")) }

        assertThat(called).isFalse()
        assertThat(folder.exists()).isTrue()
    }

    @Test
    fun listingFallbackDetectsLinksWhenStatFollowsThem(): Unit = runBlocking {
        val shared = tmp.newFolder("shared")
        val outside = tmp.newFolder("outside")
        File(outside, "secret.txt").writeText("keep")
        Files.createSymbolicLink(File(shared, "link").toPath(), outside.toPath())
        val local = LocalFileSystem()
        val following = object : FileSystem by local, FileSystemProvider {
            override val scheme = VfsPath.SCHEME_FILE
            override val capabilities = local.capabilities - Capability.SYMLINK_STAT
            override fun fileSystemFor(path: VfsPath): FileSystem = this
            override suspend fun stat(path: VfsPath): FileEntry? = local.stat(path)?.copy(isSymlink = false)
        }
        val access = access(shared, provider = following)

        denied { access.fileSystem.openRead(access.root.child("link").child("secret.txt")).close() }
        access.fileSystem.createFile(access.root.child("new.txt"))
        assertThat(File(shared, "new.txt").exists()).isTrue()
    }

    @Test
    fun explicitRootAliasAndOrdinaryChildrenWorkButOutsidePathsDoNot(): Unit = runBlocking {
        val shared = tmp.newFolder("shared")
        File(shared, "ok.txt").writeText("ok")
        val alias = File(tmp.root, "chosen-root")
        Files.createSymbolicLink(alias.toPath(), shared.toPath())
        val access = access(alias)

        assertThat(access.fileSystem.openRead(access.root.child("ok.txt")).use { it.readBytes().decodeToString() }).isEqualTo("ok")
        access.fileSystem.openWrite(access.root.child("new.txt")).use { it.write("new".toByteArray()) }
        assertThat(File(shared, "new.txt").readText()).isEqualTo("new")
        denied { access.fileSystem.stat(VfsPath.local(tmp.root.absolutePath)) }
        denied { access.fileSystem.delete(access.root) }
    }

    private fun access(
        root: File,
        provider: FileSystemProvider = LocalFileSystem(),
        remover: (suspend (VfsPath) -> Unit)? = null,
    ) = ServerAccess(VfsRegistry(listOf(provider)), VfsPath.local(root.absolutePath), false, true, null, remover)

    private suspend fun denied(block: suspend () -> Unit) {
        assertThat(runCatching { block() }.exceptionOrNull()).isInstanceOf(VfsException.AccessDenied::class.java)
    }
}
