package net.lenni0451.fileexplorer.ui.pdf

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.RectF
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Toc
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.ui.common.FileShare
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

private val PAGE_GAP = 8.dp
private val HANDLE_SIZE = 22.dp
private val SCROLL_THUMB_HEIGHT = 56.dp
private val QUICK_ZOOM_SPAN = 240.dp
private val DOUBLE_TAP_SLOP = 48.dp
private const val DOUBLE_TAP_MIN_MILLIS = 40L
private const val MIN_FLING_VELOCITY = 50f

/** A request to show a place: [top]/[left] in PDF points; [reveal] scrolls only if it isn't on screen already. */
private class PdfJump(val page: Int, val top: Float?, val left: Float? = null, val reveal: Boolean = false)

/** A box to draw over a page, in PDF points. */
private class Highlight(val bounds: List<RectF>, val color: Color)

/**
 * Shows a PDF as a column of pages: pinch or double-tap to zoom, the page number and a scroll handle while
 * scrolling, search, links, text selection (long-press), a page overview and the document's table of contents.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfViewerScreen(onBack: () -> Unit, viewModel: PdfViewerViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val outline by viewModel.outline.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val lockScrollAxis by viewModel.lockScrollAxis.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val clipboard = LocalClipboard.current
    val haptics = LocalHapticFeedback.current
    val document = (state as? PdfViewerState.Ready)?.document
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = viewModel.page)
    var menu by remember { mutableStateOf(false) }
    var goTo by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var contents by rememberSaveable { mutableStateOf(false) }
    var overview by rememberSaveable { mutableStateOf(false) }
    var selection by remember { mutableStateOf<PdfSelection?>(null) }
    var jump by remember { mutableStateOf<PdfJump?>(null) }
    var selecting by remember { mutableStateOf<Job?>(null) }
    var currentPage by remember { mutableIntStateOf(viewModel.page) }
    val scope = rememberCoroutineScope()
    val textSupported = pdfTextSupported()

    fun closeSearch() {
        searching = false
        viewModel.closeSearch()
    }
    BackHandler(enabled = searching || selection != null) {
        if (selection != null) selection = null else closeSearch()
    }

    // Each match shown (typing, next, previous) is scrolled to when it isn't on screen.
    LaunchedEffect(viewModel) {
        viewModel.failures.collect { Toast.makeText(context, resources.getString(R.string.fetch_failed, it), Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(search.query, search.current, search.steps) {
        val match = search.matches.getOrNull(search.current) ?: return@LaunchedEffect
        jump = PdfJump(match.page, match.bounds.minOf { it.top }, match.bounds.minOf { it.left }, reveal = true)
    }
    val highlights = remember(search.matches, search.current) {
        val matchColor = Color(0x66FFD54F)
        val currentColor = Color(0x88FF9800)
        search.matches.withIndex().groupBy({ it.value.page }) { (i, match) ->
            Highlight(match.bounds, if (i == search.current) currentColor else matchColor)
        }
    }

    fun openLink(link: PdfLink) {
        if (link.page != null) {
            jump = PdfJump(link.page, link.top)
            return
        }
        val uri = link.uri ?: return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, resources.getString(R.string.pdf_link_failed), Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            if (searching) {
                SearchBar(
                    search = search,
                    onQuery = { viewModel.search(it, currentPage) },
                    onStep = viewModel::stepMatch,
                    onClose = ::closeSearch,
                )
            } else {
                TopAppBar(
                    title = { Text(viewModel.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    },
                    actions = {
                        if (document != null && textSupported) {
                            IconButton(onClick = { selection = null; searching = true }) {
                                Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.pdf_search))
                            }
                        }
                        if (document != null && outline.isNotEmpty()) {
                            IconButton(onClick = { contents = true }) {
                                Icon(Icons.AutoMirrored.Outlined.Toc, contentDescription = stringResource(R.string.pdf_contents))
                            }
                        }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (document != null && document.pages.size > 1) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.pdf_pages)) },
                                        leadingIcon = { Icon(Icons.Outlined.GridView, contentDescription = null) },
                                        onClick = { menu = false; overview = true },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.pdf_go_to_page)) },
                                        leadingIcon = { Icon(Icons.Outlined.Pin, contentDescription = null) },
                                        onClick = { menu = false; goTo = true },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.editor_lock_scroll_axis)) },
                                    trailingIcon = { Checkbox(checked = lockScrollAxis, onCheckedChange = null) },
                                    onClick = { viewModel.setLockScrollAxis(!lockScrollAxis) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_share)) },
                                    leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                    onClick = { menu = false; viewModel.withLocalCopy { FileShare.share(context, listOf(it)) } },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_open_with)) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                                    onClick = { menu = false; viewModel.openWith() },
                                )
                            }
                        }
                    },
                )
            }
        },
    ) { padding ->
        Box(
            Modifier
                .padding(top = padding.calculateTopPadding())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .fillMaxSize(),
        ) {
            when (val s = state) {
                PdfViewerState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is PdfViewerState.Failed -> Message(stringResource(R.string.pdf_failed, s.reason), icon = Icons.Outlined.ErrorOutline, onRetry = viewModel::retry)
                PdfViewerState.Cancelled -> Message(stringResource(R.string.download_cancelled), icon = Icons.Outlined.ErrorOutline, onRetry = viewModel::retry)
                PdfViewerState.ProtectedUnsupported -> Message(stringResource(R.string.pdf_protected_unsupported), onOpenWith = viewModel::openWith)
                is PdfViewerState.Password -> {
                    Message(stringResource(R.string.pdf_protected), onOpenWith = viewModel::openWith)
                    PasswordDialog(wrong = s.wrong, onSubmit = viewModel::submitPassword, onDismiss = onBack)
                }
                is PdfViewerState.Ready -> {
                    PdfPages(
                        document = s.document,
                        listState = listState,
                        lockScrollAxis = lockScrollAxis,
                        jump = jump,
                        highlights = highlights,
                        selection = selection,
                        takeRestore = viewModel::takeRestore,
                        onPosition = viewModel::updatePosition,
                        onPage = { viewModel.page = it; currentPage = it },
                        onTap = { page, point ->
                            if (selection != null) {
                                selection = null
                            } else {
                                scope.launch {
                                    viewModel.links(s.document, page).firstOrNull { link -> link.bounds.any { it.contains(point.x, point.y) } }
                                        ?.let(::openLink)
                                }
                            }
                        },
                        onLongPress = { page, point ->
                            if (textSupported) {
                                selecting?.cancel()
                                selecting = scope.launch {
                                    s.document.select(page, point, point)?.let {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        selection = it
                                    }
                                }
                            }
                        },
                        onSelect = { page, start, stop ->
                            if (textSupported) {
                                selecting?.cancel()
                                selecting = scope.launch { s.document.select(page, start, stop)?.let { selection = it } }
                            }
                        },
                    )
                    PageIndicator(listState, s.document.pages.size, Modifier.align(Alignment.BottomCenter))
                    selection?.let { current ->
                        SelectionBar(
                            onCopy = {
                                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(viewModel.title, current.text))) }
                                selection = null
                            },
                            onShare = {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, current.text)
                                context.startActivity(Intent.createChooser(send, null))
                                selection = null
                            },
                            onSelectPage = {
                                if (textSupported) scope.launch { s.document.selectPage(current.page)?.let { selection = it } }
                            },
                            onClose = { selection = null },
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                        )
                    }
                }
            }
        }
    }

    if (goTo && document != null) {
        GoToPageDialog(
            count = document.pages.size,
            onGo = { page -> goTo = false; scope.launch { listState.scrollToItem(page - 1) } },
            onDismiss = { goTo = false },
        )
    }
    if (contents && document != null && outline.isNotEmpty()) {
        ContentsSheet(
            outline = outline,
            currentPage = currentPage,
            onOpen = { item -> contents = false; item.page?.let { jump = PdfJump(it, item.top) } },
            onDismiss = { contents = false },
        )
    }
    if (overview && document != null) {
        PageOverview(
            document = document,
            currentPage = currentPage,
            onOpen = { page -> overview = false; jump = PdfJump(page, null) },
            onDismiss = { overview = false },
        )
    }
}

/**
 * The pages, fit to the width at zoom 1. Pinching, double-tapping or double-tap-dragging lays the visible pages out
 * live at the new width while keeping the focal point anchored to the page under the fingers and clamped within the
 * document's edges. Pages draw from a fit-to-width rendering first; once zooming and scrolling settle, the visible
 * region is rendered again at full sharpness (and kept scaled across subsequent zoom adjustments until replaced).
 */
@Composable
private fun PdfPages(
    document: PdfDocument,
    listState: LazyListState,
    lockScrollAxis: Boolean,
    jump: PdfJump?,
    highlights: Map<Int, List<Highlight>>,
    selection: PdfSelection?,
    takeRestore: () -> ReadingPosition?,
    onPosition: (ReadingPosition) -> Unit,
    onPage: (Int) -> Unit,
    onTap: (page: Int, point: PointF) -> Unit,
    onLongPress: (page: Int, point: PointF) -> Unit,
    onSelect: (page: Int, start: PointF, stop: PointF) -> Unit,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { PAGE_GAP.toPx() }
    val quickZoomSpanPx = with(density) { QUICK_ZOOM_SPAN.toPx() }
    val doubleTapSlopPx = with(density) { DOUBLE_TAP_SLOP.toPx() }
    val lockAxisState by rememberUpdatedState(lockScrollAxis)
    val selectionState by rememberUpdatedState(selection)
    val onTapState by rememberUpdatedState(onTap)
    val onLongPressState by rememberUpdatedState(onLongPress)
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        val viewportWidth = constraints.maxWidth.toFloat()
        val viewportHeight = constraints.maxHeight.toFloat()
        var zoom by rememberSaveable { mutableFloatStateOf(PDF_MIN_ZOOM) }
        var offsetX by rememberSaveable { mutableFloatStateOf(0f) }
        var pinching by remember { mutableStateOf(false) }
        var animatingZoom by remember { mutableStateOf(false) }
        val gesturing = pinching || animatingZoom
        // A selection handle is being touched or dragged: the page doesn't pan or zoom meanwhile.
        var draggingHandle by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        var fling by remember { mutableStateOf<Job?>(null) }
        var zoomAnimation by remember { mutableStateOf<Job?>(null) }

        // Pixel sizes are rounded exactly as the layout rounds them, so positions computed here match the list.
        fun pageWidth(z: Float) = pdfPageWidth(viewportWidth, z)
        fun itemHeight(index: Int, z: Float) = pdfItemHeight(viewportWidth, gapPx, document.pages[index].aspect, z)
        fun clampX(x: Float, z: Float) = clampPdfOffsetX(x, viewportWidth, z)
        fun scaleOf(index: Int) = pageWidth(zoom).toFloat() / document.pages[index].width

        /** The page under [at] (in the list's coordinates) and the point on it in PDF points. */
        fun hit(at: Offset): Pair<Int, PointF>? {
            val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { at.y >= it.offset && at.y < it.offset + it.size } ?: return null
            val scale = scaleOf(item.index)
            val x = (at.x + offsetX) / scale
            val y = (at.y - item.offset) / scale
            val size = document.pages[item.index]
            if (x < 0 || x > size.width || y > size.height) return null
            return item.index to PointF(x, y)
        }

        fun stopListScroll() {
            if (listState.isScrollInProgress) {
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    listState.scroll(MutatePriority.UserInput) { }
                }
            }
        }

        LaunchedEffect(document) {
            val position = takeRestore() ?: return@LaunchedEffect
            zoom = position.zoom.coerceIn(PDF_MIN_ZOOM, PDF_MAX_ZOOM)
            offsetX = clampX(position.offsetX * pageWidth(zoom), zoom)
            val page = position.page.coerceIn(0, document.pages.size - 1)
            listState.scrollToItem(page, (position.pageOffset * itemHeight(page, zoom)).roundToInt())
        }

        LaunchedEffect(jump) {
            val target = jump ?: return@LaunchedEffect
            val page = target.page.coerceIn(0, document.pages.size - 1)
            val scale = scaleOf(page)
            if (target.reveal && target.top != null) {
                val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == page }
                val y = item?.let { it.offset + target.top * scale }
                val x = target.left?.let { it * scale - offsetX }
                val xVisible = x == null || x in 0f..viewportWidth * 0.9f
                if (y != null && y in viewportHeight * 0.1f..viewportHeight * 0.8f && xVisible) return@LaunchedEffect
            }
            if (target.left != null && zoom > PDF_MIN_ZOOM) offsetX = clampX(target.left * scale - viewportWidth * 0.2f, zoom)
            // A match a little below the top edge, a link target or chapter right at it.
            val margin = if (target.reveal) viewportHeight * 0.3f else gapPx
            val y = target.top?.let { it * scale - margin } ?: 0f
            listState.scrollToItem(page, y.coerceAtLeast(0f).roundToInt())
        }

        LaunchedEffect(listState, document) {
            snapshotFlow {
                // The page across the middle of the screen is the one being read.
                val info = listState.layoutInfo
                val middle = info.viewportEndOffset / 2
                info.visibleItemsInfo.firstOrNull { it.offset <= middle && it.offset + it.size > middle }?.index
                    ?: listState.firstVisibleItemIndex
            }.collect(onPage)
        }
        LaunchedEffect(listState, document) {
            snapshotFlow {
                if (gesturing) return@snapshotFlow null
                val first = listState.firstVisibleItemIndex
                ReadingPosition(
                    page = first,
                    pageOffset = listState.firstVisibleItemScrollOffset.toFloat() / itemHeight(first, zoom),
                    zoom = zoom,
                    offsetX = offsetX / pageWidth(zoom),
                )
            }.filterNotNull().collect(onPosition)
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                // Pinch-to-zoom, two-finger pan, double-tap-drag quick-zoom, and zoomed-in horizontal pan.
                // Handled in Initial pass so multi-touch and axis-locked horizontal drags pre-empt vertical list scrolling.
                .pointerInput(document, viewportWidth, viewportHeight) {
                    val touchSlop = viewConfiguration.touchSlop
                    var lastTapUpMillis = 0L
                    var lastTapUpPosition = Offset.Zero
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        fling?.cancel()
                        zoomAnimation?.cancel()

                        val dt = down.uptimeMillis - lastTapUpMillis
                        val isSecondTap = !draggingHandle && selectionState == null &&
                            dt in DOUBLE_TAP_MIN_MILLIS..viewConfiguration.doubleTapTimeoutMillis &&
                            (down.position - lastTapUpPosition).getDistance() <= doubleTapSlopPx
                        if (isSecondTap) lastTapUpMillis = 0L

                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var hadMultiTouch = false
                        var quickZooming = false
                        var quickZoomLastY = down.position.y
                        var movedPastSlop = false
                        var slopConsumedX = false
                        // 0 = undecided, 1 = horizontal, 2 = vertical (used when lockAxisState is on).
                        var lockedAxis = 0
                        var postPinchAnchor: Offset? = null
                        var postPinchPanning = false
                        var subpixelY = 0f
                        var expectedPage = listState.firstVisibleItemIndex
                        var expectedScroll = listState.firstVisibleItemScrollOffset

                        fun applyStep(zoomChange: Float, prevCentroid: Offset, currCentroid: Offset) {
                            val curPage = listState.firstVisibleItemIndex
                            val curScroll = listState.firstVisibleItemScrollOffset
                            if (curPage != expectedPage || curScroll != expectedScroll) subpixelY = 0f
                            val next = stepPdfZoom(
                                current = PdfZoomPlacement(zoom, offsetX, curPage, curScroll, subpixelY),
                                zoomChange = zoomChange,
                                prevCentroid = prevCentroid,
                                currCentroid = currCentroid,
                                viewportWidth = viewportWidth,
                                viewportHeight = viewportHeight,
                                gapPx = gapPx,
                                pageCount = document.pages.size,
                                aspectOf = { document.pages[it].aspect },
                            )
                            zoom = next.zoom
                            offsetX = next.offsetX
                            subpixelY = next.subpixelY
                            expectedPage = next.page
                            expectedScroll = next.scrollOffset
                            listState.requestScrollToItem(next.page, next.scrollOffset)
                        }

                        var lastEventChanges = emptyList<PointerInputChange>()
                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                lastEventChanges = event.changes
                                val pressedCount = event.changes.count { it.pressed }
                                if (draggingHandle) {
                                    movedPastSlop = true
                                } else if (pressedCount >= 2) {
                                    if (!hadMultiTouch) {
                                        hadMultiTouch = true
                                        quickZooming = false
                                        pinching = true
                                        stopListScroll()
                                        expectedPage = listState.firstVisibleItemIndex
                                        expectedScroll = listState.firstVisibleItemScrollOffset
                                        subpixelY = 0f
                                    }
                                    postPinchAnchor = null
                                    postPinchPanning = false
                                    calculateMultiTouchStep(event.changes)?.let { step ->
                                        applyStep(step.zoomChange, step.prevCentroid, step.currCentroid)
                                    }
                                    event.changes.forEach { it.consume() }
                                } else if (hadMultiTouch) {
                                    // Keep consuming after one finger lifts so a trailing finger doesn't trigger a stray list scroll/fling.
                                    val active = event.changes.firstOrNull { it.pressed }
                                    if (active != null) {
                                        val anchor = postPinchAnchor
                                        if (anchor == null) {
                                            postPinchAnchor = active.position
                                        } else {
                                            if (!postPinchPanning && (active.position - anchor).getDistance() > touchSlop) {
                                                postPinchPanning = true
                                            }
                                            if (postPinchPanning && active.previousPressed) {
                                                applyStep(1f, active.previousPosition, active.position)
                                            }
                                        }
                                    }
                                    event.changes.forEach { it.consume() }
                                } else {
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change != null && change.pressed) {
                                        val dx = change.position.x - down.position.x
                                        val dy = change.position.y - down.position.y
                                        if (!movedPastSlop && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                                            movedPastSlop = true
                                            if (isSecondTap && abs(dy) > abs(dx)) {
                                                quickZooming = true
                                                pinching = true
                                                stopListScroll()
                                                expectedPage = listState.firstVisibleItemIndex
                                                expectedScroll = listState.firstVisibleItemScrollOffset
                                                subpixelY = 0f
                                                quickZoomLastY = down.position.y + sign(dy) * touchSlop
                                            }
                                        }
                                        if (quickZooming) {
                                            val deltaY = change.position.y - quickZoomLastY
                                            quickZoomLastY = change.position.y
                                            if (deltaY != 0f && quickZoomSpanPx > 0f) {
                                                applyStep(2f.pow(deltaY / quickZoomSpanPx), down.position, down.position)
                                            }
                                            change.consume()
                                        } else if (movedPastSlop && zoom > PDF_MIN_ZOOM) {
                                            if (lockAxisState) {
                                                if (lockedAxis == 0) {
                                                    lockedAxis = if (abs(dx) >= abs(dy)) 1 else 2
                                                }
                                                if (lockedAxis == 1) {
                                                    val stepDx = if (!slopConsumedX) {
                                                        slopConsumedX = true
                                                        dx - sign(dx) * touchSlop
                                                    } else {
                                                        change.positionChangeIgnoreConsumed().x
                                                    }
                                                    offsetX = clampX(offsetX - stepDx, zoom)
                                                    tracker.addPosition(change.uptimeMillis, change.position)
                                                    change.consume()
                                                }
                                            } else {
                                                val stepDx = if (!slopConsumedX) {
                                                    slopConsumedX = true
                                                    if (abs(dx) > touchSlop) dx - sign(dx) * touchSlop else 0f
                                                } else {
                                                    change.positionChangeIgnoreConsumed().x
                                                }
                                                offsetX = clampX(offsetX - stepDx, zoom)
                                                tracker.addPosition(change.uptimeMillis, change.position)
                                            }
                                        }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            pinching = false
                        }

                        val up = lastEventChanges.firstOrNull { it.id == down.id }
                        if (!hadMultiTouch && !quickZooming && !movedPastSlop && !draggingHandle && !isSecondTap &&
                            up != null && !up.isConsumed && up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
                        ) {
                            lastTapUpMillis = up.uptimeMillis
                            lastTapUpPosition = up.position
                        }

                        if (!hadMultiTouch && !quickZooming && !draggingHandle && movedPastSlop &&
                            zoom > PDF_MIN_ZOOM && (!lockAxisState || lockedAxis == 1)
                        ) {
                            val velocity = tracker.calculateVelocity().x
                            if (abs(velocity) >= MIN_FLING_VELOCITY) {
                                fling = scope.launch {
                                    AnimationState(initialValue = offsetX, initialVelocity = -velocity)
                                        .animateDecay(exponentialDecay()) {
                                            val clamped = clampX(value, zoom)
                                            offsetX = clamped
                                            if (clamped != value) cancelAnimation()
                                        }
                                }
                            }
                        }
                    }
                }
                .pointerInput(document, viewportWidth, viewportHeight) {
                    detectTapGestures(
                        onTap = { at -> hit(at)?.let { (page, point) -> onTapState(page, point) } },
                        onLongPress = { at -> hit(at)?.let { (page, point) -> onLongPressState(page, point) } },
                        onDoubleTap = { at ->
                            fling?.cancel()
                            zoomAnimation?.cancel()
                            stopListScroll()
                            val target = if (zoom > PDF_MIN_ZOOM * 1.05f) PDF_MIN_ZOOM else PDF_DOUBLE_TAP_ZOOM
                            val plan = planPdfZoomAnimation(
                                start = PdfZoomPlacement(
                                    zoom = zoom,
                                    offsetX = offsetX,
                                    page = listState.firstVisibleItemIndex,
                                    scrollOffset = listState.firstVisibleItemScrollOffset,
                                ),
                                targetZoom = target,
                                focus = at,
                                viewportWidth = viewportWidth,
                                viewportHeight = viewportHeight,
                                gapPx = gapPx,
                                pageCount = document.pages.size,
                                aspectOf = { document.pages[it].aspect },
                            )
                            zoomAnimation = scope.launch {
                                animatingZoom = true
                                try {
                                    Animatable(plan.startZoom).animateTo(plan.targetZoom) {
                                        val next = plan.at(value)
                                        zoom = next.zoom
                                        offsetX = next.offsetX
                                        listState.requestScrollToItem(next.page, next.scrollOffset)
                                    }
                                } finally {
                                    animatingZoom = false
                                }
                            }
                        },
                    )
                },
        ) {
            items(document.pages.size) { index ->
                PdfPage(
                    document = document,
                    index = index,
                    pageWidth = pageWidth(zoom),
                    baseWidth = pageWidth(PDF_MIN_ZOOM),
                    gap = pdfPageGap(gapPx, zoom),
                    offsetX = offsetX,
                    viewport = IntSize(viewportWidth.toInt(), viewportHeight.toInt()),
                    sharpen = zoom > PDF_MIN_ZOOM && !gesturing,
                    highlights = highlights[index].orEmpty(),
                    selection = selection?.takeIf { it.page == index },
                    onHandleDrag = { draggingHandle = it },
                    onSelect = { start, stop -> onSelect(index, start, stop) },
                )
            }
        }

        if (document.pages.size > 2) {
            ScrollHandle(
                listState = listState,
                count = document.pages.size,
                itemHeight = { itemHeight(it, zoom) },
                viewportHeight = viewportHeight,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

/** A region rendered at full sharpness, and the page width it was rendered for. */
private class Detail(val bitmap: Bitmap, val at: IntOffset, val pageWidth: Int)

@Composable
private fun PdfPage(
    document: PdfDocument,
    index: Int,
    pageWidth: Int,
    baseWidth: Int,
    gap: Int,
    offsetX: Float,
    viewport: IntSize,
    sharpen: Boolean,
    highlights: List<Highlight>,
    selection: PdfSelection?,
    onHandleDrag: (Boolean) -> Unit,
    onSelect: (start: PointF, stop: PointF) -> Unit,
) {
    val size = document.pages[index]
    val pageHeight = pdfPageHeight(pageWidth, size.aspect)
    val scale = pageWidth.toFloat() / size.width
    var base by remember(index, baseWidth) { mutableStateOf(document.cachedPage(index, baseWidth)) }
    LaunchedEffect(index, baseWidth) {
        if (base == null) base = document.renderPage(index, baseWidth)
    }
    var detail by remember(index) { mutableStateOf<Detail?>(null) }
    var top by remember { mutableFloatStateOf(0f) }

    if (sharpen) {
        LaunchedEffect(index, pageWidth) {
            snapshotFlow {
                // What of the page is on screen, in the page's pixels.
                val left = offsetX.roundToInt().coerceIn(0, pageWidth)
                val right = min(pageWidth, left + viewport.width)
                val visibleTop = (-top).roundToInt().coerceIn(0, pageHeight)
                val visibleBottom = (viewport.height - top).roundToInt().coerceIn(0, pageHeight)
                if (right > left && visibleBottom > visibleTop) listOf(left, visibleTop, right - left, visibleBottom - visibleTop) else null
            }.collectLatest { region ->
                if (region == null) return@collectLatest
                val shown = detail
                if (shown != null && shown.pageWidth == pageWidth && shown.at.x <= region[0] && shown.at.y <= region[1] &&
                    shown.at.x + shown.bitmap.width >= region[0] + region[2] && shown.at.y + shown.bitmap.height >= region[1] + region[3]
                ) {
                    return@collectLatest
                }
                // Only once scrolling stops: rendering takes longer than a frame.
                delay(SHARPEN_DELAY_MILLIS)
                val bitmap = document.renderRegion(index, pageWidth, region[0], region[1], region[2], region[3]) ?: return@collectLatest
                detail = Detail(bitmap, IntOffset(region[0], region[1]), pageWidth)
            }
        }
    } else if (pageWidth <= baseWidth && detail != null) {
        detail = null
    }

    val pageColor = Color.White
    val selectionColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
    Box(
        Modifier
            .fillMaxWidth()
            .requiredHeight(with(LocalDensity.current) { (pageHeight + gap).toDp() })
            .onGloballyPositioned { top = it.positionInParent().y }
            .drawBehind {
                translate(left = -offsetX) {
                    val pageSize = IntSize(pageWidth, pageHeight)
                    val bitmap = base
                    if (bitmap != null) {
                        drawImage(bitmap.asImageBitmap(), dstSize = pageSize, filterQuality = FilterQuality.Medium)
                    } else {
                        drawRect(pageColor, size = Size(pageWidth.toFloat(), pageHeight.toFloat()))
                    }
                    detail?.let {
                        if (it.pageWidth == pageWidth) {
                            drawImage(it.bitmap.asImageBitmap(), dstOffset = it.at)
                        } else {
                            val (dstOffset, dstSize) = scalePdfDetailBounds(
                                at = it.at,
                                size = IntSize(it.bitmap.width, it.bitmap.height),
                                sourcePageWidth = it.pageWidth,
                                targetPageWidth = pageWidth,
                            )
                            drawImage(it.bitmap.asImageBitmap(), dstOffset = dstOffset, dstSize = dstSize, filterQuality = FilterQuality.Medium)
                        }
                    }
                    highlights.forEach { drawBoxes(it.bounds, scale, it.color) }
                    selection?.let { drawBoxes(it.bounds, scale, selectionColor) }
                }
            },
    ) {
        if (selection != null && selection.bounds.isNotEmpty()) {
            val first = selection.bounds.first()
            val last = selection.bounds.last()
            // Each handle sits below the end of the selection it moves; dragging it picks the text half a line up.
            SelectionHandle(
                anchor = Offset(first.left * scale - offsetX, first.bottom * scale),
                lineHeight = first.height() * scale,
                onDrag = { at -> onSelect(PointF((at.x + offsetX) / scale, at.y / scale), PointF(last.right - 0.5f, last.centerY())) },
                onActive = onHandleDrag,
            )
            SelectionHandle(
                anchor = Offset(last.right * scale - offsetX, last.bottom * scale),
                lineHeight = last.height() * scale,
                onDrag = { at -> onSelect(PointF(first.left + 0.5f, first.centerY()), PointF((at.x + offsetX) / scale, at.y / scale)) },
                onActive = onHandleDrag,
            )
        }
    }
}

private fun DrawScope.drawBoxes(bounds: List<RectF>, scale: Float, color: Color) {
    bounds.forEach { r ->
        drawRect(color, topLeft = Offset(r.left * scale, r.top * scale), size = Size(r.width() * scale, r.height() * scale))
    }
}

/** A round handle at [anchor] (the page's pixels on screen); [onDrag] gets the point it selects up to. */
@Composable
private fun SelectionHandle(anchor: Offset, lineHeight: Float, onDrag: (Offset) -> Unit, onActive: (Boolean) -> Unit) {
    val density = LocalDensity.current
    val sizePx = with(density) { HANDLE_SIZE.toPx() }
    var dragged by remember { mutableStateOf<Offset?>(null) }
    val at = dragged ?: anchor
    val currentAnchor by rememberUpdatedState(anchor)
    val currentLineHeight by rememberUpdatedState(lineHeight)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnActive by rememberUpdatedState(onActive)
    Box(
        Modifier
            .offset { IntOffset((at.x - sizePx / 2).roundToInt(), at.y.roundToInt()) }
            .size(HANDLE_SIZE)
            .pointerInput(Unit) {
                // Flag active right on touch-down so parent Initial-pass axis-lock/pan never steals handle drags.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    currentOnActive(true)
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                    } finally {
                        currentOnActive(false)
                    }
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { dragged = currentAnchor; currentOnActive(true) },
                    onDragEnd = { dragged = null; currentOnActive(false) },
                    onDragCancel = { dragged = null; currentOnActive(false) },
                ) { change, amount ->
                    change.consume()
                    val next = (dragged ?: currentAnchor) + amount
                    dragged = next
                    currentOnDrag(Offset(next.x, next.y - currentLineHeight / 2))
                }
            }
            .background(MaterialTheme.colorScheme.primary, CircleShape),
    )
}

/**
 * A handle at the right edge while scrolling; dragging it moves through the whole document. Its position is the
 * share of the document above the screen, from the pages' heights at the current zoom.
 */
@Composable
private fun ScrollHandle(
    listState: LazyListState,
    count: Int,
    itemHeight: (Int) -> Int,
    viewportHeight: Float,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val thumbPx = with(density) { SCROLL_THUMB_HEIGHT.toPx() }
    val heights = remember(count, itemHeight(0), itemHeight(count - 1)) { IntArray(count) { itemHeight(it) } }
    val tops = remember(heights) { LongArray(count + 1).also { for (i in 0 until count) it[i + 1] = it[i] + heights[i] } }
    val scrollable = max(1L, tops[count] - viewportHeight.toLong())
    val track = viewportHeight - thumbPx
    var visible by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val fraction by remember(tops) {
        androidx.compose.runtime.derivedStateOf {
            val first = listState.firstVisibleItemIndex.coerceIn(0, count - 1)
            ((tops[first] + listState.firstVisibleItemScrollOffset).toFloat() / scrollable).coerceIn(0f, 1f)
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to dragging }.collectLatest { (scrolling, held) ->
            if (scrolling || held) {
                visible = true
            } else {
                delay(HANDLE_MILLIS)
                visible = false
            }
        }
    }
    val scope = rememberCoroutineScope()
    val description = stringResource(R.string.pdf_scroll_handle)

    fun scrollTo(y: Float) {
        val target = ((y / track).coerceIn(0f, 1f) * scrollable).toLong()
        var index = tops.indexOfLast { it <= target }.coerceIn(0, count - 1)
        if (index >= count) index = count - 1
        scope.launch { listState.scrollToItem(index, (target - tops[index]).toInt()) }
    }

    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        var dragY by remember { mutableFloatStateOf(0f) }
        Box(
            Modifier
                .offset { IntOffset(0, (fraction * track).roundToInt()) }
                .padding(end = 4.dp)
                .size(width = 28.dp, height = SCROLL_THUMB_HEIGHT)
                .semantics { contentDescription = description }
                .pointerInput(tops) {
                    detectDragGestures(
                        onDragStart = { dragging = true; dragY = fraction * track },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, amount ->
                        change.consume()
                        dragY = (dragY + amount.y).coerceIn(0f, track)
                        scrollTo(dragY)
                    }
                },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier
                    .width(if (dragging) 10.dp else 6.dp)
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = if (dragging) 1f else 0.7f), RoundedCornerShape(50)),
            )
        }
    }
}

private const val SHARPEN_DELAY_MILLIS = 120L
private const val HANDLE_MILLIS = 1500L

/** "3 / 12", shown while scrolling and for a moment after. */
@Composable
private fun PageIndicator(listState: LazyListState, count: Int, modifier: Modifier) {
    var visible by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(1) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }.collectLatest {
            val info = listState.layoutInfo
            val middle = info.viewportEndOffset / 2
            page = (info.visibleItemsInfo.firstOrNull { it.offset <= middle && it.offset + it.size > middle }?.index
                ?: listState.firstVisibleItemIndex) + 1
            visible = true
            delay(INDICATOR_MILLIS)
            visible = false
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 16.dp),
    ) {
        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f)) {
            Text(
                stringResource(R.string.pdf_page_of, page, count),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

private const val INDICATOR_MILLIS = 1500L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(search: SearchState, onQuery: (String) -> Unit, onStep: (Int) -> Unit, onClose: () -> Unit) {
    // Kept here, not in the view model's state: a field fed back asynchronously loses fast keystrokes.
    var text by rememberSaveable { mutableStateOf(search.query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
            }
        },
        title = {
            TextField(
                value = text,
                onValueChange = { text = it; onQuery(it) },
                placeholder = { Text(stringResource(R.string.pdf_search_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onStep(1) }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        actions = {
            val count = search.matches.size
            when {
                search.query.isBlank() -> Unit
                count == 0 && search.running -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                count == 0 -> Text(stringResource(R.string.pdf_search_none), style = MaterialTheme.typography.labelLarge)
                else -> Text(
                    stringResource(R.string.pdf_search_count, search.current + 1, count) + if (search.running) "+" else "",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            IconButton(onClick = { onStep(-1) }, enabled = search.matches.isNotEmpty()) {
                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = stringResource(R.string.pdf_search_previous))
            }
            IconButton(onClick = { onStep(1) }, enabled = search.matches.isNotEmpty()) {
                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.pdf_search_next))
            }
        },
    )
}

@Composable
private fun SelectionBar(onCopy: () -> Unit, onShare: () -> Unit, onSelectPage: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(50), tonalElevation = 6.dp, shadowElevation = 6.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCopy) { Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.action_copy)) }
            IconButton(onClick = onShare) { Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.action_share)) }
            IconButton(onClick = onSelectPage) { Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.pdf_select_page)) }
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close)) }
        }
    }
}

/** An outline entry as a row: [key] is its path of indices, [depth] its indentation. */
private class OutlineRow(val item: OutlineItem, val key: String, val depth: Int)

/** The table of contents; entries with children expand and collapse, the current chapter is marked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContentsSheet(outline: List<OutlineItem>, currentPage: Int, onOpen: (OutlineItem) -> Unit, onDismiss: () -> Unit) {
    // A single top entry (often the document's title) starts open, so the chapters show right away.
    var expanded by rememberSaveable { mutableStateOf(if (outline.size == 1) setOf("0") else emptySet()) }
    val rows = remember(outline, expanded) {
        buildList {
            fun add(items: List<OutlineItem>, prefix: String, depth: Int) {
                items.forEachIndexed { i, item ->
                    val key = if (prefix.isEmpty()) "$i" else "$prefix/$i"
                    add(OutlineRow(item, key, depth))
                    if (key in expanded) add(item.children, key, depth + 1)
                }
            }
            add(outline, "", 0)
        }
    }
    // The last entry starting at or before the page being read.
    val current = rows.indexOfLast { it.item.page != null && it.item.page <= currentPage }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = max(0, current - 2))
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            stringResource(R.string.pdf_contents),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        LazyColumn(state = listState, modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
            items(rows, key = { it.key }) { row ->
                val isCurrent = rows.indexOf(row) == current
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = row.item.page != null) { onOpen(row.item) }
                        .background(if (isCurrent) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .padding(start = 12.dp + 20.dp * row.depth.coerceAtMost(6), end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (row.item.children.isNotEmpty()) {
                        val open = row.key in expanded
                        IconButton(onClick = { expanded = if (open) expanded - row.key else expanded + row.key }) {
                            Icon(
                                if (open) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowRight,
                                contentDescription = stringResource(if (open) R.string.pdf_collapse else R.string.pdf_expand),
                            )
                        }
                    } else {
                        Spacer(Modifier.size(48.dp))
                    }
                    Text(
                        row.item.title,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(vertical = 12.dp),
                    )
                    row.item.page?.let {
                        Text(
                            stringResource(R.string.pdf_contents_page, it + 1),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

/** All pages as thumbnails; tapping one goes there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PageOverview(document: PdfDocument, currentPage: Int, onOpen: (Int) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.pdf_pages)) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close))
                        }
                    },
                )
            },
        ) { padding ->
            val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = currentPage)
            Box(Modifier.padding(padding).fillMaxSize()) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(THUMBNAIL_WIDTH),
                    state = gridState,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                ) {
                    items(document.pages.size) { index ->
                        PageThumbnail(document, index, current = index == currentPage, onClick = { onOpen(index) })
                    }
                }
            }
        }
    }
}

private val THUMBNAIL_WIDTH = 104.dp

@Composable
private fun PageThumbnail(document: PdfDocument, index: Int, current: Boolean, onClick: () -> Unit) {
    val description = stringResource(R.string.pdf_page_number, index + 1)
    Column(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f / document.pages[index].aspect)) {
            val width = constraints.maxWidth
            var bitmap by remember(index, width) { mutableStateOf(document.cachedThumbnail(index, width)) }
            LaunchedEffect(index, width) {
                if (bitmap == null) bitmap = document.renderThumbnail(index, width)
            }
            val border = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
            Box(
                Modifier
                    .fillMaxSize()
                    .border(if (current) 3.dp else 1.dp, border)
                    .drawBehind {
                        val image = bitmap
                        if (image != null) {
                            drawImage(image.asImageBitmap(), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                        } else {
                            drawRect(Color.White)
                        }
                    },
            )
        }
        Text(
            "${index + 1}",
            style = MaterialTheme.typography.labelMedium,
            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun Message(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Outlined.Lock, onRetry: (() -> Unit)? = null, onOpenWith: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(48.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        onRetry?.let { Button(onClick = it) { Text(stringResource(R.string.action_retry)) } }
        onOpenWith?.let { Button(onClick = it) { Text(stringResource(R.string.action_open_with)) } }
    }
}

@Composable
private fun PasswordDialog(wrong: Boolean, onSubmit: (String) -> Unit, onDismiss: () -> Unit) {
    var password by rememberSaveable(wrong) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(wrong) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_password_title)) },
        text = {
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.archive_password)) },
                isError = wrong,
                supportingText = if (wrong) ({ Text(stringResource(R.string.archive_password_wrong)) }) else null,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (password.isNotEmpty()) onSubmit(password) }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onSubmit(password) }, enabled = password.isNotEmpty()) { Text(stringResource(R.string.action_open)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun GoToPageDialog(count: Int, onGo: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val page = text.toIntOrNull()?.takeIf { it in 1..count }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_go_to_page)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { v -> text = v.filter(Char::isDigit).take(6) },
                label = { Text(stringResource(R.string.pdf_page_range, count)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { page?.let(onGo) }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { page?.let(onGo) }, enabled = page != null) { Text(stringResource(R.string.pdf_go)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
