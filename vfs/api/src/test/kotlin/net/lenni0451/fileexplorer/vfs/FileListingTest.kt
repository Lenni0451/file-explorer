package net.lenni0451.fileexplorer.vfs

import com.google.common.truth.Truth.assertThat
import net.lenni0451.fileexplorer.core.model.SortBy
import net.lenni0451.fileexplorer.core.model.ViewOptions
import org.junit.Test

class FileListingTest {
    private val dir = VfsPath.local("/d")
    private fun file(name: String, size: Long = 0, modified: Long = 0) =
        FileEntry(dir.child(name), isDirectory = false, size = size, lastModified = modified)
    private fun folder(name: String, children: Int = 0) =
        FileEntry(dir.child(name), isDirectory = true, childCount = children)

    private val entries = listOf(
        file("b10.txt", size = 5, modified = 3),
        file("b2.txt", size = 50, modified = 1),
        file(".hidden", size = 1, modified = 9),
        folder("Zeta", children = 1),
        folder("alpha", children = 9),
        file("A.mp3", size = 20, modified = 2),
    )

    private fun names(options: ViewOptions) = FileListing.apply(entries, options).map { it.name }

    @Test
    fun defaultHidesHiddenSortsNaturallyFoldersFirst() {
        assertThat(names(ViewOptions())).containsExactly("alpha", "Zeta", "A.mp3", "b2.txt", "b10.txt").inOrder()
    }

    @Test
    fun showHidden() {
        assertThat(names(ViewOptions(showHidden = true))).contains(".hidden")
    }

    @Test
    fun descendingKeepsFoldersFirst() {
        assertThat(names(ViewOptions(ascending = false)))
            .containsExactly("Zeta", "alpha", "b10.txt", "b2.txt", "A.mp3").inOrder()
    }

    @Test
    fun foldersMixedWhenDisabled() {
        assertThat(names(ViewOptions(foldersFirst = false)))
            .containsExactly("A.mp3", "alpha", "b2.txt", "b10.txt", "Zeta").inOrder()
    }

    @Test
    fun sortBySizeUsesChildCountForFolders() {
        assertThat(names(ViewOptions(sortBy = SortBy.SIZE)))
            .containsExactly("Zeta", "alpha", "b10.txt", "A.mp3", "b2.txt").inOrder()
    }

    @Test
    fun sortByDate() {
        assertThat(names(ViewOptions(sortBy = SortBy.DATE, foldersFirst = false)).first()).isAnyOf("Zeta", "alpha")
        assertThat(names(ViewOptions(sortBy = SortBy.DATE)).takeLast(3)).containsExactly("b2.txt", "A.mp3", "b10.txt").inOrder()
    }

    @Test
    fun sortByType() {
        assertThat(names(ViewOptions(sortBy = SortBy.TYPE)).takeLast(3)).containsExactly("A.mp3", "b2.txt", "b10.txt").inOrder()
    }

    @Test
    fun naturalOrder() {
        val sorted = listOf("img10", "img2", "IMG1", "img02b", "img").sortedWith(NaturalOrder)
        assertThat(sorted).containsExactly("img", "IMG1", "img2", "img02b", "img10").inOrder()
    }

    @Test
    fun fileKinds() {
        assertThat(file("x.JPG").kind).isEqualTo(FileKind.IMAGE)
        assertThat(file("x.mkv").kind).isEqualTo(FileKind.VIDEO)
        assertThat(file("x.apk").kind).isEqualTo(FileKind.APK)
        assertThat(file("x.7z").kind).isEqualTo(FileKind.ARCHIVE)
        assertThat(file("x.kt").kind).isEqualTo(FileKind.CODE)
        assertThat(file("x.txt").kind).isEqualTo(FileKind.TEXT)
        assertThat(file("x.unknownext").kind).isEqualTo(FileKind.OTHER)
        assertThat(folder("x").kind).isEqualTo(FileKind.FOLDER)
    }
}
