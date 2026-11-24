package net.lenni0451.fileexplorer.vfs

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class VfsPathTest {
    @Test
    fun localRoundTrip() {
        val p = VfsPath.local("/storage/emulated/0/Download/")
        assertThat(p.toString()).isEqualTo("file:///storage/emulated/0/Download")
        assertThat(VfsPath.parse(p.toString())).isEqualTo(p)
        assertThat(p.name).isEqualTo("Download")
        assertThat(p.path).isEqualTo("/storage/emulated/0/Download")
    }

    @Test
    fun remoteRoundTripWithSpecialCharacters() {
        val p = VfsPath.of("smb", "42", "/share/my folder/a#b?c%d")
        val parsed = VfsPath.parse(p.toString())
        assertThat(parsed).isEqualTo(p)
        assertThat(parsed.authority).isEqualTo("42")
        assertThat(parsed.name).isEqualTo("a#b?c%d")
    }

    @Test
    fun rootAndParent() {
        val root = VfsPath.parse("sftp://7")
        assertThat(root.isRoot).isTrue()
        assertThat(root.parent).isNull()
        assertThat(root.path).isEqualTo("/")
        val child = root.child("home").child("me")
        assertThat(child.parent).isEqualTo(root.child("home"))
        assertThat(child.lineage().map { it.path }).containsExactly("/", "/home", "/home/me").inOrder()
    }

    @Test
    fun ancestry() {
        val a = VfsPath.local("/a/b")
        assertThat(a.isAncestorOrSelf(VfsPath.local("/a/b/c"))).isTrue()
        assertThat(a.isAncestorOrSelf(a)).isTrue()
        assertThat(a.isAncestorOrSelf(VfsPath.local("/a/bc"))).isFalse()
        assertThat(a.isAncestorOrSelf(VfsPath.of("smb", "", "/a/b/c"))).isFalse()
    }

    @Test
    fun extensions() {
        assertThat(VfsPath.local("/x/Photo.JPG").extension).isEqualTo("jpg")
        assertThat(VfsPath.local("/x/.bashrc").extension).isEqualTo("")
        assertThat(VfsPath.local("/x/archive.tar.gz").extension).isEqualTo("gz")
        assertThat(VfsPath.local("/x/noext").extension).isEqualTo("")
        assertThat(VfsPath.local("/x/trailing.").extension).isEqualTo("")
    }

    @Test
    fun invalidNamesRejected() {
        val p = VfsPath.local("/a")
        assertThrows(IllegalArgumentException::class.java) { p.child("..") }
        assertThrows(IllegalArgumentException::class.java) { p.child("a/b") }
        assertThrows(IllegalArgumentException::class.java) { p.child("") }
        assertThrows(IllegalArgumentException::class.java) { VfsPath.parse("no-scheme") }
    }
}
