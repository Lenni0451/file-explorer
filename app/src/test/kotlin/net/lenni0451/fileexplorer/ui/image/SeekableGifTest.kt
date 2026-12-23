package net.lenni0451.fileexplorer.ui.image

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayOutputStream

class SeekableGifTest {
    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()
    private val blue = 0xFF0000FF.toInt()
    private val white = 0xFFFFFFFF.toInt()

    @Test
    fun parsesMultiFrameGifAndSeeksForwardAndBackward() {
        val bytes = buildGif(
            width = 4,
            height = 4,
            frames = listOf(
                TestFrame(pixels = IntArray(16) { 0 }, delayCs = 50), // Red, 500ms
                TestFrame(pixels = IntArray(16) { 1 }, delayCs = 80), // Green, 800ms
                TestFrame(pixels = IntArray(16) { 2 }, delayCs = 120), // Blue, 1200ms
            ),
        )
        val gif = SeekableGif.parse(bytes)!!
        assertThat(gif.width).isEqualTo(4)
        assertThat(gif.height).isEqualTo(4)
        assertThat(gif.frameCount).isEqualTo(3)
        assertThat(gif.durationMs).isEqualTo(2500L)

        assertThat(gif.frameIndexAt(0L)).isEqualTo(0)
        assertThat(gif.frameIndexAt(499L)).isEqualTo(0)
        assertThat(gif.frameIndexAt(500L)).isEqualTo(1)
        assertThat(gif.frameIndexAt(1299L)).isEqualTo(1)
        assertThat(gif.frameIndexAt(1300L)).isEqualTo(2)
        assertThat(gif.frameIndexAt(9999L)).isEqualTo(2)

        assertThat(gif.renderFrame(2)[0]).isEqualTo(blue)
        assertThat(gif.renderFrame(0)[0]).isEqualTo(red)
        assertThat(gif.renderFrame(1)[0]).isEqualTo(green)
    }

    @Test
    fun handlesTransparencyAndDisposalMethods() {
        // Frame 0: full red (disposal = keep)
        // Frame 1: 2x2 green at (1,1) with index 3 transparent, disposal = restore-to-background (2)
        // Frame 2: 1x1 blue at (0,0) -> (1,1) should have been cleared to 0 by frame 1's disposal=2
        val bytes = buildGif(
            width = 4,
            height = 4,
            frames = listOf(
                TestFrame(pixels = IntArray(16) { 0 }, delayCs = 10, disposal = 1),
                TestFrame(left = 1, top = 1, width = 2, height = 2, pixels = intArrayOf(1, 3, 1, 1), delayCs = 10, disposal = 2, transparent = 3),
                TestFrame(left = 0, top = 0, width = 1, height = 1, pixels = intArrayOf(2), delayCs = 10, disposal = 1),
            ),
        )
        val gif = SeekableGif.parse(bytes)!!

        val f1 = gif.renderFrame(1)
        assertThat(f1[0]).isEqualTo(red) // untouched corner
        assertThat(f1[1 * 4 + 1]).isEqualTo(green) // painted green
        assertThat(f1[1 * 4 + 2]).isEqualTo(red) // transparent pixel keeps red underneath

        val f2 = gif.renderFrame(2)
        assertThat(f2[0]).isEqualTo(blue) // painted blue
        assertThat(f2[1 * 4 + 1]).isEqualTo(0) // cleared by frame 1's restore-to-background
        assertThat(f2[3 * 4 + 3]).isEqualTo(red) // still red from frame 0

        // Seek backward to frame 1 and verify identical result
        val f1Again = gif.renderFrame(1)
        assertThat(f1Again[1 * 4 + 1]).isEqualTo(green)
        assertThat(f1Again[0]).isEqualTo(red)
    }

    @Test
    fun handlesRestoreToPreviousDisposal() {
        // Frame 0: full red (keep)
        // Frame 1: full green (restore to previous = 3)
        // Frame 2: 1x1 blue at (0,0) -> rest of canvas must revert to red from frame 0
        val bytes = buildGif(
            width = 2,
            height = 2,
            frames = listOf(
                TestFrame(pixels = IntArray(4) { 0 }, delayCs = 10, disposal = 1),
                TestFrame(pixels = IntArray(4) { 1 }, delayCs = 10, disposal = 3),
                TestFrame(left = 0, top = 0, width = 1, height = 1, pixels = intArrayOf(2), delayCs = 10, disposal = 1),
            ),
        )
        val gif = SeekableGif.parse(bytes)!!
        val f2 = gif.renderFrame(2)
        assertThat(f2[0]).isEqualTo(blue)
        assertThat(f2[1]).isEqualTo(red)
        assertThat(f2[3]).isEqualTo(red)
    }

    @Test
    fun singleFrameAndInvalidBytesReturnNull() {
        val singleFrame = buildGif(width = 2, height = 2, frames = listOf(TestFrame(pixels = IntArray(4) { 0 }, delayCs = 10)))
        assertThat(SeekableGif.parse(singleFrame)).isNull()
        assertThat(SeekableGif.parse("not a gif".toByteArray())).isNull()
        assertThat(SeekableGif.parse(ByteArray(0))).isNull()
    }

    @Test
    fun clampsZeroDelayToDefault100Ms() {
        val bytes = buildGif(
            width = 2,
            height = 2,
            frames = listOf(
                TestFrame(pixels = IntArray(4) { 0 }, delayCs = 0),
                TestFrame(pixels = IntArray(4) { 1 }, delayCs = 1),
            ),
        )
        val gif = SeekableGif.parse(bytes)!!
        assertThat(gif.frameDelayMs(0)).isEqualTo(100)
        assertThat(gif.frameDelayMs(1)).isEqualTo(100)
        assertThat(gif.durationMs).isEqualTo(200L)
    }

    private data class TestFrame(
        val left: Int = 0,
        val top: Int = 0,
        val width: Int = -1,
        val height: Int = -1,
        val pixels: IntArray,
        val delayCs: Int = 10,
        val disposal: Int = 0,
        val transparent: Int = -1,
    )

    private fun buildGif(width: Int, height: Int, frames: List<TestFrame>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("GIF89a".toByteArray())
        writeU16(out, width)
        writeU16(out, height)
        out.write(0xF1) // GCT flag=1, 4 colors
        out.write(0)
        out.write(0)
        // GCT: red, green, blue, white
        out.write(byteArrayOf(-1, 0, 0, 0, -1, 0, 0, 0, -1, -1, -1, -1))
        for (f in frames) {
            val fw = if (f.width > 0) f.width else width
            val fh = if (f.height > 0) f.height else height
            val packed = ((f.disposal and 0x07) shl 2) or (if (f.transparent >= 0) 1 else 0)
            out.write(0x21)
            out.write(0xF9)
            out.write(4)
            out.write(packed)
            writeU16(out, f.delayCs)
            out.write(if (f.transparent >= 0) f.transparent else 0)
            out.write(0)

            out.write(0x2C)
            writeU16(out, f.left)
            writeU16(out, f.top)
            writeU16(out, fw)
            writeU16(out, fh)
            out.write(0)
            out.write(encodeLzw(f.pixels))
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun writeU16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    /** Uncompressed-style valid LZW stream (emits clear code + literal pixel codes + EOI) for test fixtures. */
    private fun encodeLzw(pixels: IntArray): ByteArray {
        val minCs = 2
        val clear = 4
        val eoi = 5
        val codeSize = 3
        var bits = 0
        var bitCount = 0
        val data = ByteArrayOutputStream()
        fun emit(code: Int) {
            bits = bits or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                data.write(bits and 0xFF)
                bits = bits ushr 8
                bitCount -= 8
            }
        }
        // Reset table every 2 pixels so code size stays at 3 bits.
        emit(clear)
        var sinceClear = 0
        for (px in pixels) {
            if (sinceClear == 2) {
                emit(clear)
                sinceClear = 0
            }
            emit(px and 0x03)
            sinceClear++
        }
        emit(eoi)
        if (bitCount > 0) data.write(bits and 0xFF)

        val payload = data.toByteArray()
        val out = ByteArrayOutputStream()
        out.write(minCs)
        var i = 0
        while (i < payload.size) {
            val len = minOf(255, payload.size - i)
            out.write(len)
            out.write(payload, i, len)
            i += len
        }
        out.write(0)
        return out.toByteArray()
    }
}
