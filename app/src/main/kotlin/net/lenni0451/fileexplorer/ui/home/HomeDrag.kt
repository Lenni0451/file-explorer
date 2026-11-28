package net.lenni0451.fileexplorer.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

/** A row of the grid as it is laid out on screen: its key and where it is. */
internal data class PlacedRow(val key: String, val bounds: Rect)

/** Where a dragged entry would go: in place of the item with [key], or to the end of category [endOf]. */
internal data class DropTarget(val key: String? = null, val endOf: String? = null)

/**
 * What the finger at [finger] points at while the entry [dragged] is dragged, or null where nothing should move.
 * [rows] are all rows in order, [placed] those on screen.
 *
 * Only the finger counts, not the area the dragged item covers, and a category's title is never a target: with
 * either, an entry between two categories was moved back and forth for as long as it was held there.
 */
internal fun dropTarget(rows: List<HomeRow>, placed: List<PlacedRow>, dragged: String, finger: Offset): DropTarget? {
    val hit = placed.firstOrNull { finger in it.bounds }
    if (hit != null) return if (hit.key == dragged || hit.key.startsWith(HEADER)) null else DropTarget(key = hit.key)
    // Free space: behind the last entry of a category means its end.
    val header = placed.filter { it.key.startsWith(HEADER) && it.bounds.top <= finger.y }.maxByOrNull { it.bounds.top }
        ?: return null
    val start = rows.indexOfFirst { it.key == header.key }
    if (start < 0) return null
    val entries = rows.drop(start + 1).takeWhile { it !is HomeRow.Header }.filterIsInstance<HomeRow.Entry>()
    val categoryId = header.key.removePrefix(HEADER)
    if (entries.isEmpty()) return DropTarget(endOf = categoryId)
    // Already the last one: nothing to do.
    if (entries.last().key == dragged) return null
    val last = placed.firstOrNull { it.key == entries.last().key }?.bounds ?: return null
    val behind = finger.y > last.bottom || (finger.y >= last.top && finger.x > last.right)
    return if (behind) DropTarget(endOf = categoryId) else null
}

/** The rows with entry [dragged] moved to [target]; null if that changes nothing or isn't possible. */
internal fun List<HomeRow>.dropped(dragged: String, target: DropTarget): List<HomeRow>? {
    val result = if (target.endOf != null) {
        val row = firstOrNull { it.key == dragged } ?: return null
        val rest = this - row
        val header = rest.indexOfFirst { it is HomeRow.Header && it.category.id == target.endOf }
        if (header < 0) return null
        var end = header + 1
        while (end < rest.size && rest[end] !is HomeRow.Header) end++
        rest.toMutableList().apply { add(end, row) }
    } else {
        movedRow(dragged, target.key ?: return null)
    }
    return result?.takeIf { it != this }
}
