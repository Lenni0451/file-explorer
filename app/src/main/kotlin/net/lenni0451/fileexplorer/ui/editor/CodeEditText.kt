package net.lenni0451.fileexplorer.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.method.KeyListener
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** One change of the text: [before] at [start] was replaced by [after]. */
class TextEdit(val start: Int, val before: String, var after: String, val time: Long)

/**
 * Undo/redo history of an editor. Typing (or deleting) character by character in one place within a short
 * time is merged into one step. Kept outside of the view so it survives rotation.
 */
class EditHistory(private val limit: Int = 1000) {
    private val edits = ArrayList<TextEdit>()

    /** Number of edits that are applied; the ones after it can be redone. */
    var position = 0
        private set

    /** [position] at the last load or save. Null if that state was dropped from the history. */
    var savedPosition: Int? = 0
        private set

    /** Changes with every edit, undo and redo; tells whether the text is still the one a save started with. */
    var revision = 0L
        private set

    val canUndo get() = position > 0
    val canRedo get() = position < edits.size
    val isDirty get() = savedPosition != position

    fun record(start: Int, before: String, after: String) {
        if (before.isEmpty() && after.isEmpty()) return
        revision++
        val now = System.currentTimeMillis()
        // Anything that could be redone is gone now; so is the saved state, if it was among it.
        if (position < edits.size) {
            edits.subList(position, edits.size).clear()
            if ((savedPosition ?: -1) > position) savedPosition = null
        }
        val last = edits.lastOrNull()
        val merge = last != null && position == edits.size && savedPosition != position && now - last.time < MERGE_MS &&
            before.isEmpty() && last.before.isEmpty() && after.length == 1 && after != "\n" &&
            start == last.start + last.after.length
        if (merge) {
            last!!.after += after
            edits[edits.lastIndex] = TextEdit(last.start, last.before, last.after, now)
            return
        }
        edits += TextEdit(start, before, after, now)
        position = edits.size
        if (edits.size > limit) {
            edits.removeAt(0)
            position--
            savedPosition = savedPosition?.minus(1)?.takeIf { it >= 0 }
        }
    }

    fun undo(): TextEdit? = if (canUndo) edits[--position].also { revision++ } else null

    fun redo(): TextEdit? = if (canRedo) edits[position++].also { revision++ } else null

    /**
     * The text of [atRevision] was saved. If it was edited meanwhile (a slow save), the saved state may not be
     * anywhere in the history anymore (typing merges into the last step), so it stays dirty.
     */
    fun markSaved(atRevision: Long = revision) {
        savedPosition = if (atRevision == revision) position else null
    }

    fun clear() {
        revision++
        edits.clear()
        position = 0
        savedPosition = 0
    }

    private companion object {
        const val MERGE_MS = 1500L
    }
}

/**
 * The editor's text field: monospace, scrolls by itself in both directions (with fling), optional line
 * numbers in a gutter that stays in place, and records every change into [history].
 */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
class CodeEditText(context: Context, private val onChanged: () -> Unit) : EditText(context) {
    var history: EditHistory = EditHistory()

    private var applying = false
    private var pendingBefore = ""

    var lineNumbers = true
        set(value) {
            if (field == value) return
            field = value
            updateGutter()
        }

    var gutterTextColor = 0
    var gutterBackground = 0
    var gutterDivider = 0

    private val gutterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textAlign = Paint.Align.RIGHT }
    private val fillPaint = Paint()
    private var gutterWidth = 0
    private var basePadding = 0

    /** Offsets right after each `\n`, for line numbers with word wrap; rebuilt after changes. */
    private var lineStarts = IntArray(0)
    private var lineStartsValid = false

    var lockScrollAxis = false

    private val scroller = OverScroller(context)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val maxFlingVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity
    private var velocityTracker: VelocityTracker? = null
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var stoppedFling = false
    private var scrollAxis = ScrollAxis.NONE
    private var downSelectionStart = -1
    private var downSelectionEnd = -1

    private var horizontallyScrolls = false
    private var pendingText: CharSequence? = null
    private val editableKeyListener: KeyListener?

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val text = pendingText
        if (w > 0 && text != null) post { if (pendingText === text) load(text) }
    }

    init {
        typeface = Typeface.MONOSPACE
        gravity = Gravity.TOP or Gravity.START
        background = null
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        editableKeyListener = keyListener
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true
        overScrollMode = OVER_SCROLL_NEVER
        // Laying out the text is by far the slowest part with long files: simple line breaking without hyphenation
        // and a fixed direction (no bidi analysis of every line) make it many times faster.
        useFastLayout()
        textDirection = TEXT_DIRECTION_LTR
        basePadding = dp(8)
        setPadding(basePadding, basePadding, basePadding, basePadding)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                if (!applying) pendingBefore = s.subSequence(start, start + count).toString()
            }

            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                lineStartsValid = false
                if (!applying) history.record(start, pendingBefore, s.subSequence(start, start + count).toString())
            }

            override fun afterTextChanged(s: Editable) {
                updateGutter()
                onChanged()
            }
        })
    }

    private var fontSizeSp = -1
    private var readOnly: Boolean? = null

    fun setReadOnly(value: Boolean) {
        if (readOnly == value) return
        readOnly = value
        showSoftInputOnFocus = !value
        if (value) {
            keyListener = null
            // setTextIsSelectable(true) replaces the buffer via setText(); suppress TextWatcher so it doesn't mark dirty.
            applying = true
            try {
                setTextIsSelectable(true)
            } finally {
                applying = false
            }
            isCursorVisible = false
            clearFocus()
            context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        } else {
            keyListener = editableKeyListener
            isFocusable = true
            isFocusableInTouchMode = true
            isCursorVisible = true
        }
    }

    // Same values as LineBreaker's (API 29), which lint asks for.
    @SuppressLint("WrongConstant")
    private fun useFastLayout() {
        breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
        hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
    }

    fun setWordWrap(wrap: Boolean) {
        if (horizontallyScrolls == !wrap && layout != null) return
        horizontallyScrolls = !wrap
        setHorizontallyScrolling(!wrap)
        if (wrap) scrollTo(0, scrollY)
    }

    fun setFontSizeSp(sp: Int) {
        if (sp == fontSizeSp) return
        fontSizeSp = sp
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp.toFloat())
        gutterPaint.textSize = textSize * 0.85f
        updateGutter()
    }

    private var afterLoad: (() -> Unit)? = null

    /** Runs [action] once the text given to [load] is in the view (that waits for the first layout). */
    fun afterLoad(action: () -> Unit) {
        if (pendingText == null) post(action) else afterLoad = action
    }

    /** Selects [find] in line [line] (1-based), or puts the cursor at the line's start, and scrolls there. */
    fun jumpTo(line: Int, find: String?) {
        val text = text?.toString() ?: return
        var offset = 0
        var current = 1
        while (current < line) {
            val next = text.indexOf('\n', offset)
            if (next < 0) break
            offset = next + 1
            current++
        }
        val end = text.indexOf('\n', offset).let { if (it < 0) text.length else it }
        val at = find?.let { text.substring(offset, end).indexOf(it, ignoreCase = true) } ?: -1
        requestFocus()
        val start = if (at >= 0) offset + at else offset
        setSelection(start, if (at >= 0) start + find!!.length else start)
        // A third down the screen, not at its edge: the match is seen with some text around it.
        post {
            val layout = layout ?: return@post
            val top = layout.getLineTop(layout.getLineForOffset(start)) + totalPaddingTop
            val maxY = max(0, layout.height + totalPaddingTop + totalPaddingBottom - height)
            scrollTo(scrollX, (top - height / 3).coerceIn(0, maxY))
        }
    }

    /** Replaces the whole text without recording it (loading a file). */
    fun load(text: CharSequence) {
        // Laid out before the view has its width, every character would get a line of its own: millions of lines
        // for a large file, which takes many seconds (or all memory). So the text waits for the first layout.
        if (width == 0) {
            pendingText = text
            return
        }
        pendingText = null
        // The gutter's final width first: changing the padding afterwards would lay out all the text again.
        rebuildLineStarts(text)
        updateGutter()
        applying = true
        try {
            setText(text)
        } finally {
            applying = false
        }
        afterLoad?.let { action ->
            afterLoad = null
            post(action)
        }
    }

    fun undo() = history.undo()?.let { apply(it.start, it.after.length, it.before) }

    fun redo() = history.redo()?.let { apply(it.start, it.before.length, it.after) }

    private fun apply(start: Int, length: Int, replacement: String) {
        val text = text ?: return
        applying = true
        try {
            text.replace(start, (start + length).coerceAtMost(text.length), replacement)
        } finally {
            applying = false
        }
        setSelection((start + replacement.length).coerceAtMost(text.length))
        onChanged()
    }

    /** Selects [start] until [end] and scrolls there. */
    fun select(start: Int, end: Int = start) {
        val length = text?.length ?: 0
        setSelection(start.coerceIn(0, length), end.coerceIn(0, length))
        post { super.bringPointIntoView(selectionStart) }
    }

    override fun bringPointIntoView(offset: Int): Boolean {
        // In read-only mode, tapping a shorter line shouldn't snap horizontal scroll back to the left.
        if (readOnly == true) return false
        return super.bringPointIntoView(offset)
    }

    private fun updateGutter() {
        val width = if (lineNumbers) {
            val digits = max(3, logicalLineCount().toString().length)
            (gutterPaint.measureText("0") * digits).roundToInt() + dp(12)
        } else {
            0
        }
        if (width != gutterWidth) {
            gutterWidth = width
            setPadding(basePadding + width, paddingTop, paddingRight, paddingBottom)
        }
    }

    private fun logicalLineCount(): Int {
        if (!lineStartsValid) rebuildLineStarts(text ?: return 1)
        return lineStarts.size + 1
    }

    private fun rebuildLineStarts(text: CharSequence) {
        var count = 0
        for (i in 0 until text.length) if (text[i] == '\n') count++
        val starts = IntArray(count)
        var n = 0
        for (i in 0 until text.length) if (text[i] == '\n') starts[n++] = i + 1
        lineStarts = starts
        lineStartsValid = true
    }

    /** 1-based line number of the logical line containing [offset]. */
    private fun lineNumberAt(offset: Int): Int {
        var low = 0
        var high = lineStarts.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lineStarts[mid] <= offset) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return found + 2
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, scroller.currY)
            postInvalidateOnAnimation()
        } else {
            super.computeScroll()
        }
    }

    private fun maxScrollY(): Int {
        val layout = layout ?: return 0
        return max(0, layout.height + totalPaddingTop + totalPaddingBottom - height)
    }

    /** Rightmost extent of the lines currently on screen; [Layout.getWidth] is a huge constant when wrapping is off. */
    private fun maxScrollX(): Int {
        if (!horizontallyScrolls) return 0
        val layout = layout ?: return 0
        val first = layout.getLineForVertical((scrollY - totalPaddingTop).coerceAtLeast(0))
        val last = layout.getLineForVertical((scrollY + height - totalPaddingTop).coerceAtLeast(0))
        var maxRight = 0f
        for (line in first..last) {
            val right = layout.getLineRight(line)
            if (right > maxRight) maxRight = right
        }
        val available = width - totalPaddingLeft - totalPaddingRight
        return max(0, ceil(maxRight).toInt() - available)
    }

    override fun onDetachedFromWindow() {
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stoppedFling = !scroller.isFinished
                if (stoppedFling) scroller.forceFinished(true)
                activePointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                dragging = false
                scrollAxis = ScrollAxis.NONE
                downSelectionStart = selectionStart
                downSelectionEnd = selectionEnd
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
                // Stopping a fling should not place the cursor (which would reset scrollX on a shorter line).
                if (stoppedFling) return true
                return super.onTouchEvent(event)
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                val index = event.findPointerIndex(activePointerId)
                if (index < 0) return super.onTouchEvent(event)
                val x = event.getX(index)
                val y = event.getY(index)
                if (!dragging) {
                    // Long-press-and-drag word selection started in EditText: let it keep handling the drag.
                    val selecting = selectionStart != selectionEnd &&
                        (selectionStart != downSelectionStart || selectionEnd != downSelectionEnd)
                    if (selecting) return super.onTouchEvent(event)
                    val totalDx = x - downX
                    val totalDy = y - downY
                    if (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop) {
                        dragging = true
                        scrollAxis = chooseScrollAxis(totalDx, totalDy, horizontallyScrolls, lockScrollAxis)
                        // Cancel EditText's own touch handling so a scroll never turns into a cursor drag or tap.
                        if (!stoppedFling) {
                            val cancel = MotionEvent.obtain(event)
                            cancel.action = MotionEvent.ACTION_CANCEL
                            super.onTouchEvent(cancel)
                            cancel.recycle()
                        }
                        lastX = x
                        lastY = y
                        return true
                    }
                    return if (stoppedFling) true else super.onTouchEvent(event)
                }
                val dx = if (scrollAxis == ScrollAxis.VERTICAL) 0f else lastX - x
                val dy = if (scrollAxis == ScrollAxis.HORIZONTAL) 0f else lastY - y
                lastX = x
                lastY = y
                val upperX = max(scrollX, maxScrollX())
                val targetX = (scrollX + dx.roundToInt()).coerceIn(0, upperX)
                val targetY = (scrollY + dy.roundToInt()).coerceIn(0, maxScrollY())
                if (targetX != scrollX || targetY != scrollY) {
                    scrollTo(targetX, targetY)
                    awakenScrollBars()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                if (event.getPointerId(pointerIndex) == activePointerId) {
                    val next = if (pointerIndex == 0) 1 else 0
                    activePointerId = event.getPointerId(next)
                    lastX = event.getX(next)
                    lastY = event.getY(next)
                }
                return if (dragging || stoppedFling) true else super.onTouchEvent(event)
            }
            MotionEvent.ACTION_UP -> {
                velocityTracker?.addMovement(event)
                val wasDragging = dragging
                val wasStoppedFling = stoppedFling
                val axis = scrollAxis
                val pointerId = activePointerId
                val tracker = velocityTracker
                velocityTracker = null
                dragging = false
                stoppedFling = false
                scrollAxis = ScrollAxis.NONE
                activePointerId = MotionEvent.INVALID_POINTER_ID
                if (wasDragging) {
                    tracker?.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
                    val rawVx = tracker?.getXVelocity(pointerId)?.roundToInt() ?: 0
                    val rawVy = tracker?.getYVelocity(pointerId)?.roundToInt() ?: 0
                    tracker?.recycle()
                    val vx = if (axis == ScrollAxis.VERTICAL || abs(rawVx) < minFlingVelocity) 0 else -rawVx
                    val vy = if (axis == ScrollAxis.HORIZONTAL || abs(rawVy) < minFlingVelocity) 0 else -rawVy
                    if (vx != 0 || vy != 0) {
                        scroller.fling(scrollX, scrollY, vx, vy, 0, max(scrollX, maxScrollX()), 0, maxScrollY())
                        postInvalidateOnAnimation()
                    }
                    return true
                }
                tracker?.recycle()
                if (wasStoppedFling) return true
                return super.onTouchEvent(event)
            }
            MotionEvent.ACTION_CANCEL -> {
                val handled = dragging || stoppedFling
                velocityTracker?.recycle()
                velocityTracker = null
                dragging = false
                stoppedFling = false
                scrollAxis = ScrollAxis.NONE
                activePointerId = MotionEvent.INVALID_POINTER_ID
                return if (handled) true else super.onTouchEvent(event)
            }
            else -> return super.onTouchEvent(event)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!lineNumbers || gutterWidth == 0) return
        val layout = layout ?: return
        val text = text ?: return
        if (!lineStartsValid) rebuildLineStarts(text)
        val left = scrollX.toFloat()
        val top = scrollY.toFloat()
        fillPaint.color = gutterBackground
        canvas.drawRect(left, top, left + basePadding + gutterWidth - dp(4), top + height, fillPaint)
        fillPaint.color = gutterDivider
        val dividerX = left + basePadding + gutterWidth - dp(4)
        canvas.drawRect(dividerX, top, dividerX + dp(1), top + height, fillPaint)
        gutterPaint.color = gutterTextColor
        val first = layout.getLineForVertical((scrollY - totalPaddingTop).coerceAtLeast(0))
        val last = layout.getLineForVertical(scrollY + height - totalPaddingTop)
        val x = left + basePadding + gutterWidth - dp(10)
        for (line in first..last) {
            val start = layout.getLineStart(line)
            // Wrapped continuations of a line get no number.
            if (line > 0 && (start == 0 || text[start - 1] != '\n')) continue
            val y = (layout.getLineBaseline(line) + totalPaddingTop).toFloat()
            canvas.drawText(lineNumberAt(start).toString(), x, y, gutterPaint)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}

internal enum class ScrollAxis { NONE, BOTH, HORIZONTAL, VERTICAL }

/** Picks which axis a drag should scroll along once it passes touch slop. */
internal fun chooseScrollAxis(dx: Float, dy: Float, horizontallyScrolls: Boolean, lockScrollAxis: Boolean): ScrollAxis = when {
    !horizontallyScrolls -> ScrollAxis.VERTICAL
    !lockScrollAxis -> ScrollAxis.BOTH
    abs(dx) >= abs(dy) -> ScrollAxis.HORIZONTAL
    else -> ScrollAxis.VERTICAL
}
