package net.lenni0451.fileexplorer.ui.image

import kotlin.math.min

/**
 * Pure-Kotlin GIF87a/GIF89a decoder with O(log n) timestamp lookup and fast random-access seeking.
 *
 * [parse] only scans block headers (no LZW work), so indexing even a long GIF takes a couple of milliseconds.
 * Decoding composites onto a single ARGB pixel buffer and keeps a bounded set of periodic snapshots so
 * scrubbing backwards or forwards never has to replay an entire animation from frame 0.
 *
 * Not thread-safe: drive [renderFrame] from one coroutine/dispatcher at a time.
 */
class SeekableGif private constructor(
    private val data: ByteArray,
    val width: Int,
    val height: Int,
    private val globalColorTable: IntArray?,
    private val frames: List<Frame>,
    val durationMs: Long,
) {
    val frameCount: Int get() = frames.size

    private val pixelCount = width * height
    private val canvas = IntArray(pixelCount)
    private var previousCanvas: IntArray? = null
    private var currentFrame = -1

    // Reusable LZW scratch buffers (zero per-frame allocation).
    private val lzwPrefix = IntArray(MAX_STACK_SIZE)
    private val lzwSuffix = ByteArray(MAX_STACK_SIZE)
    private val lzwPixelStack = ByteArray(MAX_STACK_SIZE + 1)
    private val localColorTableBuf = IntArray(256)

    // Bounded snapshot cache: stores post-frame canvas pixels at regular intervals so backward seeks stay fast.
    private val snapshotInterval: Int
    private val snapshots = HashMap<Int, IntArray>()

    init {
        val bytesPerFrame = pixelCount.toLong() * 4L
        val maxSnapshots = if (bytesPerFrame > 0) (MAX_SNAPSHOT_CACHE_BYTES / bytesPerFrame).toInt().coerceIn(0, 64) else 0
        snapshotInterval = if (maxSnapshots > 0) (frames.size / (maxSnapshots + 1)).coerceAtLeast(15) else Int.MAX_VALUE
    }

    /** Timestamp (ms from start) at which frame [index] begins. */
    fun frameStartMs(index: Int): Long = frames[index.coerceIn(0, frames.lastIndex)].startTimeMs

    /** Duration (ms) for which frame [index] stays on screen. */
    fun frameDelayMs(index: Int): Int = frames[index.coerceIn(0, frames.lastIndex)].delayMs

    /** Frame index active at [timeMs] (clamped to the animation's duration). */
    fun frameIndexAt(timeMs: Long): Int {
        if (timeMs <= 0L) return 0
        if (timeMs >= durationMs) return frames.lastIndex
        var lo = 0
        var hi = frames.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val start = frames[mid].startTimeMs
            val end = start + frames[mid].delayMs
            when {
                timeMs < start -> hi = mid - 1
                timeMs >= end -> lo = mid + 1
                else -> return mid
            }
        }
        return lo.coerceIn(0, frames.lastIndex)
    }

    /**
     * Renders frame [targetIndex] into the internal ARGB buffer and returns it.
     * The returned array is owned by this decoder and overwritten on subsequent calls.
     */
    fun renderFrame(targetIndex: Int): IntArray {
        val target = targetIndex.coerceIn(0, frames.lastIndex)
        if (target == currentFrame) return canvas

        // Pick the closest starting point <= target: current state (if moving forward), a cached snapshot,
        // or a natural opaque full-screen keyframe.
        var bestStart = 0
        var bestSnapshot = -1

        if (currentFrame in 0 until target) {
            bestStart = currentFrame + 1
        }
        for (snapIdx in snapshots.keys) {
            if (snapIdx in bestStart..target && snapIdx > bestSnapshot) {
                bestSnapshot = snapIdx
            }
        }
        if (bestSnapshot >= 0) {
            bestStart = bestSnapshot + 1
        }
        // Check if a natural keyframe lies even closer to target (between bestStart and target inclusive).
        for (i in target downTo bestStart) {
            if (frames[i].isKeyframe) {
                bestStart = i
                bestSnapshot = -1
                break
            }
        }

        if (bestSnapshot >= 0) {
            snapshots.getValue(bestSnapshot).copyInto(canvas)
            currentFrame = bestSnapshot
        } else if (bestStart != currentFrame + 1) {
            canvas.fill(0)
            currentFrame = -1
        }

        for (i in bestStart..target) {
            applyPreviousDisposal(i)
            val frame = frames[i]
            if (frame.disposal == DISPOSAL_PREVIOUS) {
                val prev = previousCanvas ?: IntArray(pixelCount).also { previousCanvas = it }
                canvas.copyInto(prev)
            }
            decodeFramePixels(frame)
            currentFrame = i
            if (i > 0 && i % snapshotInterval == 0 && frame.disposal != DISPOSAL_PREVIOUS && i !in snapshots) {
                snapshots[i] = canvas.copyOf()
            }
        }
        return canvas
    }

    private fun applyPreviousDisposal(nextIndex: Int) {
        if (currentFrame < 0 || nextIndex == 0) return
        val prev = frames[currentFrame]
        when (prev.disposal) {
            DISPOSAL_BACKGROUND -> {
                val left = prev.left.coerceIn(0, width)
                val top = prev.top.coerceIn(0, height)
                val right = (prev.left + prev.width).coerceIn(left, width)
                val bottom = (prev.top + prev.height).coerceIn(top, height)
                for (y in top until bottom) {
                    canvas.fill(0, y * width + left, y * width + right)
                }
            }
            DISPOSAL_PREVIOUS -> {
                previousCanvas?.copyInto(canvas)
            }
        }
    }

    private fun decodeFramePixels(frame: Frame) {
        val fw = frame.width
        val fh = frame.height
        if (fw <= 0 || fh <= 0) return

        val palette = if (frame.lctOffset >= 0) {
            readColorTable(data, frame.lctOffset, frame.lctSize, localColorTableBuf)
            localColorTableBuf
        } else {
            globalColorTable ?: return
        }
        val paletteSize = if (frame.lctOffset >= 0) frame.lctSize else palette.size

        val minCodeSize = frame.lzwMinCodeSize
        if (minCodeSize < 2 || minCodeSize > 11) return

        val clearCode = 1 shl minCodeSize
        val eoiCode = clearCode + 1
        var codeSize = minCodeSize + 1
        var codeMask = (1 shl codeSize) - 1
        var available = eoiCode + 1
        var oldCode = -1
        var first = 0

        for (i in 0 until clearCode) {
            lzwPrefix[i] = 0
            lzwSuffix[i] = i.toByte()
        }

        // Sub-block bit reader state
        var pos = frame.dataOffset
        var blockRemaining = 0
        var bitBuf = 0
        var bitCount = 0

        // Interlace row state
        var pass = 0
        var row = 0
        var col = 0
        val totalPixels = fw * fh
        var written = 0
        val transparent = frame.transparentIndex

        fun emitPixel(colorIndex: Int) {
            if (written >= totalPixels) return
            val dstY = frame.top + row
            val dstX = frame.left + col
            if (colorIndex != transparent && colorIndex in 0 until paletteSize && dstX in 0 until width && dstY in 0 until height) {
                canvas[dstY * width + dstX] = palette[colorIndex]
            }
            written++
            col++
            if (col == fw) {
                col = 0
                if (!frame.interlaced) {
                    row++
                } else {
                    row += INTERLACE_STEP[pass]
                    while (row >= fh && pass < 3) {
                        pass++
                        row = INTERLACE_START[pass]
                    }
                }
            }
        }

        var stackTop = 0
        while (written < totalPixels) {
            while (bitCount < codeSize) {
                if (blockRemaining == 0) {
                    if (pos >= data.size) return
                    blockRemaining = data[pos++].toInt() and 0xFF
                    if (blockRemaining == 0) return
                    if (pos + blockRemaining > data.size) {
                        blockRemaining = data.size - pos
                    }
                }
                bitBuf = bitBuf or ((data[pos++].toInt() and 0xFF) shl bitCount)
                bitCount += 8
                blockRemaining--
            }

            var code = bitBuf and codeMask
            bitBuf = bitBuf ushr codeSize
            bitCount -= codeSize

            if (code == clearCode) {
                codeSize = minCodeSize + 1
                codeMask = (1 shl codeSize) - 1
                available = eoiCode + 1
                oldCode = -1
                continue
            }
            if (code == eoiCode) break

            if (oldCode == -1) {
                if (code >= clearCode) break
                emitPixel(code)
                oldCode = code
                first = code
                continue
            }

            val inCode = code
            if (code >= available) {
                if (code > available) break
                lzwPixelStack[stackTop++] = first.toByte()
                code = oldCode
            }
            while (code >= clearCode) {
                lzwPixelStack[stackTop++] = lzwSuffix[code]
                code = lzwPrefix[code]
                if (stackTop >= MAX_STACK_SIZE) break
            }
            first = lzwSuffix[code].toInt() and 0xFF
            lzwPixelStack[stackTop++] = first.toByte()

            if (available < MAX_STACK_SIZE) {
                lzwPrefix[available] = oldCode
                lzwSuffix[available] = first.toByte()
                available++
                if ((available and codeMask) == 0 && available < MAX_STACK_SIZE) {
                    codeSize++
                    codeMask = (1 shl codeSize) - 1
                }
            }
            oldCode = inCode

            while (stackTop > 0) {
                emitPixel(lzwPixelStack[--stackTop].toInt() and 0xFF)
            }
        }
    }

    private class Frame(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
        val interlaced: Boolean,
        val lctOffset: Int,
        val lctSize: Int,
        val lzwMinCodeSize: Int,
        val dataOffset: Int,
        val delayMs: Int,
        val startTimeMs: Long,
        val disposal: Int,
        val transparentIndex: Int,
        val isKeyframe: Boolean,
    )

    companion object {
        private const val MAX_STACK_SIZE = 4096
        private const val MAX_PIXELS = 32_000_000L
        private const val MAX_SNAPSHOT_CACHE_BYTES = 16L * 1024L * 1024L

        private const val DISPOSAL_BACKGROUND = 2
        private const val DISPOSAL_PREVIOUS = 3

        private val INTERLACE_START = intArrayOf(0, 4, 2, 1)
        private val INTERLACE_STEP = intArrayOf(8, 8, 4, 2)

        /**
         * Indexes [data] as a seekable animated GIF. Returns null if [data] is not a valid GIF,
         * exceeds safe dimensions, or has fewer than 2 frames (static GIFs don't need playback controls).
         */
        fun parse(data: ByteArray): SeekableGif? {
            if (data.size < 14) return null
            if (data[0] != 'G'.code.toByte() || data[1] != 'I'.code.toByte() || data[2] != 'F'.code.toByte() ||
                data[3] != '8'.code.toByte() || (data[4] != '7'.code.toByte() && data[4] != '9'.code.toByte()) ||
                data[5] != 'a'.code.toByte()
            ) return null

            val width = u16(data, 6)
            val height = u16(data, 8)
            if (width <= 0 || height <= 0 || width.toLong() * height > MAX_PIXELS) return null

            val packed = data[10].toInt() and 0xFF
            val hasGct = (packed and 0x80) != 0
            val gctSize = 1 shl ((packed and 0x07) + 1)
            var pos = 13

            val gct = if (hasGct) {
                if (pos + gctSize * 3 > data.size) return null
                IntArray(gctSize).also { readColorTable(data, pos, gctSize, it) }.also { pos += gctSize * 3 }
            } else {
                null
            }

            val frames = ArrayList<Frame>()
            var totalDuration = 0L

            // Pending Graphic Control Extension values for the next image descriptor.
            var gceDelayMs = DEFAULT_FRAME_DELAY_MS
            var gceDisposal = 0
            var gceTransparent = -1

            while (pos < data.size) {
                when (data[pos++].toInt() and 0xFF) {
                    0x21 -> { // Extension
                        if (pos >= data.size) break
                        val label = data[pos++].toInt() and 0xFF
                        if (label == 0xF9 && pos + 5 <= data.size) {
                            val blockSize = data[pos++].toInt() and 0xFF
                            if (blockSize == 4 && pos + 4 <= data.size) {
                                val gcePacked = data[pos].toInt() and 0xFF
                                gceDisposal = (gcePacked ushr 2) and 0x07
                                val hasTrans = (gcePacked and 0x01) != 0
                                val delayCs = u16(data, pos + 1)
                                // Match browsers and Coil: delays under 20 ms default to 100 ms.
                                gceDelayMs = if (delayCs < 2) DEFAULT_FRAME_DELAY_MS else delayCs * 10
                                gceTransparent = if (hasTrans) data[pos + 3].toInt() and 0xFF else -1
                                pos += 4
                            } else {
                                pos = min(data.size, pos + blockSize)
                            }
                            pos = skipSubBlocks(data, pos)
                        } else {
                            pos = skipSubBlocks(data, pos)
                        }
                    }
                    0x2C -> { // Image Descriptor
                        if (pos + 9 > data.size) break
                        val left = u16(data, pos)
                        val top = u16(data, pos + 2)
                        val fw = u16(data, pos + 4)
                        val fh = u16(data, pos + 6)
                        val imgPacked = data[pos + 8].toInt() and 0xFF
                        pos += 9

                        val hasLct = (imgPacked and 0x80) != 0
                        val interlaced = (imgPacked and 0x40) != 0
                        val lctSize = if (hasLct) 1 shl ((imgPacked and 0x07) + 1) else 0
                        val lctOffset = if (hasLct) pos else -1
                        if (hasLct) {
                            if (pos + lctSize * 3 > data.size) break
                            pos += lctSize * 3
                        }
                        if (pos >= data.size) break
                        val lzwMin = data[pos++].toInt() and 0xFF
                        val dataOffset = pos
                        pos = skipSubBlocks(data, pos)

                        val isKeyframe = left == 0 && top == 0 && fw >= width && fh >= height &&
                            gceTransparent < 0 && gceDisposal != DISPOSAL_PREVIOUS
                        frames.add(
                            Frame(
                                left = left,
                                top = top,
                                width = fw,
                                height = fh,
                                interlaced = interlaced,
                                lctOffset = lctOffset,
                                lctSize = lctSize,
                                lzwMinCodeSize = lzwMin,
                                dataOffset = dataOffset,
                                delayMs = gceDelayMs,
                                startTimeMs = totalDuration,
                                disposal = gceDisposal,
                                transparentIndex = gceTransparent,
                                isKeyframe = isKeyframe,
                            ),
                        )
                        totalDuration += gceDelayMs
                        gceDelayMs = DEFAULT_FRAME_DELAY_MS
                        gceDisposal = 0
                        gceTransparent = -1
                    }
                    0x3B -> break // Trailer
                    0x00 -> continue
                    else -> break
                }
            }

            if (frames.size < 2 || totalDuration <= 0L) return null
            return SeekableGif(data, width, height, gct, frames, totalDuration)
        }

        private const val DEFAULT_FRAME_DELAY_MS = 100

        private fun u16(data: ByteArray, offset: Int): Int =
            (data[offset].toInt() and 0xFF) or ((data[offset + 1].toInt() and 0xFF) shl 8)

        private fun readColorTable(data: ByteArray, offset: Int, count: Int, out: IntArray) {
            var p = offset
            for (i in 0 until count) {
                val r = data[p++].toInt() and 0xFF
                val g = data[p++].toInt() and 0xFF
                val b = data[p++].toInt() and 0xFF
                out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        private fun skipSubBlocks(data: ByteArray, start: Int): Int {
            var p = start
            while (p < data.size) {
                val len = data[p++].toInt() and 0xFF
                if (len == 0) break
                p = min(data.size, p + len)
            }
            return p
        }
    }
}
