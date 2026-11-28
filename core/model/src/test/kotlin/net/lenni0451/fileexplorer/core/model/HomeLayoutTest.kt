package net.lenni0451.fileexplorer.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HomeLayoutTest {
    private val available = mapOf(
        HomeSection.STORAGE to listOf(HomeKeys.ROOT, "vol:a"),
        HomeSection.FOLDERS to listOf("folder:Download", HomeKeys.TRASH),
        HomeSection.NETWORK to listOf(HomeKeys.SERVER, "conn:1", HomeKeys.ADD_CONNECTION),
        HomeSection.BOOKMARKS to listOf("bm:x"),
    )

    private fun HomeLayout.shown() = resolve(available).associate { it.category.id to it.items }

    @Test
    fun defaultsShowEverythingInItsSectionButTheSystemRoot() {
        val shown = HomeLayout().shown()
        assertThat(shown["storage"]).containsExactly("vol:a")
        assertThat(shown["folders"]).containsExactly("folder:Download", HomeKeys.TRASH).inOrder()
        assertThat(shown["library"]).isEmpty()
        assertThat(shown["bookmarks"]).containsExactly("bm:x")
    }

    @Test
    fun newEntriesGoBeforeTheAddButton() {
        val layout = HomeLayout().materialize(available)
        val more = available + (HomeSection.NETWORK to listOf(HomeKeys.SERVER, "conn:1", "conn:2", HomeKeys.ADD_CONNECTION))
        assertThat(layout.resolve(more).first { it.category.id == "network" }.items)
            .containsExactly(HomeKeys.SERVER, "conn:1", "conn:2", HomeKeys.ADD_CONNECTION).inOrder()
    }

    @Test
    fun entriesMoveBetweenCategoriesAndStayThere() {
        val layout = HomeLayout().materialize(available)
            .arrange(listOf("storage" to listOf("bm:x", "vol:a"), "bookmarks" to emptyList()))
        val shown = layout.shown()
        assertThat(shown["storage"]).containsExactly("bm:x", "vol:a").inOrder()
        assertThat(shown["bookmarks"]).isEmpty()
        // Categories missing from the new order keep their place behind it.
        assertThat(layout.categories.map { it.id }).containsExactly("storage", "bookmarks", "folders", "library", "network").inOrder()
    }

    @Test
    fun entriesThatAreAwayKeepTheirPlace() {
        val layout = HomeLayout().materialize(available)
        val unplugged = available + (HomeSection.STORAGE to listOf(HomeKeys.ROOT))
        val edited = layout.materialize(unplugged).arrange(listOf("storage" to listOf("bm:x")))
        assertThat(edited.categories.first { it.id == "storage" }.items).containsExactly("bm:x", "vol:a").inOrder()
        assertThat(edited.shown()["storage"]).containsExactly("bm:x", "vol:a").inOrder()
    }

    @Test
    fun removedEntriesCanBeAddedBackAnywhere() {
        val layout = HomeLayout().materialize(available).remove(HomeKeys.TRASH)
        assertThat(layout.shown()["folders"]).containsExactly("folder:Download")
        val back = layout.add(HomeKeys.TRASH, "storage")
        assertThat(back.shown()["storage"]).containsExactly("vol:a", HomeKeys.TRASH).inOrder()
        assertThat(back.removed).doesNotContain(HomeKeys.TRASH)
    }

    @Test
    fun deletingACategoryTakesItsEntriesOff() {
        val layout = HomeLayout().materialize(available).deleteCategory("folders")
        assertThat(layout.removed).containsAtLeast("folder:Download", HomeKeys.TRASH)
        assertThat(layout.shown().values.flatten()).doesNotContain(HomeKeys.TRASH)
    }

    @Test
    fun newEntriesOfADeletedSectionGoToTheLastCategory() {
        val layout = HomeLayout().materialize(available).deleteCategory("bookmarks").addCategory("c1", "Mine")
        val more = available + (HomeSection.BOOKMARKS to listOf("bm:x", "bm:y"))
        assertThat(layout.resolve(more).last().items).containsExactly("bm:y")
    }

    @Test
    fun goneEntriesAreForgotten() {
        val layout = HomeLayout().materialize(available).remove("conn:1")
        val without = available + (HomeSection.NETWORK to listOf(HomeKeys.SERVER, HomeKeys.ADD_CONNECTION))
        val pruned = layout.materialize(without, gone = HomeKeys::isDeletable)
        assertThat(pruned.removed).doesNotContain("conn:1")
    }

    @Test
    fun categoriesMoveAndRename() {
        val layout = HomeLayout().moveCategory("bookmarks", 0).renameCategory("bookmarks", "Favourites")
        assertThat(layout.categories.first().id).isEqualTo("bookmarks")
        assertThat(layout.categories.first().title).isEqualTo("Favourites")
    }
}
