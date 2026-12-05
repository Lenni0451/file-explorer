package net.lenni0451.fileexplorer.ui

import com.google.common.truth.Truth.assertThat
import net.lenni0451.fileexplorer.ui.browser.DragSelection
import org.junit.Test

class DragSelectionTest {
    private val items = listOf("a", "b", "c", "d", "e", "f")

    @Test
    fun longPressWithoutSelectionSelectsTheItemAndDragsFromIt() {
        val drag = DragSelection.begin(items, emptySet(), 2, lastTouched = null)!!
        assertThat(drag.selectionTo(2)).containsExactly("c")
        assertThat(drag.selectionTo(4)).containsExactly("c", "d", "e")
        // Dragging back above the start: the range flips, items left behind are unselected again.
        assertThat(drag.selectionTo(0)).containsExactly("a", "b", "c")
        assertThat(drag.endItem).isEqualTo("a")
    }

    @Test
    fun longPressWithoutDragSelectsRangeFromItemTouchedLastOnFinish() {
        val drag = DragSelection.begin(items, setOf("b"), 4, lastTouched = "b")!!
        // On press, only the held item is selected so dragging can start a fresh range.
        assertThat(drag.selectionTo(4)).containsExactly("b", "e")
        assertThat(drag.finish()).containsExactly("b", "c", "d", "e")
    }

    @Test
    fun secondHoldAndDragStartsFreshRangeLeavingGapUnselected() {
        val drag = DragSelection.begin(items, setOf("a", "b"), 4, lastTouched = "b")!!
        assertThat(drag.selectionTo(4)).containsExactly("a", "b", "e")
        assertThat(drag.selectionTo(5)).containsExactly("a", "b", "e", "f")
        assertThat(drag.finish()).isNull()
    }

    @Test
    fun draggingAwayAndBackToStartDoesNotFillRangeOnFinish() {
        val drag = DragSelection.begin(items, setOf("a", "b"), 4, lastTouched = "b")!!
        assertThat(drag.selectionTo(4)).containsExactly("a", "b", "e")
        assertThat(drag.selectionTo(5)).containsExactly("a", "b", "e", "f")
        assertThat(drag.selectionTo(4)).containsExactly("a", "b", "e")
        assertThat(drag.finish()).isNull()
    }

    @Test
    fun rangeFillKeepsWhatWasSelectedBefore() {
        val drag = DragSelection.begin(items, setOf("a", "f"), 2, lastTouched = "a")!!
        assertThat(drag.selectionTo(2)).containsExactly("a", "c", "f")
        assertThat(drag.finish()).containsExactly("a", "b", "c", "f")
    }

    @Test
    fun lastTouchedItemThatWasUnselectedIsNoAnchor() {
        val drag = DragSelection.begin(items, setOf("a"), 4, lastTouched = "c")!!
        assertThat(drag.selectionTo(4)).containsExactly("a", "e")
        assertThat(drag.finish()).isNull()
    }

    @Test
    fun longPressOnSelectedItemUnselectsTheDraggedRange() {
        val drag = DragSelection.begin(items, items.toSet(), 1, lastTouched = "e")!!
        assertThat(drag.selectionTo(1)).containsExactly("a", "c", "d", "e", "f")
        assertThat(drag.selectionTo(3)).containsExactly("a", "e", "f")
        assertThat(drag.finish()).isNull()
    }

    @Test
    fun outOfRange() {
        assertThat(DragSelection.begin(items, emptySet(), 6, lastTouched = null)).isNull()
        val drag = DragSelection.begin(items, emptySet(), 5, lastTouched = null)!!
        assertThat(drag.selectionTo(99)).containsExactly("f")
    }
}
