package net.lenni0451.fileexplorer.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.OverScroller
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

    private val scroller = OverScroller(context)
    private val flinger = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            val layout = layout ?: return false
            val maxY = max(0, layout.height + totalPaddingTop + totalPaddingBottom - height)
            val maxX = if (horizontallyScrolls) max(0, layout.width + totalPaddingLeft + totalPaddingRight - width) else 0
            scroller.fling(scrollX, scrollY, -velocityX.roundToInt(), -velocityY.roundToInt(), 0, maxX, 0, maxY)
            postInvalidateOnAnimation()
            return false
        }

        override fun onDown(e: MotionEvent): Boolean {
            scroller.forceFinished(true)
            return false
        }
    })

    private var horizontallyScrolls = false
    private var pendingText: CharSequence? = null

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
            setTextIsSelectable(true)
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
        post { bringPointIntoView(selectionStart) }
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

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        flinger.onTouchEvent(event)
        return super.onTouchEvent(event)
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
