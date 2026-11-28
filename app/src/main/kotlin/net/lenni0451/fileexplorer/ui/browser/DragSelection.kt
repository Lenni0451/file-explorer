package net.lenni0451.fileexplorer.ui.browser

/**
 * A selection made by long-pressing an item and dragging over the list. The range between where it started and the
 * item under the finger is selected (or unselected) on top of what was selected before, so items the finger leaves
 * again get their old state back.
 *
 * Long-pressing an item that is already selected unselects the dragged range. Long-pressing an unselected item while
 * something is selected selects everything from the item touched last ([lastTouched], if it is still selected) up to
 * it, which is how a range is selected without dragging.
 */
class DragSelection<T> private constructor(
    private val items: List<T>,
    private val base: Set<T>,
    private val start: Int,
    private val select: Boolean,
) {
    /** Index of the item the range currently ends at. */
    var end: Int = start
        private set

    val endItem: T get() = items[end]

    /** The selection with the range ending at [index]. */
    fun selectionTo(index: Int): Set<T> {
        end = index.coerceIn(items.indices)
        val range = items.subList(minOf(start, end), maxOf(start, end) + 1)
        return if (select) base + range else base - range.toSet()
    }

    companion object {
        /** Starts at [index]; returns null if it is out of range. */
        fun <T> begin(items: List<T>, selection: Set<T>, index: Int, lastTouched: T?): DragSelection<T>? {
            if (index !in items.indices) return null
            if (items[index] in selection) return DragSelection(items, selection, index, select = false)
            val anchor = lastTouched?.takeIf { it in selection }?.let(items::indexOf)?.takeIf { it >= 0 }
            return DragSelection(items, selection, anchor ?: index, select = true)
        }
    }
}
