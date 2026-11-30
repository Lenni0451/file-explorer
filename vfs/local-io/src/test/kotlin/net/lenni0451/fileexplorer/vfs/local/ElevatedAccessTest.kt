package net.lenni0451.fileexplorer.vfs.local

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream

class ElevatedAccessTest {
    /** Remembers what was asked; knows a single file "a.txt" in every folder. */
    private class FakeElevated : ElevatedFiles {
        val calls = mutableListOf<String>()
        private val file = ElevatedEntry("a.txt", false, 3, 1000, false, true, null)
        override fun list(path: String) = listOf(file).also { calls += "list $path" }
        override fun stat(path: String) = file.takeIf { path.endsWith("/a.txt") }.also { calls += "stat $path" }
        override fun readLink(path: String) = "/elsewhere".also { calls += "readlink $path" }
        override fun openRead(path: String, offset: Long): InputStream = ByteArrayInputStream("abc".toByteArray()).also { calls += "read $path" }
        override fun openWrite(path: String, append: Boolean): OutputStream = OutputStream.nullOutputStream().also { calls += "write $path" }
        override fun createDirectory(path: String) { calls += "mkdir $path" }
        override fun createFile(path: String) { calls += "create $path" }
        override fun delete(path: String) { calls += "delete $path" }
        override fun rename(from: String, to: String) { calls += "rename $from -> $to" }
        override fun usableSpace(path: String) = 42L
    }

    private val data = VfsPath.local("/storage/emulated/0/Android/data/com.example")

    @Test
    fun restrictedFoldersAreRecognized() {
        assertThat(isRestrictedByAndroid("/storage/emulated/0/Android/data")).isTrue()
        assertThat(isRestrictedByAndroid("/storage/emulated/10/Android/obb/com.game/main.obb")).isTrue()
        assertThat(isRestrictedByAndroid("/storage/7180-AB37/Android/data/x")).isTrue()
        assertThat(isRestrictedByAndroid("/mnt/media_rw/7180-AB37/Android/data")).isTrue()
        assertThat(isRestrictedByAndroid("/storage/emulated/0/Android/media")).isFalse()
        assertThat(isRestrictedByAndroid("/storage/emulated/0/Android")).isFalse()
        assertThat(isRestrictedByAndroid("/storage/emulated/0/Download/Android/data")).isFalse()
        assertThat(isRestrictedByAndroid("/data/data")).isFalse()
    }

    @Test
    fun restrictedFoldersGoThroughElevatedAccess() = runBlocking {
        val fake = FakeElevated()
        val fs = LocalFileSystem { fake }
        val entries = fs.list(data)
        assertThat(entries.single().path).isEqualTo(data.child("a.txt"))
        assertThat(entries.single().size).isEqualTo(3)
        assertThat(fs.stat(data.child("a.txt"))?.size).isEqualTo(3)
        assertThat(fs.openRead(data.child("a.txt"), 0).readBytes().decodeToString()).isEqualTo("abc")
        fs.rename(data.child("a.txt"), "b.txt")
        fs.move(VfsPath.local("/storage/emulated/0/Download/x"), data.child("x"))
        fs.delete(data.child("b.txt"))
        assertThat(fake.calls).containsAtLeast(
            "list ${data.path}",
            "rename ${data.path}/a.txt -> ${data.path}/b.txt",
            "rename /storage/emulated/0/Download/x -> ${data.path}/x",
            "delete ${data.path}/b.txt",
        ).inOrder()
    }

    @Test
    fun linkTargetsAreReadAsWritten() = runBlocking {
        val folder = java.nio.file.Files.createTempDirectory("links")
        val link = java.nio.file.Files.createSymbolicLink(folder.resolve("link"), java.nio.file.Path.of("../missing"))
        val fs = LocalFileSystem(ElevatedAccess.NONE)
        assertThat(fs.linkTarget(VfsPath.local(link.toString()))).isEqualTo("../missing")
        assertThat(fs.linkTarget(VfsPath.local(folder.toString()))).isNull()
        java.nio.file.Files.delete(link)
        java.nio.file.Files.delete(folder)
        // Restricted folders are asked with more rights.
        assertThat(LocalFileSystem { FakeElevated() }.linkTarget(data.child("link"))).isEqualTo("/elsewhere")
    }

    @Test
    fun filesInAFolderTheAppCannotLookIntoAreChangedWithElevatedAccess() = runBlocking {
        val folder = java.nio.file.Files.createTempDirectory("hidden").toFile()
        val file = java.io.File(folder, "a.txt").apply { writeText("abc") }
        try {
            // As root this takes nothing away, and there is nothing to test.
            org.junit.Assume.assumeTrue(folder.setReadable(false, false) && folder.setExecutable(false, false) && !folder.canRead())
            val fake = FakeElevated()
            val fs = LocalFileSystem { fake }
            val path = VfsPath.local(file.path)
            fs.rename(path, "b.txt")
            fs.move(path, path.sibling("c.txt"))
            fs.delete(path)
            assertThat(fake.calls).containsExactly(
                "rename ${file.path} -> ${folder.path}/b.txt",
                "rename ${file.path} -> ${folder.path}/c.txt",
                "delete ${file.path}",
            ).inOrder()
        } finally {
            folder.setReadable(true)
            folder.setExecutable(true)
            folder.deleteRecursively()
        }
    }

    @Test
    fun foldersInAFolderTheAppCannotLookIntoAreListedWithElevatedAccess() = runBlocking {
        val folder = java.nio.file.Files.createTempDirectory("hidden").toFile()
        val sub = java.io.File(folder, "sub").apply { mkdir() }
        try {
            org.junit.Assume.assumeTrue(folder.setReadable(false, false) && folder.setExecutable(false, false) && !folder.canRead())
            val fake = FakeElevated()
            val fs = LocalFileSystem { fake }
            val path = VfsPath.local(sub.path)
            // The app can't even tell that the folder exists: that must not read as "not found".
            assertThat(fs.list(path).single().path).isEqualTo(path.child("a.txt"))
            assertThat(fs.scan(path).single().path).isEqualTo(path.child("a.txt"))
            assertThat(fake.calls).containsExactly("list ${sub.path}", "list ${sub.path}").inOrder()
        } finally {
            folder.setReadable(true)
            folder.setExecutable(true)
            folder.deleteRecursively()
        }
    }

    @Test
    fun withoutElevatedAccessRestrictedFoldersStayLocal() = runBlocking {
        val fs = LocalFileSystem(ElevatedAccess.NONE)
        // On the build machine the path doesn't exist and the hidden route doesn't work: Android's refusal, as on a
        // phone without Shizuku or root, not "not found".
        val result = runCatching { fs.list(data) }
        assertThat(result.exceptionOrNull()).isInstanceOf(VfsException.AccessDenied::class.java)
    }
}
