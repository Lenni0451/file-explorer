package net.lenni0451.fileexplorer.ui.pdf

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.Inflater
import kotlin.math.max
import kotlin.math.min

/** An entry of a document's table of contents; [page] is null for entries that lead nowhere in this document. */
data class OutlineItem(
    val title: String,
    val page: Int?,
    /** Where on the page it points, in PDF points from the top, when the entry says so. */
    val top: Float?,
    val children: List<OutlineItem> = emptyList(),
)

/** A rectangle on a page in PDF points, from the page's top left corner (as the renderer measures). */
data class PageRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
}

/** A link annotation: it goes to [page] (and [top]) in this document or to [uri]. */
data class PageLink(val rect: PageRect, val page: Int?, val top: Float?, val uri: String?)

/**
 * Reads what the platform's renderer doesn't expose (or not on every Android version): the outline (bookmarks)
 * and the link annotations of the pages. Only what these need is parsed: the cross-reference table or stream
 * (falling back to scanning the file for objects when it is broken), object streams, the page tree and
 * destinations. Encrypted documents give nothing, their strings are encrypted. Not thread-safe.
 */
class PdfStructure(private val data: ByteBuffer) {
    private val size = data.limit()
    private val offsets = HashMap<Int, Long>()

    /** Object number to (object stream number, index within it). */
    private val compressed = HashMap<Int, Pair<Int, Int>>()
    private val objectStreams = HashMap<Int, Map<Int, Any?>>()
    private val cache = HashMap<Int, Any?>()
    private var trailer: Map<String, Any?> = emptyMap()
    private var root: Map<String, Any?>? = null

    /** Page object numbers to their index. */
    private val pageIndex = HashMap<Int, Int>()

    /** Page dictionaries, and each page's visible box (crop or media box, inherited) as left and top edge. */
    private val pageDicts = ArrayList<Map<String, Any?>>()
    private val boxes = ArrayList<Pair<Float, Float>?>()
    private val linkCache = HashMap<Int, List<PageLink>>()

    init {
        runCatching {
            if (!readXref()) scanObjects()
            if (trailer["Encrypt"] == null) {
                root = dict(trailer["Root"]) ?: findCatalog()
                collectPages(dict(root?.get("Pages")), null, HashSet(), 0)
            }
        }
    }

    /** The table of contents; empty when the document has none. */
    fun outline(): List<OutlineItem> = runCatching {
        val outlines = dict(root?.get("Outlines")) ?: return emptyList()
        items(outlines["First"], HashSet(), 0)
    }.getOrDefault(emptyList())

    /** The links on page [index]. */
    fun links(index: Int): List<PageLink> = linkCache.getOrPut(index) {
        runCatching { readLinks(index) }.getOrDefault(emptyList())
    }

    private fun readLinks(index: Int): List<PageLink> {
        val page = pageDicts.getOrNull(index) ?: return emptyList()
        val (boxLeft, boxTop) = boxes.getOrNull(index) ?: return emptyList()
        val annotations = resolve(page["Annots"]) as? List<*> ?: return emptyList()
        return annotations.mapNotNull { ref ->
            val annotation = dict(ref) ?: return@mapNotNull null
            if (resolve(annotation["Subtype"]) != Name("Link")) return@mapNotNull null
            val r = (resolve(annotation["Rect"]) as? List<*>)?.mapNotNull { (resolve(it) as? Number)?.toFloat() }
            if (r == null || r.size != 4) return@mapNotNull null
            val rect = PageRect(min(r[0], r[2]) - boxLeft, boxTop - max(r[1], r[3]), max(r[0], r[2]) - boxLeft, boxTop - min(r[1], r[3]))
            val action = dict(annotation["A"])
            if (action != null && resolve(action["S"]) == Name("URI")) {
                val uri = (resolve(action["URI"]) as? ByteArray)?.let { String(it, Charsets.UTF_8).trim() }
                return@mapNotNull uri?.takeIf { it.isNotEmpty() }?.let { PageLink(rect, null, null, it) }
            }
            val (target, top) = destination(annotation)
            target?.let { PageLink(rect, it, top, null) }
        }
    }

    private fun items(first: Any?, visited: MutableSet<Int>, depth: Int): List<OutlineItem> {
        if (depth > MAX_DEPTH) return emptyList()
        val result = ArrayList<OutlineItem>()
        var next = first
        while (next is Ref && visited.add(next.num) && result.size < MAX_ITEMS) {
            val item = dict(next) ?: break
            val (page, top) = destination(item)
            result += OutlineItem(
                title = text(resolve(item["Title"])).trim(),
                page = page,
                top = top,
                children = items(item["First"], visited, depth + 1),
            )
            next = item["Next"]
        }
        return result
    }

    /**
     * The page index and top (in points from the page's top) of an outline item's or link's /Dest or GoTo action.
     * Destinations count up from the bottom of the page; the viewer counts down from its top.
     */
    private fun destination(item: Map<String, Any?>): Pair<Int?, Float?> {
        var dest = resolve(item["Dest"])
        if (dest == null) {
            val action = dict(item["A"])
            if (action != null && resolve(action["S"]) == Name("GoTo")) dest = resolve(action["D"])
        }
        if (dest is Name || dest is ByteArray) dest = namedDestination(dest)
        if (dest is Map<*, *>) dest = resolve(dest["D"])
        val array = dest as? List<*> ?: return null to null
        val page = when (val target = array.firstOrNull()) {
            is Ref -> pageIndex[target.num]
            is Number -> target.toInt().takeIf { it in boxes.indices } // meant for other documents, but some writers use it here too
            else -> null
        }
        val kind = resolve(array.getOrNull(1)) as? Name
        val y = when (kind?.value) {
            "XYZ" -> resolve(array.getOrNull(3)) as? Number
            "FitH", "FitBH" -> resolve(array.getOrNull(2)) as? Number
            "FitR" -> resolve(array.getOrNull(5)) as? Number
            else -> null
        }
        val pageTop = page?.let { boxes.getOrNull(it)?.second }
        return page to if (y != null && pageTop != null) (pageTop - y.toFloat()).coerceAtLeast(0f) else null
    }

    private fun namedDestination(name: Any): Any? {
        if (name is Name) return dict(root?.get("Dests"))?.get(name.value)?.let(::resolve)
        val key = String(name as ByteArray, Charsets.ISO_8859_1)
        val tree = dict(dict(root?.get("Names"))?.get("Dests")) ?: return null
        return lookupName(tree, key, 0)
    }

    private fun lookupName(node: Map<String, Any?>, key: String, depth: Int): Any? {
        if (depth > MAX_DEPTH) return null
        (resolve(node["Names"]) as? List<*>)?.let { names ->
            for (i in 0 until names.size - 1 step 2) {
                val k = resolve(names[i]) as? ByteArray ?: continue
                if (String(k, Charsets.ISO_8859_1) == key) return resolve(names[i + 1])
            }
        }
        (resolve(node["Kids"]) as? List<*>)?.forEach { kid ->
            val child = dict(kid) ?: return@forEach
            val limits = resolve(child["Limits"]) as? List<*>
            if (limits != null && limits.size == 2) {
                val low = (resolve(limits[0]) as? ByteArray)?.let { String(it, Charsets.ISO_8859_1) }
                val high = (resolve(limits[1]) as? ByteArray)?.let { String(it, Charsets.ISO_8859_1) }
                if (low != null && high != null && (key < low || key > high)) return@forEach
            }
            lookupName(child, key, depth + 1)?.let { return it }
        }
        return null
    }

    /** Walks the page tree in order, with the visible box inherited from parent nodes. */
    private fun collectPages(node: Map<String, Any?>?, inherited: Pair<Float, Float>?, visited: MutableSet<Int>, depth: Int) {
        if (node == null || depth > MAX_DEPTH) return
        val nodeBox = box(node) ?: inherited
        val kids = resolve(node["Kids"]) as? List<*> ?: return
        for (kid in kids) {
            val ref = kid as? Ref ?: continue
            if (!visited.add(ref.num)) continue
            val child = dict(ref) ?: continue
            if (child["Kids"] != null && resolve(child["Type"]) != Name("Page")) {
                collectPages(child, nodeBox, visited, depth + 1)
            } else {
                pageIndex[ref.num] = pageDicts.size
                pageDicts += child
                boxes += box(child) ?: nodeBox
            }
        }
    }

    /** The left and top edge of a node's crop box (or media box). */
    private fun box(node: Map<String, Any?>): Pair<Float, Float>? {
        val box = (resolve(node["CropBox"]) ?: resolve(node["MediaBox"])) as? List<*> ?: return null
        val v = box.mapNotNull { (resolve(it) as? Number)?.toFloat() }
        if (v.size != 4) return null
        return min(v[0], v[2]) to max(v[1], v[3])
    }

    private fun findCatalog(): Map<String, Any?>? = (offsets.keys + compressed.keys).sorted().asReversed().firstNotNullOfOrNull { num ->
        (runCatching { obj(num) }.getOrNull() as? Map<*, *>)?.takeIf { it["Type"] == Name("Catalog") }?.let {
            @Suppress("UNCHECKED_CAST")
            it as Map<String, Any?>
        }
    }

    // --- Cross-reference ---

    private fun readXref(): Boolean = runCatching {
        val tail = maxOf(0, size - 1024)
        val at = lastIndexOf("startxref".toByteArray(), tail).takeIf { it >= 0 } ?: return false
        val lexer = Lexer(at + 9)
        var position = (lexer.next() as? Number)?.toLong() ?: return false
        val seen = HashSet<Long>()
        while (position in 0 until size && seen.add(position)) {
            val dict = if (startsWith(position.toInt(), "xref")) xrefTable(position.toInt()) else xrefStream(position.toInt())
            if (trailer.isEmpty()) trailer = dict
            (dict["XRefStm"] as? Number)?.let { runCatching { xrefStream(it.toInt()) } }
            position = (dict["Prev"] as? Number)?.toLong() ?: break
        }
        trailer["Root"] != null && (offsets.isNotEmpty() || compressed.isNotEmpty())
    }.getOrDefault(false)

    private fun xrefTable(at: Int): Map<String, Any?> {
        val lexer = Lexer(at + 4)
        while (true) {
            val start = lexer.next()
            if (start == Keyword("trailer")) break
            val count = lexer.next() as Number
            var num = (start as Number).toInt()
            repeat(count.toInt()) {
                val offset = (lexer.next() as Number).toLong()
                lexer.next() // generation
                val kind = lexer.next()
                if (kind == Keyword("n") && num !in offsets && num !in compressed && offset > 0) offsets[num] = offset
                num++
            }
        }
        @Suppress("UNCHECKED_CAST")
        return lexer.value() as Map<String, Any?>
    }

    private fun xrefStream(at: Int): Map<String, Any?> {
        val lexer = Lexer(at)
        lexer.next(); lexer.next(); lexer.next() // "n g obj"
        val stream = lexer.value() as Stream
        val dict = stream.dict
        val widths = (dict["W"] as List<*>).map { (it as Number).toInt() }
        val bytes = streamData(stream)
        val index = (dict["Index"] as? List<*>)?.map { (it as Number).toInt() } ?: listOf(0, (dict["Size"] as Number).toInt())
        val row = widths.sum()
        var pos = 0
        for (section in index.indices step 2) {
            var num = index[section]
            repeat(index[section + 1]) {
                if (pos + row > bytes.size) return dict
                var p = pos
                fun field(width: Int, default: Long): Long {
                    if (width == 0) return default
                    var v = 0L
                    repeat(width) { v = (v shl 8) or (bytes[p++].toLong() and 0xFF) }
                    return v
                }
                val type = field(widths[0], 1)
                val second = field(widths[1], 0)
                val third = field(widths[2], 0)
                if (num !in offsets && num !in compressed) {
                    when (type) {
                        1L -> offsets[num] = second
                        2L -> compressed[num] = second.toInt() to third.toInt()
                    }
                }
                pos += row
                num++
            }
        }
        return dict
    }

    /** Last resort for a broken cross-reference: every "n g obj" in the file, later ones replacing earlier ones. */
    private fun scanObjects() {
        offsets.clear()
        compressed.clear()
        cache.clear()
        var i = 0
        while (i < size - 3) {
            if (byte(i) == 'o'.code && byte(i + 1) == 'b'.code && byte(i + 2) == 'j'.code && (i + 3 >= size || isDelimiterOrSpace(byte(i + 3)))) {
                // Back over "<num> <gen> ".
                var j = i - 1
                while (j >= 0 && isSpace(byte(j))) j--
                while (j >= 0 && isDigit(byte(j))) j--
                while (j >= 0 && isSpace(byte(j))) j--
                val numEnd = j + 1
                while (j >= 0 && isDigit(byte(j))) j--
                if (numEnd > j + 1) {
                    val num = String(ByteArray(numEnd - j - 1) { byte(j + 1 + it).toByte() }).toIntOrNull()
                    if (num != null) offsets[num] = (j + 1).toLong()
                }
            }
            if (startsWith(i, "trailer")) {
                runCatching { (Lexer(i + 7).value() as? Map<*, *>)?.let { t -> if (t["Root"] != null) @Suppress("UNCHECKED_CAST") (t as Map<String, Any?>).also { trailer = it } } }
            }
            i++
        }
        // Objects inside object streams.
        for (num in offsets.keys.toList()) {
            val stream = runCatching { obj(num) }.getOrNull() as? Stream ?: continue
            if (stream.dict["Type"] != Name("ObjStm")) continue
            runCatching { objectStream(num) }.getOrNull()?.keys?.forEach { inner -> if (inner !in offsets) compressed[inner] = num to -1 }
        }
        cache.clear()
    }

    // --- Objects ---

    private fun obj(num: Int): Any? {
        if (num in cache) return cache[num]
        cache[num] = null // guards against reference loops
        val value = offsets[num]?.let { offset ->
            val lexer = Lexer(offset.toInt())
            lexer.next(); lexer.next()
            if (lexer.next() != Keyword("obj")) null else lexer.value()
        } ?: compressed[num]?.let { (stream, _) -> objectStream(stream)?.get(num) }
        cache[num] = value
        return value
    }

    private fun objectStream(num: Int): Map<Int, Any?>? = objectStreams.getOrPut(num) {
        val stream = obj(num) as? Stream ?: return null
        val n = (stream.dict["N"] as? Number)?.toInt() ?: return null
        val first = (stream.dict["First"] as? Number)?.toInt() ?: return null
        val bytes = streamData(stream)
        val header = Lexer(0, ByteBuffer.wrap(bytes))
        val entries = (0 until n).map { (header.next() as Number).toInt() to (header.next() as Number).toInt() }
        entries.associate { (objNum, offset) -> objNum to runCatching { Lexer(first + offset, ByteBuffer.wrap(bytes)).value() }.getOrNull() }
    }

    private fun streamData(stream: Stream): ByteArray {
        val length = (resolve(stream.dict["Length"]) as? Number)?.toInt()
            ?.takeIf { stream.start + it <= size }
            ?: (indexOf("endstream".toByteArray(), stream.start).takeIf { it >= 0 }?.minus(stream.start) ?: 0)
        val raw = ByteArray(length) { byte(stream.start + it).toByte() }
        val filters = when (val f = resolve(stream.dict["Filter"])) {
            null -> emptyList()
            is List<*> -> f.map(::resolve)
            else -> listOf(f)
        }
        var bytes = raw
        for (filter in filters) {
            require(filter == Name("FlateDecode")) { "Unsupported filter $filter" }
            bytes = inflate(bytes)
        }
        val params = when (val p = resolve(stream.dict["DecodeParms"])) {
            is List<*> -> dict(p.firstOrNull())
            else -> dict(p)
        }
        val predictor = (params?.get("Predictor") as? Number)?.toInt() ?: 1
        if (predictor >= 10) bytes = unpredict(bytes, (params?.get("Columns") as? Number)?.toInt() ?: 1)
        return bytes
    }

    @Suppress("UNCHECKED_CAST")
    private fun dict(value: Any?): Map<String, Any?>? = when (val v = resolve(value)) {
        is Map<*, *> -> v as Map<String, Any?>
        is Stream -> v.dict
        else -> null
    }

    private fun resolve(value: Any?): Any? {
        var v = value
        var hops = 0
        while (v is Ref && hops++ < 32) v = obj(v.num)
        return v
    }

    // --- Bytes ---

    private fun byte(i: Int): Int = data.get(i).toInt() and 0xFF

    private fun startsWith(at: Int, text: String): Boolean =
        at + text.length <= size && text.indices.all { byte(at + it) == text[it].code }

    private fun indexOf(needle: ByteArray, from: Int): Int {
        var i = from
        while (i <= size - needle.size) {
            if (needle.indices.all { byte(i + it) == needle[it].toInt() }) return i
            i++
        }
        return -1
    }

    private fun lastIndexOf(needle: ByteArray, from: Int): Int {
        var i = size - needle.size
        while (i >= from) {
            if (needle.indices.all { byte(i + it) == needle[it].toInt() }) return i
            i--
        }
        return -1
    }

    data class Ref(val num: Int)
    data class Name(val value: String)
    private data class Keyword(val value: String)
    private class Stream(val dict: Map<String, Any?>, val start: Int)

    /** PDF syntax from [start]: numbers, names, strings (as bytes), arrays (lists), dictionaries (maps), references. */
    private inner class Lexer(start: Int, private val buf: ByteBuffer = data) {
        private var pos = start
        private val end = buf.limit()
        private val pending = ArrayDeque<Any?>()

        private fun b(i: Int) = buf.get(i).toInt() and 0xFF

        /** One complete value, with "n g R" as a [Ref] and a dictionary followed by "stream" as a [Stream]. */
        fun value(): Any? {
            val token = next()
            return when (token) {
                Keyword("[") -> buildList {
                    while (true) {
                        val v = valueOrEnd("]")
                        if (v === END) break
                        add(v)
                    }
                }
                Keyword("<<") -> {
                    val map = LinkedHashMap<String, Any?>()
                    while (true) {
                        val key = next()
                        if (key == Keyword(">>") || key == null) break
                        map[(key as? Name)?.value ?: continue] = value()
                    }
                    val after = pos
                    if (next() == Keyword("stream")) {
                        if (pos < end && b(pos) == '\r'.code) pos++
                        if (pos < end && b(pos) == '\n'.code) pos++
                        Stream(map, pos)
                    } else {
                        pos = after
                        pending.clear()
                        map
                    }
                }
                is Int -> {
                    // "n g R" is a reference; anything else puts the read tokens back.
                    val second = next()
                    if (second is Int) {
                        val third = next()
                        if (third == Keyword("R")) return Ref(token)
                        pending.addFirst(third)
                    }
                    pending.addFirst(second)
                    token
                }
                Keyword("true") -> true
                Keyword("false") -> false
                Keyword("null") -> null
                else -> token
            }
        }

        private fun valueOrEnd(close: String): Any? {
            val token = next()
            if (token == Keyword(close) || token == null) return END
            pending.addFirst(token)
            return value()
        }

        fun next(): Any? {
            if (pending.isNotEmpty()) return pending.removeFirst()
            skipSpace()
            if (pos >= end) return null
            val c = b(pos)
            return when {
                c == '/'.code -> {
                    pos++
                    val out = ByteArrayOutputStream()
                    while (pos < end && !isDelimiterOrSpace(b(pos))) {
                        if (b(pos) == '#'.code && pos + 2 < end) {
                            out.write(("" + b(pos + 1).toChar() + b(pos + 2).toChar()).toIntOrNull(16) ?: '#'.code)
                            pos += 3
                        } else {
                            out.write(b(pos++))
                        }
                    }
                    Name(out.toString(Charsets.ISO_8859_1.name()))
                }
                c == '('.code -> literalString()
                c == '<'.code && pos + 1 < end && b(pos + 1) == '<'.code -> { pos += 2; Keyword("<<") }
                c == '>'.code && pos + 1 < end && b(pos + 1) == '>'.code -> { pos += 2; Keyword(">>") }
                c == '<'.code -> hexString()
                c == '['.code || c == ']'.code || c == '{'.code || c == '}'.code -> { pos++; Keyword(c.toChar().toString()) }
                else -> {
                    val startAt = pos
                    while (pos < end && !isDelimiterOrSpace(b(pos))) pos++
                    if (pos == startAt) pos++
                    val word = String(ByteArray(pos - startAt) { b(startAt + it).toByte() }, Charsets.ISO_8859_1)
                    word.toIntOrNull() ?: word.toDoubleOrNull() ?: Keyword(word)
                }
            }
        }

        private fun skipSpace() {
            while (pos < end) {
                val c = b(pos)
                if (c == '%'.code) {
                    while (pos < end && b(pos) != '\n'.code && b(pos) != '\r'.code) pos++
                } else if (isSpace(c)) {
                    pos++
                } else {
                    return
                }
            }
        }

        private fun literalString(): ByteArray {
            pos++
            val out = ByteArrayOutputStream()
            var depth = 1
            while (pos < end) {
                val c = b(pos++)
                when (c) {
                    '('.code -> { depth++; out.write(c) }
                    ')'.code -> { if (--depth == 0) break; out.write(c) }
                    '\\'.code -> {
                        if (pos >= end) break
                        when (val e = b(pos++)) {
                            'n'.code -> out.write('\n'.code)
                            'r'.code -> out.write('\r'.code)
                            't'.code -> out.write('\t'.code)
                            'b'.code -> out.write(8)
                            'f'.code -> out.write(12)
                            '\r'.code -> if (pos < end && b(pos) == '\n'.code) pos++
                            '\n'.code -> Unit
                            in '0'.code..'7'.code -> {
                                var v = e - '0'.code
                                repeat(2) {
                                    if (pos < end && b(pos) in '0'.code..'7'.code) v = v * 8 + (b(pos++) - '0'.code)
                                }
                                out.write(v and 0xFF)
                            }
                            else -> out.write(e)
                        }
                    }
                    else -> out.write(c)
                }
            }
            return out.toByteArray()
        }

        private fun hexString(): ByteArray {
            pos++
            val digits = StringBuilder()
            while (pos < end && b(pos) != '>'.code) {
                val c = b(pos++).toChar()
                if (c.isLetterOrDigit()) digits.append(c)
            }
            pos++
            if (digits.length % 2 == 1) digits.append('0')
            return ByteArray(digits.length / 2) { digits.substring(it * 2, it * 2 + 2).toIntOrNull(16)?.toByte() ?: 0 }
        }
    }

    companion object {
        private const val MAX_DEPTH = 32
        private const val MAX_ITEMS = 10_000
        private val END = Any()

        private fun isSpace(c: Int) = c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32
        private fun isDigit(c: Int) = c in '0'.code..'9'.code
        private fun isDelimiterOrSpace(c: Int) = isSpace(c) || c.toChar() in "()<>[]{}/%"

        /** A text string: UTF-16 or UTF-8 with a byte order mark, otherwise PDFDocEncoding (close to Latin-1). */
        fun text(value: Any?): String {
            val bytes = value as? ByteArray ?: return ""
            return when {
                bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                    String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
                bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                    String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
                bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                    String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
                else -> String(bytes, Charsets.ISO_8859_1)
            }.replace('\u0000', ' ')
        }

        private fun inflate(input: ByteArray): ByteArray {
            val inflater = Inflater()
            try {
                inflater.setInput(input)
                val out = ByteArrayOutputStream(input.size * 3)
                val buffer = ByteArray(16 * 1024)
                while (!inflater.finished()) {
                    val n = inflater.inflate(buffer)
                    if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                    out.write(buffer, 0, n)
                }
                return out.toByteArray()
            } finally {
                inflater.end()
            }
        }

        /** Undoes PNG row predictors (each row starts with its filter type). */
        private fun unpredict(input: ByteArray, columns: Int): ByteArray {
            val rowSize = columns + 1
            val rows = input.size / rowSize
            val out = ByteArray(rows * columns)
            val previous = ByteArray(columns)
            for (r in 0 until rows) {
                val type = input[r * rowSize].toInt()
                val row = ByteArray(columns) { input[r * rowSize + 1 + it] }
                for (i in 0 until columns) {
                    val left = if (i > 0) row[i - 1].toInt() and 0xFF else 0
                    val up = previous[i].toInt() and 0xFF
                    val upLeft = if (i > 0) previous[i - 1].toInt() and 0xFF else 0
                    val x = row[i].toInt() and 0xFF
                    row[i] = when (type) {
                        1 -> x + left
                        2 -> x + up
                        3 -> x + (left + up) / 2
                        4 -> {
                            val p = left + up - upLeft
                            val pa = kotlin.math.abs(p - left)
                            val pb = kotlin.math.abs(p - up)
                            val pc = kotlin.math.abs(p - upLeft)
                            x + if (pa <= pb && pa <= pc) left else if (pb <= pc) up else upLeft
                        }
                        else -> x
                    }.toByte()
                }
                row.copyInto(out, r * columns)
                row.copyInto(previous)
            }
            return out
        }
    }
}
