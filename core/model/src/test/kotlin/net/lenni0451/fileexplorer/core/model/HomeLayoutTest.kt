package net.lenni0451.fileexplorer.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HomeLayoutTest {
    @Test
    fun defaultsShowEverythingButTheSystemRoot() {
        val layout = HomeLayout()
        assertThat(layout.orderedSections).isEqualTo(HomeSection.entries)
        assertThat(layout.isVisible(HomeKeys.ROOT)).isFalse()
        assertThat(layout.isVisible(HomeKeys.TRASH)).isTrue()
    }

    @Test
    fun entriesFollowTheStoredOrderAndNewOnesComeLast() {
        val layout = HomeLayout(entryOrder = mapOf(HomeSection.BOOKMARKS to listOf("c", "a")))
        assertThat(layout.order(HomeSection.BOOKMARKS, listOf("a", "b", "c", "d")) { it })
            .containsExactly("c", "a", "b", "d").inOrder()
        // Other sections keep their natural order.
        assertThat(layout.order(HomeSection.FOLDERS, listOf("x", "y")) { it }).containsExactly("x", "y").inOrder()
    }

    @Test
    fun sectionsMissingFromTheStoredOrderAreAppended() {
        val layout = HomeLayout(sections = listOf(HomeSection.NETWORK, HomeSection.STORAGE))
        assertThat(layout.orderedSections).containsExactly(
            HomeSection.NETWORK, HomeSection.STORAGE, HomeSection.FOLDERS, HomeSection.LIBRARY, HomeSection.BOOKMARKS,
        ).inOrder()
    }
}
