package net.lenni0451.fileexplorer.ui.browser

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest

/**
 * Drag selection on a lazy list or grid. An item's long press (its own click handling, so taps, ripples and
 * accessibility stay as they are) calls [start]; from then on until the finger lifts, the list follows the finger
 * instead of scrolling, reports the item under it and scrolls by itself near its top and bottom edge.
 */
class DragSelectState internal constructor() {
    /** A finger is down on the list; a long press without one (accessibility, keyboard) starts no drag. */
    internal var pressed = false
    internal var active by mutableStateOf(false)
    internal var pointer by mutableStateOf(Offset.Unspecified)
    internal var height = 0
    /** Where the finger is, also before a drag starts. */
    internal var finger = Offset.Unspecified
    /** Where the drag started; edge scrolling waits until the finger has moved away from it. */
    internal var origin = Offset.Unspecified
    internal var moved = false
    internal var slop = 0f

    /** Called from an item's long press; true if a drag follows. */
    fun start(): Boolean {
        if (pressed) {
            origin = finger
            moved = false
            active = true
        }
        return active
    }
}

@Composable
fun rememberDragSelectState(): DragSelectState = remember { DragSelectState() }

/**
 * Follows the finger of a drag started by [DragSelectState.start]: [onDragTo] gets the index of the item under it
 * (see [itemAt]), [onEnd] is called when the finger lifts. [scroll] scrolls the list near its edges; the bottom edge
 * is [bottomInset] above the list's own, where bars drawn over the list end.
 */
@Composable
fun Modifier.dragSelect(
    state: DragSelectState,
    scroll: ScrollableState,
    bottomInset: Dp,
    itemAt: (Offset) -> Int?,
    onDragTo: (Int) -> Unit,
    onEnd: () -> Unit,
): Modifier {
    val currentItemAt by rememberUpdatedState(itemAt)
    val currentOnDragTo by rememberUpdatedState(onDragTo)
    val currentOnEnd by rememberUpdatedState(onEnd)
    val edge = with(LocalDensity.current) { 64.dp.toPx() }
    val maxSpeed = with(LocalDensity.current) { 18.dp.toPx() }
    // Changes while the effect below runs: the action bar appears with the first selected item.
    val inset by rememberUpdatedState(with(LocalDensity.current) { bottomInset.toPx() })

    // Near an edge the list scrolls every frame, faster the closer the finger is (or the further outside).
    LaunchedEffect(state, scroll) {
        snapshotFlow { state.active }.collectLatest { active ->
            if (!active) return@collectLatest
            while (true) {
                withFrameNanos { }
                val p = state.pointer
                if (p == Offset.Unspecified) continue
                // A long press near the bottom edge (or where the action bar appears with it) must not scroll on its
                // own while the finger rests: only a finger that moved scrolls.
                if (!state.moved) {
                    if (state.origin == Offset.Unspecified || (p - state.origin).getDistance() > state.slop) {
                        state.moved = true
                    } else continue
                }
                val bottom = state.height - inset
                val speed = when {
                    p.y < edge -> -maxSpeed * ((edge - p.y) / edge).coerceAtMost(1f)
                    p.y > bottom - edge -> maxSpeed * ((p.y - (bottom - edge)) / edge).coerceAtMost(1f)
                    else -> 0f
                }
                if (speed != 0f && scroll.scrollBy(speed) != 0f) currentItemAt(p)?.let(currentOnDragTo)
            }
        }
    }

    return pointerInput(state) {
        awaitEachGesture {
            // The initial pass sees every event before the list's own scrolling does, so a drag can take them.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            state.pressed = true
            state.height = size.height
            state.slop = viewConfiguration.touchSlop
            state.finger = down.position
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    state.finger = change.position
                    if (state.active) {
                        event.changes.forEach { it.consume() }
                        if (change.position != state.pointer) {
                            state.pointer = change.position
                            currentItemAt(change.position)?.let(currentOnDragTo)
                        }
                    }
                    if (!change.pressed) break
                }
            } finally {
                state.pressed = false
                state.pointer = Offset.Unspecified
                state.finger = Offset.Unspecified
                if (state.active) {
                    state.active = false
                    currentOnEnd()
                }
            }
        }
    }
}

/** The index of the list item at [position] (pointer coordinates); above or below all items, the nearest one. */
fun LazyListState.itemAt(position: Offset): Int? {
    val info = layoutInfo
    val items = info.visibleItemsInfo.ifEmpty { return null }
    // Item offsets count from the end of the top content padding, pointer positions from the list's top.
    val y = position.y.toInt() + info.viewportStartOffset
    if (y < items.first().offset) return items.first().index
    return items.firstOrNull { y < it.offset + it.size }?.index ?: items.last().index
}

/** The index of the grid cell at [position] (pointer coordinates), or null between cells. */
fun LazyGridState.itemAt(position: Offset): Int? {
    val info = layoutInfo
    val x = position.x.toInt()
    val y = position.y.toInt() + info.viewportStartOffset
    return info.visibleItemsInfo.firstOrNull {
        x >= it.offset.x && x < it.offset.x + it.size.width && y >= it.offset.y && y < it.offset.y + it.size.height
    }?.index
}
