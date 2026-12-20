package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BatchRenameTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir = VfsPath.local("/d")
    private fun paths(vararg names: String) = names.map { dir.child(it) }

    private fun names(rule: RenameRule, vararg names: String, existing: Set<String>? = null) =
        BatchRename.preview(paths(*names), rule) { existing }.getOrThrow().map { it.newName }

    private fun problems(rule: RenameRule, vararg names: String, existing: Set<String>? = null) =
        BatchRename.preview(paths(*names), rule) { existing }.getOrThrow().map { it.problem }

    @Test
    fun plainTextIgnoresCaseAndKeepsExtension() {
        assertThat(names(RenameRule("img", "Photo"), "IMG_1.jpg", "img_2.JPG", "other.img")).containsExactly("Photo_1.jpg", "Photo_2.JPG", "other.img").inOrder()
        assertThat(names(RenameRule("img", "x", matchCase = true), "IMG_1.jpg", "img_2.jpg")).containsExactly("IMG_1.jpg", "x_2.jpg").inOrder()
    }

    @Test
    fun plainTextIsNotARegex() {
        assertThat(names(RenameRule(".", "_"), "a.b.txt")).containsExactly("a_b.txt")
        assertThat(names(RenameRule("a", "$1"), "a.txt")).containsExactly("$1.txt")
    }

    @Test
    fun regexWithGroups() {
        val rule = RenameRule("""(\d{4})-(\d{2})-(\d{2})""", "$3.$2.$1", regex = true)
        assertThat(names(rule, "2024-05-17 trip.mp4")).containsExactly("17.05.2024 trip.mp4")
        assertThat(names(RenameRule("^(.*)$", "$1 (old)", regex = true, includeExtension = true), "a.txt")).containsExactly("a.txt (old)")
    }

    @Test
    fun counterIsPadded() {
        val all = (1..12).map { "f$it.jpg" }.toTypedArray()
        val renamed = names(RenameRule("", "Holiday {n}"), *all)
        assertThat(renamed.first()).isEqualTo("Holiday 01.jpg")
        assertThat(renamed.last()).isEqualTo("Holiday 12.jpg")
    }

    @Test
    fun badPatternsFail() {
        assertThat(BatchRename.preview(paths("a"), RenameRule("(", "", regex = true)) { null }.isFailure).isTrue()
        assertThat(BatchRename.preview(paths("a"), RenameRule("(a)", "$2", regex = true)) { null }.isFailure).isTrue()
    }

    @Test
    fun problemsAreFound() {
        assertThat(problems(RenameRule("", "same"), "a.txt", "b.txt")).containsExactly(RenameProblem.DUPLICATE, RenameProblem.DUPLICATE)
        assertThat(problems(RenameRule("a", "/"), "a.txt")).containsExactly(RenameProblem.INVALID)
        assertThat(problems(RenameRule("a", "c"), "a.txt", existing = setOf("a.txt", "C.TXT"))).containsExactly(RenameProblem.EXISTS)
        // Taking a name another selected item gives up is fine.
        assertThat(problems(RenameRule("b$", "", regex = true), "ab", "abb", existing = setOf("ab", "abb"))).containsExactly(null, null).inOrder()
        // ...unless that item can't be renamed itself.
        assertThat(problems(RenameRule("b$", "", regex = true), "ab", "abb", existing = setOf("a", "ab", "abb")))
            .containsExactly(RenameProblem.EXISTS, RenameProblem.DUPLICATE).inOrder()
    }

    @Test
    fun unchangedItemsBlockOthersAndBlockedItemsCascade() {
        // "ab" can't become "a" (which stays), so "abb" can't take the name "ab" keeps either.
        assertThat(problems(RenameRule("b$", "", regex = true), "a", "ab", "abb"))
            .containsExactly(null, RenameProblem.DUPLICATE, RenameProblem.DUPLICATE).inOrder()
    }

    @Test
    fun swapsAndCaseChangesOnDisk() = runBlocking {
        val root = tmp.newFolder("r")
        File(root, "one.txt").writeText("1")
        File(root, "two.txt").writeText("2")
        File(root, "Three.txt").writeText("3")
        val base = VfsPath.local(root.absolutePath)
        val registry = VfsRegistry(listOf(LocalFileSystem()))
        val previews = listOf(
            RenamePreview(base.child("one.txt"), "two.txt"),
            RenamePreview(base.child("two.txt"), "one.txt"),
            RenamePreview(base.child("Three.txt"), "three.txt"),
        )
        assertThat(BatchRename.apply(registry, previews)).isEmpty()
        assertThat(File(root, "two.txt").readText()).isEqualTo("1")
        assertThat(File(root, "one.txt").readText()).isEqualTo("2")
        assertThat(root.list()!!.sorted()).containsExactly("one.txt", "three.txt", "two.txt").inOrder()
    }

    @Test
    fun numberedNamePutsTheNumberAtTheEndUnlessPlaced() {
        assertThat(names(RenameRule.numbered("Trip "), "a.jpg", "b.png")).containsExactly("Trip 1.jpg", "Trip 2.png").inOrder()
        assertThat(names(RenameRule.numbered("{n} - $1"), "a.jpg", "b.png")).containsExactly("1 - $1.jpg", "2 - $1.png").inOrder()
    }
}
