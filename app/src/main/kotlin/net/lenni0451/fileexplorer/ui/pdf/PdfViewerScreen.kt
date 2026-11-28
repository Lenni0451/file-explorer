package net.lenni0451.fileexplorer.ui.pdf

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.ui.common.FileShare
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 6f
private const val DOUBLE_TAP_ZOOM = 2.5f
private val PAGE_GAP = 8.dp

/** Shows a PDF as a column of pages: pinch or double-tap to zoom, the page number while scrolling. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfViewerScreen(onBack: () -> Unit, viewModel: PdfViewerViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val document = (state as? PdfViewerState.Ready)?.document
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = viewModel.page)
    var menu by remember { mutableStateOf(false) }
    var goTo by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(viewModel.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.withLocalCopy { FileShare.share(context, listOf(it)) } }) {
                        Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.action_share))
                    }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (document != null && document.pages.size > 1) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.pdf_go_to_page)) },
                                    leadingIcon = { Icon(Icons.Outlined.Pin, contentDescription = null) },
                                    onClick = { menu = false; goTo = true },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_open_with)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                                onClick = { menu = false; viewModel.openWith() },
                            )
                        }
                    }
                },
            )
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
                PdfViewerState.ProtectedUnsupported -> Message(stringResource(R.string.pdf_protected_unsupported), onOpenWith = viewModel::openWith)
                is PdfViewerState.Password -> {
                    Message(stringResource(R.string.pdf_protected), onOpenWith = viewModel::openWith)
                    PasswordDialog(wrong = s.wrong, onSubmit = viewModel::submitPassword, onDismiss = onBack)
                }
                is PdfViewerState.Ready -> {
                    PdfPages(s.document, listState, onPage = { viewModel.page = it })
                    PageIndicator(listState, s.document.pages.size, Modifier.align(Alignment.BottomCenter))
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
}

/**
 * The pages, fit to the width at zoom 1. A pinch scales the drawn column first (cheap, every frame) and lays the
 * pages out at the new size when it ends, keeping the point between the fingers in place. Pages are drawn from a
 * fit-to-width rendering; when zoomed in, the part on screen is rendered again at full sharpness.
 */
@Composable
private fun PdfPages(document: PdfDocument, listState: LazyListState, onPage: (Int) -> Unit) {
    val gapPx = with(LocalDensity.current) { PAGE_GAP.toPx() }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        val viewportWidth = constraints.maxWidth.toFloat()
        val viewportHeight = constraints.maxHeight.toFloat()
        var zoom by rememberSaveable { mutableFloatStateOf(1f) }
        var offsetX by rememberSaveable { mutableFloatStateOf(0f) }
        // A pinch in progress: its scale, the point it scales around and how far the fingers moved meanwhile.
        var pinch by remember { mutableFloatStateOf(1f) }
        var origin by remember { mutableStateOf(Offset.Zero) }
        var pan by remember { mutableStateOf(Offset.Zero) }
        var gesturing by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        var fling by remember { mutableStateOf<Job?>(null) }

        // Pixel sizes are rounded exactly as the layout rounds them, so positions computed here match the list.
        fun pageWidth(z: Float) = (viewportWidth * z).roundToInt()
        fun itemHeight(index: Int, z: Float) =
            (pageWidth(z) * document.pages[index].aspect).roundToInt() + (gapPx * z).roundToInt()
        fun clampX(x: Float, z: Float) = x.coerceIn(0f, max(0f, pageWidth(z) - viewportWidth))

        /** Lays the pages out at the pinch's scale, with what was under the fingers staying there. */
        fun commit() {
            val newZoom = (zoom * pinch).coerceIn(MIN_ZOOM, MAX_ZOOM)
            val factor = newZoom / zoom
            val first = listState.firstVisibleItemIndex
            var top = listState.firstVisibleItemScrollOffset.toFloat()
            for (i in 0 until first) top += itemHeight(i, zoom)
            var newTop = max(0f, (top + origin.y) * factor - origin.y - pan.y)
            val newX = clampX((offsetX + origin.x) * factor - origin.x - pan.x, newZoom)
            var index = 0
            while (index < document.pages.size - 1 && newTop >= itemHeight(index, newZoom)) {
                newTop -= itemHeight(index, newZoom)
                index++
            }
            zoom = newZoom
            offsetX = newX
            pinch = 1f
            pan = Offset.Zero
            listState.requestScrollToItem(index, newTop.roundToInt())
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

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                // Two fingers zoom; seen before the list, so it doesn't scroll at the same time.
                .pointerInput(document) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var pinching = false
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                if (!pinching) {
                                    pinching = true
                                    gesturing = true
                                    fling?.cancel()
                                    origin = event.calculateCentroid(useCurrent = true)
                                }
                                pinch = (pinch * event.calculateZoom()).coerceIn(MIN_ZOOM / zoom, MAX_ZOOM / zoom)
                                pan += event.calculatePan()
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                        if (pinching) {
                            commit()
                            gesturing = false
                        }
                    }
                }
                // One finger moves a zoomed-in page sideways; the list itself only scrolls up and down.
                .pointerInput(document) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        fling?.cancel()
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var multi = false
                        do {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } > 1) multi = true
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!multi && zoom > MIN_ZOOM) {
                                offsetX = clampX(offsetX - change.positionChangeIgnoreConsumed().x, zoom)
                                tracker.addPosition(change.uptimeMillis, change.position)
                            }
                        } while (event.changes.any { it.pressed })
                        if (!multi && zoom > MIN_ZOOM) {
                            val velocity = tracker.calculateVelocity().x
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
                .pointerInput(document) {
                    detectTapGestures(onDoubleTap = { at ->
                        scope.launch {
                            val target = if (zoom > MIN_ZOOM * 1.05f) MIN_ZOOM else DOUBLE_TAP_ZOOM
                            origin = at
                            gesturing = true
                            val animation = Animatable(1f)
                            animation.animateTo(target / zoom) { pinch = value }
                            commit()
                            gesturing = false
                        }
                    })
                }
                .graphicsLayer {
                    scaleX = pinch
                    scaleY = pinch
                    transformOrigin = TransformOrigin(
                        if (size.width > 0) origin.x / size.width else 0f,
                        if (size.height > 0) origin.y / size.height else 0f,
                    )
                    translationX = pan.x
                    translationY = pan.y
                },
        ) {
            items(document.pages.size) { index ->
                PdfPage(
                    document = document,
                    index = index,
                    pageWidth = pageWidth(zoom),
                    baseWidth = pageWidth(1f),
                    gap = (gapPx * zoom).roundToInt(),
                    offsetX = offsetX,
                    viewport = IntSize(viewportWidth.toInt(), viewportHeight.toInt()),
                    sharpen = zoom > MIN_ZOOM && !gesturing,
                )
            }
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
) {
    val pageHeight = (pageWidth * document.pages[index].aspect).roundToInt()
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
    } else if (detail != null && detail?.pageWidth != pageWidth) {
        detail = null
    }

    val pageColor = Color.White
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
                        drawImage(bitmap.asImageBitmap(), dstSize = pageSize, filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium)
                    } else {
                        drawRect(pageColor, size = androidx.compose.ui.geometry.Size(pageWidth.toFloat(), pageHeight.toFloat()))
                    }
                    detail?.takeIf { it.pageWidth == pageWidth }?.let {
                        drawImage(it.bitmap.asImageBitmap(), dstOffset = it.at)
                    }
                }
            },
    )
}

private const val SHARPEN_DELAY_MILLIS = 120L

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
