package net.lenni0451.fileexplorer.core.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * The setting a page was opened to show (from the settings search), by its title: the item with that title
 * scrolls into view and lights up briefly. Only once, also when the page is shown again later.
 */
class SettingsHighlight(val title: String, shown: Boolean) {
    /** The item has been composed: the page stops scrolling to find it. */
    var located by mutableStateOf(shown)
        internal set

    /** The item has been lit up: it isn't again. */
    var done by mutableStateOf(shown)
        internal set
}

val LocalSettingsHighlight = compositionLocalOf<SettingsHighlight?> { null }

/** A [SettingsHighlight] for [title] (null: none) that remembers across the page's back stack entry having been shown. */
@Composable
fun rememberSettingsHighlight(title: String?): SettingsHighlight? {
    if (title == null) return null
    var shown by rememberSaveable(title) { mutableStateOf(false) }
    val highlight = remember(title) { SettingsHighlight(title, shown) }
    LaunchedEffect(highlight) { snapshotFlow { highlight.done }.first { it }; shown = true }
    return highlight
}

/** Marks the settings item titled [title]: brought into view and lit up if it is the one searched for. */
@Composable
fun Modifier.settingsHighlight(title: String): Modifier {
    val highlight = LocalSettingsHighlight.current
    if (highlight == null || highlight.title != title || highlight.done) return this
    val requester = remember { BringIntoViewRequester() }
    val glow = remember { Animatable(0f) }
    val color = MaterialTheme.colorScheme.primary
    // Lazy lists also compose items ahead of the screen (prefetch) without placing them; such an item can't be
    // brought into view yet, so it only counts as found once placed.
    var size by remember { mutableStateOf<IntSize?>(null) }
    // Pages are drawn edge to edge: the list reaches under the navigation bar, and "in view" means inside the
    // list. Asking for room below the item keeps it clear of the bar.
    val density = LocalDensity.current
    val below = WindowInsets.safeDrawing.getBottom(density) + with(density) { MARGIN.roundToPx() }
    val above = with(density) { MARGIN.roundToPx() }
    LaunchedEffect(Unit) {
        snapshotFlow { size }.first { it != null }
        highlight.located = true
        // Let the item be laid out before scrolling to it.
        delay(FRAME_MILLIS)
        val placed = size ?: IntSize.Zero
        requester.bringIntoView(Rect(0f, -above.toFloat(), placed.width.toFloat(), (placed.height + below).toFloat()))
        glow.animateTo(1f, tween(GLOW_IN_MILLIS))
        delay(GLOW_HOLD_MILLIS)
        glow.animateTo(0f, tween(GLOW_OUT_MILLIS))
        highlight.done = true
    }
    return this
        .onPlaced { size = it.size }
        .bringIntoViewRequester(requester)
        .drawBehind { drawRect(color.copy(alpha = GLOW_ALPHA * glow.value)) }
}

/**
 * For pages in a lazy list: the item searched for is only composed once it is (nearly) on screen, so this pages
 * down until it shows up or the list ends. Items in a plain scrolling column bring themselves into view.
 */
@Composable
fun SettingsHighlightScroller(state: ScrollableState, viewportHeight: () -> Int) {
    val highlight = LocalSettingsHighlight.current ?: return
    LaunchedEffect(highlight) {
        delay(FRAME_MILLIS)
        while (!highlight.located && state.canScrollForward) {
            state.scrollBy(viewportHeight() * PAGE_FRACTION)
            delay(FRAME_MILLIS)
        }
    }
}

private const val FRAME_MILLIS = 32L
private val MARGIN = 16.dp
private const val PAGE_FRACTION = 0.8f
private const val GLOW_ALPHA = 0.18f
private const val GLOW_IN_MILLIS = 250
private const val GLOW_HOLD_MILLIS = 900L
private const val GLOW_OUT_MILLIS = 900
