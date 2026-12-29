package net.lenni0451.fileexplorer.ui.pdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import kotlin.math.roundToInt

internal const val PDF_MIN_ZOOM = 1f
internal const val PDF_MAX_ZOOM = 6f
internal const val PDF_DOUBLE_TAP_ZOOM = 2.5f

internal fun pdfPageWidth(viewportWidth: Float, zoom: Float): Int =
    (viewportWidth * zoom).roundToInt().coerceAtLeast(1)

internal fun pdfPageHeight(pageWidth: Int, aspect: Float): Int =
    (pageWidth * aspect).roundToInt().coerceAtLeast(1)

internal fun pdfPageGap(gapPx: Float, zoom: Float): Int =
    (gapPx * zoom).roundToInt()

internal fun pdfItemHeight(viewportWidth: Float, gapPx: Float, aspect: Float, zoom: Float): Int =
    pdfPageHeight(pdfPageWidth(viewportWidth, zoom), aspect) + pdfPageGap(gapPx, zoom)

internal fun clampPdfOffsetX(offsetX: Float, viewportWidth: Float, zoom: Float): Float =
    offsetX.coerceIn(0f, max(0f, pdfPageWidth(viewportWidth, zoom) - viewportWidth))

/**
 * The horizontal and vertical viewport placement of the PDF page list at [zoom].
 * [page] and [scrollOffset] drive `LazyListState.requestScrollToItem`; [subpixelY] preserves the fractional
 * remainder of [scrollOffset] across frames of a live gesture so slow pinches don't accumulate rounding drift.
 */
internal data class PdfZoomPlacement(
    val zoom: Float,
    val offsetX: Float,
    val page: Int,
    val scrollOffset: Int,
    val subpixelY: Float = 0f,
)

/** Incremental two-or-more-finger transform between consecutive pointer events. */
internal data class MultiTouchStep(
    val zoomChange: Float,
    val prevCentroid: Offset,
    val currCentroid: Offset,
)

/**
 * Computes the incremental centroid movement and spread ratio across pointers that were pressed in both the previous
 * and current events. Returning `null` when fewer than two pointers have a previous position avoids pivoting around
 * the first finger alone (or producing `NaN`) on the frame a second finger touches down.
 */
internal inline fun calculateMultiTouchStep(
    trackedCount: Int,
    prevAt: (Int) -> Offset,
    currAt: (Int) -> Offset,
): MultiTouchStep? {
    if (trackedCount < 2) return null
    var prevSum = Offset.Zero
    var currSum = Offset.Zero
    for (i in 0 until trackedCount) {
        prevSum += prevAt(i)
        currSum += currAt(i)
    }
    val n = trackedCount.toFloat()
    val prevCentroid = prevSum / n
    val currCentroid = currSum / n
    var prevSpread = 0f
    var currSpread = 0f
    for (i in 0 until trackedCount) {
        prevSpread += (prevAt(i) - prevCentroid).getDistance()
        currSpread += (currAt(i) - currCentroid).getDistance()
    }
    val zoomChange = if (prevSpread >= 1f && currSpread >= 1f) currSpread / prevSpread else 1f
    return MultiTouchStep(zoomChange = zoomChange, prevCentroid = prevCentroid, currCentroid = currCentroid)
}

internal fun calculateMultiTouchStep(changes: List<PointerInputChange>): MultiTouchStep? {
    var trackedCount = 0
    for (i in changes.indices) {
        val c = changes[i]
        if (c.pressed && c.previousPressed) trackedCount++
    }
    if (trackedCount < 2) return null
    // Map compact 0 until trackedCount indices onto the matching changes without allocating a filtered list.
    fun changeAt(target: Int): PointerInputChange {
        var seen = 0
        for (i in changes.indices) {
            val c = changes[i]
            if (c.pressed && c.previousPressed) {
                if (seen == target) return c
                seen++
            }
        }
        error("Unreachable")
    }
    return calculateMultiTouchStep(
        trackedCount = trackedCount,
        prevAt = { changeAt(it).previousPosition },
        currAt = { changeAt(it).position },
    )
}

/**
 * Converts a desired viewport Y coordinate ([desiredAnchorTop]) for the top of [anchorIndex] at [zoom] into a
 * normalized, top- and bottom-clamped [PdfZoomPlacement], touching only items within one viewport of [anchorIndex].
 */
internal fun placePdfAnchor(
    anchorIndex: Int,
    desiredAnchorTop: Float,
    zoom: Float,
    offsetX: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    gapPx: Float,
    pageCount: Int,
    aspectOf: (Int) -> Float,
): PdfZoomPlacement {
    val clampedZoom = zoom.coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
    if (pageCount <= 0 || viewportWidth <= 0f) {
        return PdfZoomPlacement(clampedZoom, 0f, 0, 0, 0f)
    }
    fun itemH(index: Int) = pdfItemHeight(viewportWidth, gapPx, aspectOf(index), clampedZoom)

    var idx = anchorIndex.coerceIn(0, pageCount - 1)
    var top = desiredAnchorTop

    while (idx > 0 && top > 0f) {
        idx--
        top -= itemH(idx)
    }
    if (top > 0f) top = 0f

    while (idx < pageCount - 1) {
        val h = itemH(idx)
        if (-top < h) break
        top += h
        idx++
    }

    if (viewportHeight > 0f) {
        var endY = top
        var check = idx
        while (check < pageCount && endY < viewportHeight) {
            endY += itemH(check)
            check++
        }
        if (endY < viewportHeight) {
            top += viewportHeight - endY
            while (idx > 0 && top > 0f) {
                idx--
                top -= itemH(idx)
            }
            if (top > 0f) top = 0f
        }
    }

    val exactScroll = (-top).coerceAtLeast(0f)
    var roundedScroll = exactScroll.roundToInt()
    var subpixelY = exactScroll - roundedScroll
    val h = itemH(idx)
    if (idx < pageCount - 1 && roundedScroll >= h) {
        subpixelY = exactScroll - h
        idx++
        roundedScroll = 0
    }
    return PdfZoomPlacement(
        zoom = clampedZoom,
        offsetX = clampPdfOffsetX(offsetX, viewportWidth, clampedZoom),
        page = idx,
        scrollOffset = roundedScroll,
        subpixelY = subpixelY,
    )
}

/**
 * Advances [current] by one incremental zoom/pan step ([zoomChange] from [prevCentroid] to [currCentroid] in
 * viewport pixels). Anchoring directly on the visible page under [prevCentroid] avoids cumulative rounding jumps on
 * deep pages or documents with mixed page sizes.
 */
internal fun stepPdfZoom(
    current: PdfZoomPlacement,
    zoomChange: Float,
    prevCentroid: Offset,
    currCentroid: Offset,
    viewportWidth: Float,
    viewportHeight: Float,
    gapPx: Float,
    pageCount: Int,
    aspectOf: (Int) -> Float,
): PdfZoomPlacement {
    if (pageCount <= 0 || viewportWidth <= 0f) return current
    val oldZoom = current.zoom.coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
    val newZoom = (oldZoom * zoomChange).coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)

    val oldWidth = pdfPageWidth(viewportWidth, oldZoom).toFloat()
    val newWidth = pdfPageWidth(viewportWidth, newZoom).toFloat()
    val newOffsetX = clampPdfOffsetX(
        (current.offsetX + prevCentroid.x) * (newWidth / oldWidth) - currCentroid.x,
        viewportWidth,
        newZoom,
    )

    fun itemH(index: Int, z: Float) = pdfItemHeight(viewportWidth, gapPx, aspectOf(index), z)

    var anchorIndex = current.page.coerceIn(0, pageCount - 1)
    var anchorTop = -(current.scrollOffset + current.subpixelY)
    while (anchorIndex < pageCount - 1) {
        val h = itemH(anchorIndex, oldZoom)
        if (anchorTop + h > prevCentroid.y) break
        anchorTop += h
        anchorIndex++
    }
    val localY = prevCentroid.y - anchorTop
    val newLocalY = localY * (itemH(anchorIndex, newZoom).toFloat() / itemH(anchorIndex, oldZoom).toFloat())
    val desiredAnchorTop = currCentroid.y - newLocalY

    return placePdfAnchor(
        anchorIndex = anchorIndex,
        desiredAnchorTop = desiredAnchorTop,
        zoom = newZoom,
        offsetX = newOffsetX,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        gapPx = gapPx,
        pageCount = pageCount,
        aspectOf = aspectOf,
    )
}

/**
 * Smooth animated zoom trajectory (used for double-tap zoom in/out) between [startZoom] and [targetZoom].
 * Interpolating the anchor page's top and horizontal offset toward their already-clamped end values keeps the tapped
 * point stationary when away from edges and glides smoothly to document edges without mid-animation wall kinks or an
 * end-of-animation snap.
 */
internal class PdfZoomAnimationPlan(
    val startZoom: Float,
    val targetZoom: Float,
    private val anchorIndex: Int,
    private val startAnchorTop: Float,
    private val endAnchorTop: Float,
    private val startOffsetX: Float,
    private val endOffsetX: Float,
    private val viewportWidth: Float,
    private val viewportHeight: Float,
    private val gapPx: Float,
    private val pageCount: Int,
    private val aspectOf: (Int) -> Float,
) {
    fun at(zoom: Float): PdfZoomPlacement {
        val span = targetZoom - startZoom
        val fraction = if (span != 0f) ((zoom - startZoom) / span).coerceIn(0f, 1f) else 1f
        val offsetX = startOffsetX + (endOffsetX - startOffsetX) * fraction
        val anchorTop = startAnchorTop + (endAnchorTop - startAnchorTop) * fraction
        return placePdfAnchor(
            anchorIndex = anchorIndex,
            desiredAnchorTop = anchorTop,
            zoom = zoom,
            offsetX = offsetX,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            gapPx = gapPx,
            pageCount = pageCount,
            aspectOf = aspectOf,
        )
    }
}

internal fun planPdfZoomAnimation(
    start: PdfZoomPlacement,
    targetZoom: Float,
    focus: Offset,
    viewportWidth: Float,
    viewportHeight: Float,
    gapPx: Float,
    pageCount: Int,
    aspectOf: (Int) -> Float,
): PdfZoomAnimationPlan {
    val clampedStartZoom = start.zoom.coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
    val clampedTargetZoom = targetZoom.coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
    fun itemH(index: Int, z: Float) = pdfItemHeight(viewportWidth, gapPx, aspectOf(index), z)

    var anchorIndex = start.page.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    var startAnchorTop = -(start.scrollOffset + start.subpixelY)
    while (anchorIndex < pageCount - 1) {
        val h = itemH(anchorIndex, clampedStartZoom)
        if (startAnchorTop + h > focus.y) break
        startAnchorTop += h
        anchorIndex++
    }

    val end = stepPdfZoom(
        current = start.copy(zoom = clampedStartZoom),
        zoomChange = clampedTargetZoom / clampedStartZoom,
        prevCentroid = focus,
        currCentroid = focus,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        gapPx = gapPx,
        pageCount = pageCount,
        aspectOf = aspectOf,
    )

    var endAnchorTop = -(end.scrollOffset + end.subpixelY)
    var walk = end.page
    while (walk < anchorIndex) {
        endAnchorTop += itemH(walk, clampedTargetZoom)
        walk++
    }
    while (walk > anchorIndex) {
        walk--
        endAnchorTop -= itemH(walk, clampedTargetZoom)
    }

    return PdfZoomAnimationPlan(
        startZoom = clampedStartZoom,
        targetZoom = clampedTargetZoom,
        anchorIndex = anchorIndex,
        startAnchorTop = startAnchorTop,
        endAnchorTop = endAnchorTop,
        startOffsetX = start.offsetX,
        endOffsetX = end.offsetX,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        gapPx = gapPx,
        pageCount = pageCount,
        aspectOf = aspectOf,
    )
}

/**
 * Scales a previously rendered high-resolution detail tile ([at], [size] rendered for [sourcePageWidth]) to
 * [targetPageWidth], rounding both edges against the page origin so scaled tiles stay aligned without 1 px drift.
 */
internal fun scalePdfDetailBounds(
    at: IntOffset,
    size: IntSize,
    sourcePageWidth: Int,
    targetPageWidth: Int,
): Pair<IntOffset, IntSize> {
    if (sourcePageWidth <= 0 || sourcePageWidth == targetPageWidth) return at to size
    val ratio = targetPageWidth.toFloat() / sourcePageWidth
    val left = (at.x * ratio).roundToInt()
    val top = (at.y * ratio).roundToInt()
    val right = ((at.x + size.width) * ratio).roundToInt()
    val bottom = ((at.y + size.height) * ratio).roundToInt()
    return IntOffset(left, top) to IntSize(max(1, right - left), max(1, bottom - top))
}
