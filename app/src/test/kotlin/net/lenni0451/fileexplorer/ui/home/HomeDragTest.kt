package net.lenni0451.fileexplorer.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.google.common.truth.Truth.assertThat
import net.lenni0451.fileexplorer.core.model.HomeCategory
import org.junit.Test

class HomeDragTest {
    // Two categories of tiles, 100 wide: "other" holds a and b, "network" holds c.
    private val rows = listOf(header("other"), entry("a"), entry("b"), header("network"), entry("c"))
    private val placed = listOf(
        PlacedRow(HEADER + "other", Rect(0f, 0f, 300f, 30f)),
        PlacedRow("a", Rect(0f, 40f, 100f, 140f)),
        PlacedRow("b", Rect(100f, 40f, 200f, 140f)),
        PlacedRow(HEADER + "network", Rect(0f, 150f, 300f, 180f)),
        PlacedRow("c", Rect(0f, 190f, 100f, 290f)),
    )

    @Test
    fun anEntryUnderTheFingerIsTheTarget() {
        val target = dropTarget(rows, placed, "b", Offset(50f, 90f))
        assertThat(target).isEqualTo(DropTarget(key = "a"))
        assertThat(rows.dropped("b", target!!)!!.keys()).containsExactly("other", "b", "a", "network", "c").inOrder()
    }

    @Test
    fun titlesAndTheDraggedEntryItselfMoveNothing() {
        assertThat(dropTarget(rows, placed, "b", Offset(50f, 165f))).isNull()
        assertThat(dropTarget(rows, placed, "b", Offset(150f, 90f))).isNull()
        // The gap between a title and its first entry isn't the category's end.
        assertThat(dropTarget(rows, placed, "b", Offset(50f, 185f))).isNull()
    }

    @Test
    fun freeSpaceBehindTheLastEntryAppends() {
        val beside = dropTarget(rows, placed, "a", Offset(250f, 240f))
        assertThat(beside).isEqualTo(DropTarget(endOf = "network"))
        assertThat(rows.dropped("a", beside!!)!!.keys()).containsExactly("other", "b", "network", "c", "a").inOrder()
        assertThat(dropTarget(rows, placed, "a", Offset(50f, 400f))).isEqualTo(DropTarget(endOf = "network"))
    }

    @Test
    fun theLastEntryStaysWhereItIs() {
        assertThat(dropTarget(rows, placed, "b", Offset(250f, 90f))).isNull()
        assertThat(rows.dropped("b", DropTarget(endOf = "other"))).isNull()
    }

    private fun header(id: String) = HomeRow.Header(HomeCategory(id))
    private fun entry(key: String) = HomeRow.Entry(key)
    private fun List<HomeRow>.keys() = map { it.key.removePrefix(HEADER) }
}
