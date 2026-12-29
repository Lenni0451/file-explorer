package net.lenni0451.fileexplorer.ui.pdf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.pow

class PdfZoomTest {
    private val viewportW = 1080f
    private val viewportH = 2200f
    private val gapPx = 22f
    private val a4Aspect = 1.4142135f

    /** Screen position of normalized point ([u] in 0..1 across page width, [v] in 0..1 down page [pageIndex]'s item height). */
    private fun screenPoint(
        placement: PdfZoomPlacement,
        pageIndex: Int,
        u: Float,
        v: Float,
        aspectOf: (Int) -> Float = { a4Aspect },
    ): Offset {
        val pw = pdfPageWidth(viewportW, placement.zoom)
        val x = u * pw - placement.offsetX
        var itemTop = -(placement.scrollOffset + placement.subpixelY)
        var i = placement.page
        while (i < pageIndex) {
            itemTop += pdfItemHeight(viewportW, gapPx, aspectOf(i), placement.zoom)
            i++
        }
        while (i > pageIndex) {
            i--
            itemTop -= pdfItemHeight(viewportW, gapPx, aspectOf(i), placement.zoom)
        }
        val y = itemTop + v * pdfItemHeight(viewportW, gapPx, aspectOf(pageIndex), placement.zoom)
        return Offset(x, y)
    }

    @Test
    fun multiTouchStepWaitsUntilAtLeastTwoPointersWerePreviouslyPressed() {
        // When a second finger just touched down, only 0 or 1 pointer has previousPressed == true.
        assertThat(calculateMultiTouchStep(0, { Offset.Zero }, { Offset.Zero })).isNull()
        assertThat(calculateMultiTouchStep(1, { Offset(200f, 1200f) }, { Offset(200f, 1200f) })).isNull()

        // Once both pointers were pressed in the previous event, centroid and spread ratio reflect both fingers.
        val prev = listOf(Offset(200f, 1600f), Offset(800f, 800f))
        val curr = listOf(Offset(100f, 1800f), Offset(900f, 600f))
        val step = calculateMultiTouchStep(2, { prev[it] }, { curr[it] })!!
        assertThat(step.prevCentroid).isEqualTo(Offset(500f, 1200f))
        assertThat(step.currCentroid).isEqualTo(Offset(500f, 1200f))
        // Spread went from 500 px per finger (300, 400) to 721.11 px; specifically (400, 600) -> sqrt(160000+360000)=721.1102
        assertThat(step.zoomChange).isWithin(1e-4f).of(721.1102f / 500f)
    }

    @Test
    fun asymmetricOneStationaryFingerPinchKeepsBothFingersLockedToDocumentPoints() {
        // Start on page 2 with scrollOffset = 300. Finger 1 stays fixed at (200, 700), finger 2 spreads & pans.
        var placement = PdfZoomPlacement(zoom = 1f, offsetX = 0f, page = 2, scrollOffset = 300)
        val itemH0 = pdfItemHeight(viewportW, gapPx, a4Aspect, 1f).toFloat()

        // Point under Finger 1 (200, 700): on page 2, localY = 700 + 300 = 1000.
        val u1 = 200f / pdfPageWidth(viewportW, 1f)
        val v1 = 1000f / itemH0
        // Point under Finger 2 initially at (500, 900): on page 2, localY = 900 + 300 = 1200.
        val u2 = 500f / pdfPageWidth(viewportW, 1f)
        val v2 = 1200f / itemH0

        val f1 = Offset(200f, 700f)
        val f2Positions = listOf(
            Offset(500f, 900f),
            Offset(650f, 1000f),
            Offset(800f, 1100f),
            Offset(950f, 1200f),
        )
        for (i in 1 until f2Positions.size) {
            val prev = listOf(f1, f2Positions[i - 1])
            val curr = listOf(f1, f2Positions[i])
            val step = calculateMultiTouchStep(2, { prev[it] }, { curr[it] })!!
            placement = stepPdfZoom(
                current = placement,
                zoomChange = step.zoomChange,
                prevCentroid = step.prevCentroid,
                currCentroid = step.currCentroid,
                viewportWidth = viewportW,
                viewportHeight = viewportH,
                gapPx = gapPx,
                pageCount = 20,
                aspectOf = { a4Aspect },
            )
            val p1Screen = screenPoint(placement, pageIndex = 2, u = u1, v = v1)
            val p2Screen = screenPoint(placement, pageIndex = 2, u = u2, v = v2)
            assertThat(p1Screen.x).isWithin(1.5f).of(f1.x)
            assertThat(p1Screen.y).isWithin(1.5f).of(f1.y)
            assertThat(p2Screen.x).isWithin(1.5f).of(f2Positions[i].x)
            assertThat(p2Screen.y).isWithin(1.5f).of(f2Positions[i].y)
        }
    }

    @Test
    fun zoomingOnDeepPageDoesNotJumpFromPrecedingPageRounding() {
        // Page 350 of a 500-page mixed-aspect PDF: even a tiny 0.5% zoom must keep the focal point within ~1 px,
        // rather than accumulating ~0.5 px * 350 = ~175 px of rounding error from pages 0..349.
        val aspectOf = { index: Int -> if (index % 3 == 0) 0.7071f else a4Aspect }
        val start = PdfZoomPlacement(zoom = 1f, offsetX = 0f, page = 350, scrollOffset = 250)
        val focus = Offset(540f, 800f)
        val u = focus.x / pdfPageWidth(viewportW, 1f)
        val v = (250f + focus.y) / pdfItemHeight(viewportW, gapPx, aspectOf(350), 1f)

        val next = stepPdfZoom(
            current = start,
            zoomChange = 1.005f,
            prevCentroid = focus,
            currCentroid = focus,
            viewportWidth = viewportW,
            viewportHeight = viewportH,
            gapPx = gapPx,
            pageCount = 500,
            aspectOf = aspectOf,
        )

        val after = screenPoint(next, pageIndex = 350, u = u, v = v, aspectOf = aspectOf)
        assertThat(after.x).isWithin(1f).of(focus.x)
        assertThat(after.y).isWithin(1f).of(focus.y)
    }

    @Test
    fun slowMultiFramePinchDoesNotAccumulateSubpixelVerticalDrift() {
        // 120 tiny frames scaling from 1x to 3x around a fixed focal point on the second visible item (page 11).
        var placement = PdfZoomPlacement(zoom = 1f, offsetX = 0f, page = 10, scrollOffset = 1100)
        // Page 10 height at 1x is 1527 + 22 = 1549, so page 10 ends at y = 449 and page 11 starts at y = 449.
        val focus = Offset(420f, 1050f) // 601 px into page 11
        val itemH0 = pdfItemHeight(viewportW, gapPx, a4Aspect, 1f)
        val page11Top0 = -1100f + itemH0
        val u = focus.x / pdfPageWidth(viewportW, 1f)
        val v = (focus.y - page11Top0) / itemH0

        val perFrame = 3f.pow(1f / 120f)
        repeat(120) {
            placement = stepPdfZoom(
                current = placement,
                zoomChange = perFrame,
                prevCentroid = focus,
                currCentroid = focus,
                viewportWidth = viewportW,
                viewportHeight = viewportH,
                gapPx = gapPx,
                pageCount = 50,
                aspectOf = { a4Aspect },
            )
        }

        assertThat(placement.zoom).isWithin(1e-3f).of(3f)
        val after = screenPoint(placement, pageIndex = 11, u = u, v = v)
        assertThat(after.x).isWithin(1.5f).of(focus.x)
        assertThat(after.y).isWithin(1.5f).of(focus.y)
    }

    @Test
    fun clampsCleanlyAtTopBottomAndShortSinglePageDocument() {
        // 1-page landscape slide (height ~630 px at 1x < viewportHeight 2200 px): scroll must stay at (0, 0).
        val slideAspect = 9f / 16f
        val shortZoomed = stepPdfZoom(
            current = PdfZoomPlacement(zoom = 1f, offsetX = 0f, page = 0, scrollOffset = 0),
            zoomChange = 2f,
            prevCentroid = Offset(500f, 500f),
            currCentroid = Offset(500f, 500f),
            viewportWidth = viewportW,
            viewportHeight = viewportH,
            gapPx = gapPx,
            pageCount = 1,
            aspectOf = { slideAspect },
        )
        assertThat(shortZoomed.page).isEqualTo(0)
        assertThat(shortZoomed.scrollOffset).isEqualTo(0)

        // Multi-page document at the very bottom of the last page: zooming out must keep the bottom flush with viewportH.
        val count = 5
        val hZoom2 = pdfItemHeight(viewportW, gapPx, a4Aspect, 2.5f)
        val atBottom = PdfZoomPlacement(zoom = 2.5f, offsetX = 1200f, page = count - 1, scrollOffset = hZoom2 - viewportH.toInt())
        val zoomedOut = stepPdfZoom(
            current = atBottom,
            zoomChange = 1f / 2.5f,
            prevCentroid = Offset(900f, 1800f),
            currCentroid = Offset(900f, 1800f),
            viewportWidth = viewportW,
            viewportHeight = viewportH,
            gapPx = gapPx,
            pageCount = count,
            aspectOf = { a4Aspect },
        )
        assertThat(zoomedOut.zoom).isEqualTo(1f)
        assertThat(zoomedOut.offsetX).isEqualTo(0f)
        // Compute where the bottom of the last page sits in the viewport: must equal viewportH.
        var bottomY = -(zoomedOut.scrollOffset + zoomedOut.subpixelY)
        for (i in zoomedOut.page until count) {
            bottomY += pdfItemHeight(viewportW, gapPx, a4Aspect, 1f)
        }
        assertThat(bottomY).isWithin(1f).of(viewportH)
    }

    @Test
    fun doubleTapAnimationStaysInBoundsAndFreeOfEndSnapWhenZoomingInAndOut() {
        // Double-tap zoom IN from 1x at (850, 600): focal point stays stationary on every frame.
        val startIn = PdfZoomPlacement(zoom = 1f, offsetX = 0f, page = 1, scrollOffset = 200)
        val tapIn = Offset(850f, 600f)
        val u = tapIn.x / pdfPageWidth(viewportW, 1f)
        val v = (200f + tapIn.y) / pdfItemHeight(viewportW, gapPx, a4Aspect, 1f)
        val planIn = planPdfZoomAnimation(
            start = startIn,
            targetZoom = PDF_DOUBLE_TAP_ZOOM,
            focus = tapIn,
            viewportWidth = viewportW,
            viewportHeight = viewportH,
            gapPx = gapPx,
            pageCount = 10,
            aspectOf = { a4Aspect },
        )
        for (step in 0..20) {
            val z = 1f + (PDF_DOUBLE_TAP_ZOOM - 1f) * (step / 20f)
            val p = planIn.at(z)
            val onScreen = screenPoint(p, pageIndex = 1, u = u, v = v)
            assertThat(onScreen.x).isWithin(1.5f).of(tapIn.x)
            assertThat(onScreen.y).isWithin(1.5f).of(tapIn.y)
        }

        // Double-tap zoom OUT from 2.5x near top-left (page 0, scrollOffset = 80, offsetX = 0) while tapping at (800, 1500):
        // every intermediate frame stays clamped (no negative scroll, no negative/overflow offsetX) and matches the end smoothly.
        val startOut = PdfZoomPlacement(zoom = 2.5f, offsetX = 0f, page = 0, scrollOffset = 80)
        val planOut = planPdfZoomAnimation(
            start = startOut,
            targetZoom = 1f,
            focus = Offset(800f, 1500f),
            viewportWidth = viewportW,
            viewportHeight = viewportH,
            gapPx = gapPx,
            pageCount = 10,
            aspectOf = { a4Aspect },
        )
        var prevOffsetY = startOut.scrollOffset.toFloat()
        for (step in 1..20) {
            val z = 2.5f + (1f - 2.5f) * (step / 20f)
            val p = planOut.at(z)
            val maxX = (pdfPageWidth(viewportW, z) - viewportW).coerceAtLeast(0f)
            assertThat(p.offsetX).isAtLeast(0f)
            assertThat(p.offsetX).isAtMost(maxX)
            assertThat(p.page).isEqualTo(0)
            assertThat(p.scrollOffset.toFloat()).isAtMost(prevOffsetY + 1f)
            prevOffsetY = p.scrollOffset.toFloat()
        }
        val finalOut = planOut.at(1f)
        assertThat(finalOut.zoom).isEqualTo(1f)
        assertThat(finalOut.offsetX).isEqualTo(0f)
        assertThat(finalOut.page).isEqualTo(0)
        assertThat(finalOut.scrollOffset).isEqualTo(0)
    }

    @Test
    fun detailBoundsScaleWithoutEdgeSeamDrift() {
        // Two adjacent tiles covering [0..540) and [540..1080) at source width 2160 must meet flush with no 1 px gap at width 3111.
        val (_, leftSize) = scalePdfDetailBounds(IntOffset(0, 100), IntSize(540, 800), sourcePageWidth = 2160, targetPageWidth = 3111)
        val (rightOffset, _) = scalePdfDetailBounds(IntOffset(540, 100), IntSize(540, 800), sourcePageWidth = 2160, targetPageWidth = 3111)
        assertThat(leftSize.width).isEqualTo(rightOffset.x)
    }
}
