package net.lenni0451.fileexplorer.ui.browser

/**
 * A selection made by long-pressing an item and dragging over the list. The range between where it started and the
 * item under the finger is selected (or unselected) on top of what was selected before, so items the finger leaves
 * again get their old state back.
 *
 * Long-pressing an item that is already selected unselects the dragged range. Long-pressing an unselected item while
 * something is selected starts a fresh drag from that item; only if the finger lifts without dragging to another item
 * does [finish] fill the range from the item touched last ([lastTouched], if it is still selected) up to it, which is
 * how a range is selected without dragging.
 */
class DragSelection<T> private constructor(
    private val items: List<T>,
    private val base: Set<T>,
    private val start: Int,
    private val select: Boolean,
    private val rangeAnchor: Int?,
) {
    /** Index of the item the range currently ends at. */
    var end: Int = start
        private set

    private var dragged = false

    val endItem: T get() = items[end]

    /** The selection with the range ending at [index]. */
    fun selectionTo(index: Int): Set<T> {
        val clamped = index.coerceIn(items.indices)
        if (clamped != start) dragged = true
        end = clamped
        val range = items.subList(minOf(start, end), maxOf(start, end) + 1)
        return if (select) base + range else base - range.toSet()
    }

    /**
     * Selection to commit when the gesture ends, or null if nothing changes from the last [selectionTo].
     * A long press on an unselected item that never dragged to another item fills from [rangeAnchor] to [start].
     */
    fun finish(): Set<T>? {
        val anchor = rangeAnchor ?: return null
        if (dragged) return null
        val range = items.subList(minOf(anchor, start), maxOf(anchor, start) + 1)
        return base + range
    }

    companion object {
        /** Starts at [index]; returns null if it is out of range. */
        fun <T> begin(items: List<T>, selection: Set<T>, index: Int, lastTouched: T?): DragSelection<T>? {
            if (index !in items.indices) return null
            if (items[index] in selection) return DragSelection(items, selection, index, select = false, rangeAnchor = null)
            val anchor = lastTouched?.takeIf { it in selection }?.let(items::indexOf)?.takeIf { it >= 0 }
            return DragSelection(items, selection, index, select = true, rangeAnchor = anchor)
        }
    }
}
