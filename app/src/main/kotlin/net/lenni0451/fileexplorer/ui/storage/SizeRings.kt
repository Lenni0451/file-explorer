package net.lenni0451.fileexplorer.ui.storage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import net.lenni0451.fileexplorer.ui.common.tint
import net.lenni0451.fileexplorer.vfs.FileKind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.ops.SizeNode
import net.lenni0451.fileexplorer.ui.common.formatSize
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/** One arc of the chart. Angles in degrees, clockwise from 12 o'clock. */
private class Segment(val node: SizeNode, val depth: Int, val start: Float, val sweep: Float, val color: Color)

private const val LEVELS = 3

/** Arcs smaller than this aren't drawn (and their content neither): they'd be invisible slivers. */
private const val MIN_SWEEP = 0.8f
private const val GAP = 0.6f
private const val INNER = 0.34f

/** Distinct hues for the folder's direct children; deeper levels keep their parent's hue, lighter. */
private val HUES = floatArrayOf(210f, 28f, 145f, 275f, 350f, 185f, 50f, 315f, 100f, 240f)

/**
 * Filelight-style rings: the folder in the middle, its content in the first ring, their content further out.
 * Each arc's angle is its share of the folder. Tapping a folder's arc opens it, a file's arc shows its actions,
 * the middle goes up.
 */
@Composable
internal fun SizeRings(
    folder: SizeNode,
    /** Shown in the middle instead of the folder's own name (e.g. "Internal storage" for its root). */
    label: String?,
    version: Int,
    onOpen: (SizeNode) -> Unit,
    onFile: (SizeNode) -> Unit,
    onUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = isSystemInDarkTheme()
    val surface = MaterialTheme.colorScheme.surface
    val segments = remember(folder, version, dark, surface) {
        // Files in their kind's colour, toned down so the folders stay the eye-catchers.
        val fileColors = FileKind.entries.associateWith { lerp(it.tint(), surface, 0.45f) }
        buildSegments(folder, dark) { fileColors.getValue(it.kind) }
    }
    val center = MaterialTheme.colorScheme.surfaceContainerHighest
    val chartLabel = stringResource(R.string.storage_chart)
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .semantics { contentDescription = chartLabel },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(segments) {
                        detectTapGestures { tap ->
                            val radius = min(size.width, size.height) / 2f
                            val dx = tap.x - size.width / 2f
                            val dy = tap.y - size.height / 2f
                            val distance = hypot(dx, dy) / radius
                            if (distance < INNER) {
                                onUp()
                                return@detectTapGestures
                            }
                            val depth = ((distance - INNER) / ((1f - INNER) / LEVELS)).toInt() + 1
                            if (depth > LEVELS) return@detectTapGestures
                            val angle = (Math.toDegrees(atan2(dy, dx).toDouble()).toFloat() + 90f + 360f) % 360f
                            val hit = segments.firstOrNull { it.depth == depth && angle >= it.start && angle < it.start + it.sweep }
                                ?: return@detectTapGestures
                            if (hit.node.isDirectory) onOpen(hit.node) else onFile(hit.node)
                        }
                    },
            ) {
                val radius = size.minDimension / 2f
                val ring = radius * (1f - INNER) / LEVELS
                drawCircle(center, radius = radius * INNER - 2.dp.toPx())
                for (segment in segments) {
                    // Middle of the ring, a little narrower than it for a gap between the rings.
                    val r = radius * INNER + ring * (segment.depth - 0.5f)
                    val gap = if (segment.sweep > GAP * 3) GAP else 0f
                    drawArc(
                        color = segment.color,
                        startAngle = segment.start - 90f + gap / 2,
                        sweepAngle = segment.sweep - gap,
                        useCenter = false,
                        topLeft = Offset(size.width / 2f - r, size.height / 2f - r),
                        size = Size(r * 2, r * 2),
                        style = Stroke(width = ring - 2.dp.toPx()),
                    )
                }
            }
            Column(Modifier.fillMaxSize(INNER * 0.9f), verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    label ?: folder.displayName().ifEmpty { "/" },
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Text(formatSize(folder.size), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                if (folder.parent != null) {
                    Text(
                        stringResource(R.string.storage_chart_up),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

private fun buildSegments(folder: SizeNode, dark: Boolean, fileColor: (SizeNode) -> Color): List<Segment> {
    val out = ArrayList<Segment>()
    fun add(node: SizeNode, depth: Int, start: Float, sweep: Float, hue: Float?) {
        if (node.size <= 0) return
        var angle = start
        node.children.forEachIndexed { index, child ->
            val childSweep = (sweep * child.size.toDouble() / node.size).toFloat()
            // Children are sorted by size: once one is too small, so are the rest.
            if (childSweep < MIN_SWEEP) return
            val childHue = hue ?: HUES[index % HUES.size]
            val color = if (child.isDirectory) ringColor(childHue, depth, dark) else fileColor(child)
            out += Segment(child, depth, angle, childSweep, color)
            if (child.isDirectory && depth < LEVELS) add(child, depth + 1, angle, childSweep, childHue)
            angle += childSweep
        }
    }
    add(folder, 1, 0f, 360f, null)
    return out
}

private fun ringColor(hue: Float, depth: Int, dark: Boolean): Color {
    val step = depth - 1
    return if (dark) {
        Color.hsv(hue, (0.55f - step * 0.12f).coerceAtLeast(0.2f), (0.80f - step * 0.10f).coerceAtLeast(0.4f))
    } else {
        Color.hsv(hue, (0.60f - step * 0.17f).coerceAtLeast(0.15f), (0.82f + step * 0.06f).coerceAtMost(1f))
    }
}
