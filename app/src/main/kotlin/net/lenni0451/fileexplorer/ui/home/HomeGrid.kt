package net.lenni0451.fileexplorer.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.unit.toOffset
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.model.HomeCategory
import net.lenni0451.fileexplorer.core.model.HomeLayout
import net.lenni0451.fileexplorer.core.model.HomeSection
import net.lenni0451.fileexplorer.core.model.ResolvedCategory
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

/** A row of the editable list behind the grid: a category's title or one of its entries. */
internal sealed interface HomeRow {
    val key: String

    data class Header(val category: HomeCategory) : HomeRow {
        override val key: String get() = HEADER + category.id
    }

    data class Entry(val itemKey: String) : HomeRow {
        override val key: String get() = itemKey
    }

    /** An empty spot of an empty category while editing: something to drop an entry on. */
    data class Slot(val categoryId: String, val index: Int) : HomeRow {
        override val key: String get() = "$SLOT$categoryId:$index"
    }
}

/**
 * Keeps the item [key] at [top] (pixels below the start of the content) once the grid shows something else than [from].
 * [leading] is the number of the screen's own items in front of the rows.
 */
private class Anchor(val key: String, val top: Int, val leading: Int, val from: List<HomeRow>)

internal const val HEADER = "cat:"
private const val SLOT = "slot:"

/** The entry being dragged: where the finger is (in the grid's viewport) and how its picture follows it. */
private class EntryDrag(private val grid: LazyGridState) {
    var key by mutableStateOf<String?>(null)
        private set
    var settlingKey by mutableStateOf<String?>(null)
        private set

    private var finger by mutableStateOf(Offset.Zero)
    private var grab = Offset.Zero
    private var start = Offset.Zero
    private val settling = Animatable(Offset.Zero, Offset.VectorConverter)

    // The last move: no other one until the finger has gone a bit further, and never onto the same target twice in
    // a row. Moving changes what is under the finger, and that alone must not move anything again.
    private var movedAt = Offset.Unspecified
    private var lastTarget: DropTarget? = null

    private fun info(key: String) = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    fun start(key: String, position: Offset) {
        val item = info(key) ?: return
        grab = position
        finger = item.offset.toOffset() + position
        start = finger
        movedAt = Offset.Unspecified
        lastTarget = null
        settlingKey = null
        this.key = key
    }

    fun move(amount: Offset) {
        finger += amount
    }

    /** Where the finger points now, if something should move. */
    fun target(rows: List<HomeRow>, minTravel: Float): DropTarget? {
        val dragged = key ?: return null
        // Picking an entry up must not move anything by itself.
        val since = if (movedAt.isSpecified) movedAt else start
        if ((finger - since).getDistance() < minTravel) return null
        val placed = grid.layoutInfo.visibleItemsInfo.mapNotNull { item ->
            (item.key as? String)?.let { PlacedRow(it, Rect(item.offset.toOffset(), item.size.toSize())) }
        }
        val target = dropTarget(rows, placed, dragged, finger)
        if (target == null) lastTarget = null
        return target?.takeIf { it != lastTarget }
    }

    fun movedTo(target: DropTarget) {
        movedAt = finger
        lastTarget = target
    }

    /** How hard to scroll: -1 (up, at the very edge) to 1, 0 away from the edges. */
    fun edgeScroll(edge: Float, minTravel: Float): Float {
        if (key == null || (finger - start).getDistance() < minTravel) return 0f
        val top = grid.layoutInfo.viewportStartOffset + grid.layoutInfo.beforeContentPadding
        val bottom = grid.layoutInfo.viewportEndOffset - grid.layoutInfo.afterContentPadding
        val into = when {
            finger.y < top + edge -> finger.y - (top + edge)
            finger.y > bottom - edge -> finger.y - (bottom - edge)
            else -> 0f
        }
        return (into / edge).coerceIn(-1f, 1f)
    }

    /** Lets go; returns where the picture is relative to its place. */
    fun release(): Offset {
        val from = key?.let(::offsetOf) ?: Offset.Zero
        settlingKey = key
        key = null
        return from
    }

    /** Glides the released entry into its place. */
    suspend fun settle(released: String, from: Offset) {
        settling.snapTo(from)
        settling.animateTo(Offset.Zero)
        if (settlingKey == released) settlingKey = null
    }

    fun offsetOf(item: String): Offset = when (item) {
        key -> info(item)?.let { finger - grab - it.offset.toOffset() } ?: Offset.Zero
        settlingKey -> settling.value
        else -> Offset.Zero
    }
}

private fun List<ResolvedCategory>.toRows(): List<HomeRow> =
    flatMap { (category, items) -> listOf(HomeRow.Header(category)) + items.map(HomeRow::Entry) }

private fun List<HomeRow>.toOrder(): List<Pair<String, List<String>>> {
    val order = mutableListOf<Pair<String, MutableList<String>>>()
    for (row in this) {
        when (row) {
            is HomeRow.Header -> order += row.category.id to mutableListOf()
            is HomeRow.Entry -> order.lastOrNull()?.second?.add(row.itemKey)
            is HomeRow.Slot -> {}
        }
    }
    return order
}

/** The rows with the row [from] moved to where [to] is; null if that would put an entry before every category. */
internal fun List<HomeRow>.movedRow(from: String, to: String): List<HomeRow>? {
    if (to.startsWith(SLOT)) {
        // Into an empty category: right after its title.
        val categoryId = to.removePrefix(SLOT).substringBeforeLast(':')
        val row = firstOrNull { it.key == from } ?: return null
        val rest = this - row
        val header = rest.indexOfFirst { it is HomeRow.Header && it.category.id == categoryId }
        if (header < 0) return null
        return rest.toMutableList().apply { add(header + 1, row) }
    }
    val fromIndex = indexOfFirst { it.key == from }
    val toIndex = indexOfFirst { it.key == to }
    if (fromIndex < 0 || toIndex < 0) return null
    if (toIndex == 0) return null
    return toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
}

/** The rows with category [from] (title and entries) moved to where category [to] is. */
private fun List<HomeRow>.movedCategory(from: String, to: String): List<HomeRow> {
    val blocks = mutableListOf<MutableList<HomeRow>>()
    for (row in this) if (row is HomeRow.Header || blocks.isEmpty()) blocks += mutableListOf(row) else blocks.last() += row
    val fromIndex = blocks.indexOfFirst { it.first().key == from }
    val toIndex = blocks.indexOfFirst { it.first().key == to }
    if (fromIndex < 0 || toIndex < 0) return this
    blocks.add(toIndex, blocks.removeAt(fromIndex))
    return blocks.flatten()
}

/**
 * The home screen's entries in their categories. With [editable], it works like a launcher: a long press on an entry
 * starts editing and drags it (to another place or category); while editing, entries have a remove badge, each
 * category title has a handle to move it and buttons to add entries, rename and delete it, and new categories can be added at the end.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeGrid(
    layout: HomeLayout,
    items: Map<HomeSection, List<HomeItem>>,
    editable: Boolean,
    editing: Boolean,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel,
    header: LazyGridScope.() -> Unit,
) {
    val available = remember(items) { items.mapValues { (_, list) -> list.map(HomeItem::key) } }
    val byKey = remember(items) { items.values.flatten().associateBy(HomeItem::key) }
    val resolved = remember(layout, available) { layout.resolve(available) }
    // One state object for good: the drag handles keep the callbacks they were created with, so a state replaced
    // when the layout changes would leave them saving an outdated order.
    var rows by remember { mutableStateOf(resolved.toRows()) }
    var rowsFor by remember { mutableStateOf(resolved) }
    if (rowsFor != resolved) {
        rowsFor = resolved
        rows = resolved.toRows()
    }
    val currentAvailable by rememberUpdatedState(available)
    var draggingCategory by remember { mutableStateOf<String?>(null) }
    var moved by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val gridState = rememberLazyGridState()
    // Categories are moved with the reorder library, entries by [EntryDrag].
    val reorder = rememberReorderableLazyGridState(gridState) { from, to ->
        val fromKey = from.key as? String ?: return@rememberReorderableLazyGridState
        val toKey = to.key as? String ?: return@rememberReorderableLazyGridState
        if (draggingCategory == null || !toKey.startsWith(HEADER)) return@rememberReorderableLazyGridState
        rows = rows.movedCategory(fromKey, toKey)
        moved = true
        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }
    val commit = { viewModel.arrange(currentAvailable, rows.toOrder()) }
    val minTravel = with(LocalDensity.current) { 16.dp.toPx() }
    val scrollEdge = with(LocalDensity.current) { 72.dp.toPx() }
    // Per second, at the very edge; less further in.
    val scrollSpeed = with(LocalDensity.current) { 600.dp.toPx() }
    val drag = remember(gridState) { EntryDrag(gridState) }
    val settle = rememberCoroutineScope()
    val moveDragged = {
        drag.target(rows, minTravel)?.let { target ->
            rows.dropped(drag.key!!, target)?.let {
                // The grid follows its first visible item when that one moves; the screen has to stay where it is.
                gridState.requestScrollToItem(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset)
                rows = it
                moved = true
                drag.movedTo(target)
                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            }
        }
    }
    // Scrolls while an entry is held near the top or bottom, once it was moved at all.
    LaunchedEffect(drag.key) {
        var last = withFrameNanos { it }
        while (drag.key != null) {
            val now = withFrameNanos { it }
            val distance = drag.edgeScroll(scrollEdge, minTravel) * scrollSpeed * (now - last) / 1e9f
            last = now
            if (distance != 0f && gridState.scrollBy(distance) != 0f) moveDragged()
        }
    }

    var addTo by remember { mutableStateOf<HomeCategory?>(null) }
    var rename by remember { mutableStateOf<HomeCategory?>(null) }
    var newCategory by remember { mutableStateOf(false) }
    var deleteCategory by remember { mutableStateOf<Pair<HomeCategory, Int>?>(null) }

    // What the grid shows: while a category is dragged only the titles (so it moves past whole categories), while
    // editing everything (empty categories too, each with its "+"), otherwise the categories that have entries.
    val filled = remember(rows) {
        rows.toOrder().filter { it.second.isNotEmpty() }.mapTo(HashSet()) { it.first }
    }
    val columns by remember { derivedStateOf { gridState.layoutInfo.maxSpan.coerceAtLeast(1) } }
    val cells: List<HomeRow> = remember(rows, editing, draggingCategory, filled, columns) {
        buildList {
            for (row in rows) {
                when (row) {
                    is HomeRow.Header -> if (editing || row.category.id in filled) {
                        add(row)
                        if (editing && draggingCategory == null && row.category.id !in filled) {
                            repeat(columns) { add(HomeRow.Slot(row.category.id, it)) }
                        }
                    }
                    is HomeRow.Entry -> if (draggingCategory == null && row.itemKey in byKey) add(row)
                    is HomeRow.Slot -> {}
                }
            }
        }
    }

    // Starting to edit adds empty categories, and dragging a category hides all entries. Either would pull the
    // content away from under the finger, so the held item is scrolled back to where it was.
    var anchor by remember { mutableStateOf<Anchor?>(null) }
    // While a category is dragged: empty room above, so that its title can stay where it was although hardly
    // anything is left above it (and room below for the same reason, at the end of the list).
    var roomAbove by remember { mutableIntStateOf(0) }
    // The drag handles keep the callbacks they were created with: what those read has to be state.
    val currentCells by rememberUpdatedState(cells)
    val currentEditing by rememberUpdatedState(editing)
    val hold = hold@{ key: String ->
        val info = gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return@hold
        val index = currentCells.indexOfFirst { it.key == key }
        if (index < 0) return@hold
        val room = if (draggingCategory != null) 1 else 0
        anchor = Anchor(key, info.offset.y, info.index - index - room, currentCells)
    }
    // After the composition that changed the cells and before they are measured, so no frame shows them unscrolled.
    SideEffect {
        val held = anchor ?: return@SideEffect
        if (held.from === cells) return@SideEffect
        anchor = null
        val index = cells.indexOfFirst { it.key == held.key }
        if (index < 0) return@SideEffect
        val room = if (draggingCategory != null) 1 else 0
        gridState.requestScrollToItem((held.leading + room + index).coerceAtLeast(0), -held.top)
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        state = gridState,
        modifier = modifier,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        header()
        if (draggingCategory != null) {
            item(key = "roomAbove", span = { GridItemSpan(maxLineSpan) }) {
                Spacer(Modifier.height(with(LocalDensity.current) { roomAbove.toDp() }))
            }
        }
        items(
            cells,
            key = { it.key },
            span = { cell ->
                val full = when (cell) {
                    is HomeRow.Header -> true
                    is HomeRow.Entry -> byKey[cell.itemKey]?.fullRow == true
                    is HomeRow.Slot -> false
                }
                GridItemSpan(if (full) maxLineSpan else 1)
            },
        ) { cell ->
            // Only while editing do entries glide to new places. Otherwise everything that loads after the first
            // frame (the layout, bookmarks, connections, storage cards) would make the entries slide around on start.
            val animation = if (editing) Modifier.animateItem() else Modifier
            when (cell) {
                is HomeRow.Header -> ReorderableItem(reorder, key = cell.key, enabled = editable, animateItemModifier = animation) {
                    val title = cell.category.displayTitle()
                    if (editing) {
                        CategoryTitle(
                            title = title,
                            modifier = Modifier.draggableHandle(
                                onDragStarted = {
                                    hold(cell.key)
                                    roomAbove = anchor?.top?.coerceAtLeast(0) ?: 0
                                    draggingCategory = cell.key
                                    moved = false
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onDragStopped = {
                                    hold(cell.key)
                                    draggingCategory = null
                                    if (moved) commit()
                                },
                            ),
                            onAdd = { addTo = cell.category },
                            onRename = { rename = cell.category },
                            onDelete = {
                                val count = rows.toOrder().firstOrNull { it.first == cell.category.id }?.second?.count { it in byKey } ?: 0
                                if (count == 0) viewModel.deleteCategory(available, cell.category.id)
                                else deleteCategory = cell.category to count
                            },
                        )
                    } else {
                        SectionTitle(title)
                    }
                }
                is HomeRow.Entry -> {
                    val item = byKey[cell.itemKey] ?: return@items
                    if (!editable) {
                        HomeItemView(item, onLongClick = item.onMenu)
                        return@items
                    }
                    val dragged = drag.key == cell.key
                    val lifted = dragged || drag.settlingKey == cell.key
                    val scale by animateFloatAsState(if (dragged) 1.06f else 1f, label = "drag")
                    val currentItem by rememberUpdatedState(item)
                    // Where the item's content (which takes the touches) sits within its cell.
                    val spot = remember { arrayOfNulls<LayoutCoordinates>(2) }
                    // The dragged item follows the finger; the others glide out of its way. The whole cell moves: the
                    // modifier given to the item sits inside its card.
                    Box(
                        (if (lifted) Modifier.zIndex(1f) else animation)
                            .graphicsLayer {
                                val offset = drag.offsetOf(cell.key)
                                translationX = offset.x
                                translationY = offset.y
                                scaleX = scale
                                scaleY = scale
                            }
                            .onPlaced { spot[0] = it },
                    ) {
                        HomeItemView(
                            item,
                            modifier = Modifier
                                .onPlaced { spot[1] = it }
                                .pointerInput(cell.key) {
                                    // Kept for as long as the entry is: what it reads has to be state.
                                    val stop = {
                                        if (drag.key == cell.key) {
                                            val from = drag.release()
                                            settle.launch { drag.settle(cell.key, from) }
                                            // A long press that didn't move anything opens the entry's menu, if it has one.
                                            if (moved) commit() else currentItem.onMenu?.invoke()
                                        }
                                    }
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { position ->
                                            moved = false
                                            if (!currentEditing) hold(cell.key)
                                            val outer = spot[0]
                                            val inner = spot[1]
                                            val inset = if (outer != null && inner != null) outer.localPositionOf(inner, Offset.Zero) else Offset.Zero
                                            drag.start(cell.key, inset + position)
                                            viewModel.setEditing(true)
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            // Measured inside the lifted (slightly enlarged) cell.
                                            drag.move(amount * scale)
                                            moveDragged()
                                        },
                                        onDragEnd = stop,
                                        onDragCancel = stop,
                                    )
                                },
                            onClick = if (editing) item.onMenu ?: {} else item.onClick,
                            onRemove = if (editing) {
                                { viewModel.removeEntry(available, item.key) }
                            } else null,
                        )
                    }
                }
                is HomeRow.Slot -> Box(animation) {
                    EmptySlot()
                }
            }
        }
        if (editing && draggingCategory == null) {
            item(key = "newCategory", span = { GridItemSpan(maxLineSpan) }) {
                OutlinedButton(onClick = { newCategory = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.home_new_category))
                }
            }
        }
        // While editing, room below the end: otherwise a row coming or going near the end would shift the whole
        // screen. A category being dragged needs more of it.
        if (editing) {
            item(key = "roomBelow", span = { GridItemSpan(maxLineSpan) }) {
                val window = LocalWindowInfo.current.containerDpSize.height
                Spacer(Modifier.height(if (draggingCategory != null) window else window / 2))
            }
        }
    }

    addTo?.let { category ->
        val off = items.values.flatten().filter { it.key in layout.removed }
        ModalBottomSheet(onDismissRequest = { addTo = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Text(
                stringResource(R.string.home_add_to, category.displayTitle()),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            if (off.isEmpty()) {
                Text(
                    stringResource(R.string.home_add_nothing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                )
            }
            LazyColumn {
                items(off, key = { it.key }) { item ->
                    ListItem(
                        modifier = Modifier.clickable {
                            viewModel.addEntry(available, item.key, category.id)
                            addTo = null
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        leadingContent = { Icon(item.icon, contentDescription = null, tint = item.tint) },
                        headlineContent = { Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = item.subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    rename?.let { category ->
        CategoryNameDialog(
            title = stringResource(R.string.home_rename_category),
            initial = category.displayTitle(),
            allowBlank = category.section != null,
            onConfirm = { viewModel.renameCategory(available, category.id, it); rename = null },
            onDismiss = { rename = null },
        )
    }
    if (newCategory) {
        CategoryNameDialog(
            title = stringResource(R.string.home_new_category),
            initial = "",
            allowBlank = false,
            onConfirm = { viewModel.addCategory(available, it.trim()); newCategory = false },
            onDismiss = { newCategory = false },
        )
    }
    deleteCategory?.let { (category, count) ->
        AlertDialog(
            onDismissRequest = { deleteCategory = null },
            title = { Text(stringResource(R.string.home_delete_category_title, category.displayTitle())) },
            text = { Text(pluralStringResource(R.plurals.home_delete_category_text, count, count)) },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteCategory(available, category.id); deleteCategory = null }) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = { TextButton(onClick = { deleteCategory = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun HomeCategory.displayTitle(): String = title ?: section?.let { stringResource(it.label) }.orEmpty()

/** A free spot in an empty category. */
@Composable
private fun EmptySlot() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(72.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium),
    )
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = TITLE_PADDING),
    )
}

/**
 * A category's title while editing: a handle to move it, its name (tap to rename), add, rename and delete.
 * [modifier] goes on the drag handle.
 *
 * It is exactly as tall as [SectionTitle], with the name at the same height: otherwise everything below would move
 * when editing starts. The buttons are taller than that and reach into the space around the title.
 */
@Suppress("ModifierParameter")
@Composable
private fun CategoryTitle(title: String, modifier: Modifier, onAdd: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        // Only takes up the height of a title.
        Box(Modifier.alpha(0f).clearAndSetSemantics {}) { SectionTitle(title.take(1)) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.matchParentSize().padding(top = TITLE_PADDING).wrapContentHeight(unbounded = true),
        ) {
            Icon(
                Icons.Outlined.DragIndicator,
                contentDescription = stringResource(R.string.home_move_category),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = modifier.size(40.dp).padding(8.dp),
            )
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).clickable(onClick = onRename).padding(vertical = 8.dp),
            )
            IconButton(onClick = onAdd) {
                Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.home_add_to, title))
            }
            IconButton(onClick = onRename) {
                Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.home_rename_category))
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.home_delete_category))
            }
        }
    }
}

private val TITLE_PADDING = 12.dp

/** Name of a category. [allowBlank]: an empty name gives a built-in category its default name back. */
@Composable
private fun CategoryNameDialog(title: String, initial: String, allowBlank: Boolean, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val valid = allowBlank || value.text.isNotBlank()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(stringResource(R.string.home_category_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (valid) onConfirm(value.text) }),
                    modifier = Modifier.focusRequester(focus),
                )
                if (allowBlank) {
                    Text(
                        stringResource(R.string.home_category_name_default),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(value.text) }, enabled = valid) { Text(stringResource(R.string.action_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
