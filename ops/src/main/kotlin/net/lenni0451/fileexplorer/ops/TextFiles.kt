package net.lenni0451.fileexplorer.ops

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

enum class LineEnding(val chars: String) { LF("\n"), CRLF("\r\n"), CR("\r") }

enum class TextEncoding(val charsetName: String, val bom: ByteArray?) {
    UTF_8("UTF-8", byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())),
    UTF_16LE("UTF-16LE", byteArrayOf(0xFF.toByte(), 0xFE.toByte())),
    UTF_16BE("UTF-16BE", byteArrayOf(0xFE.toByte(), 0xFF.toByte())),
    ISO_8859_1("ISO-8859-1", null),
    WINDOWS_1252("windows-1252", null),
    ;

    val charset: Charset get() = Charset.forName(charsetName)
}

/**
 * A decoded text file. [text] only contains `\n` line breaks; [lineEnding] is what the file used (and what it
 * is saved with). [malformed] if some bytes weren't valid in [encoding] and were replaced.
 */
data class TextContent(
    val text: String,
    val encoding: TextEncoding,
    val bom: Boolean,
    val lineEnding: LineEnding,
    val malformed: Boolean = false,
)

/** Thrown when text contains characters [encoding] can't store. */
class UnmappableTextException(val encoding: TextEncoding, val character: String) : Exception("Can't store '$character' in $encoding")

object TextFiles {
    private const val BINARY_PROBE = 8192

    /** NUL bytes near the start: most likely not text (UTF-16 with a byte order mark excepted). */
    fun looksBinary(bytes: ByteArray): Boolean {
        if (bomOf(bytes)?.let { it == TextEncoding.UTF_16LE || it == TextEncoding.UTF_16BE } == true) return false
        val end = minOf(bytes.size, BINARY_PROBE)
        for (i in 0 until end) if (bytes[i] == 0.toByte()) return true
        return false
    }

    /**
     * Decodes [bytes]. A byte order mark always wins; otherwise [forced] if given, else UTF-8 if the bytes are
     * valid UTF-8 and Windows-1252 (which accepts any byte) if not.
     */
    fun decode(bytes: ByteArray, forced: TextEncoding? = null): TextContent {
        val bomEncoding = bomOf(bytes)
        val encoding = bomEncoding ?: forced ?: if (isValid(bytes, TextEncoding.UTF_8)) TextEncoding.UTF_8 else TextEncoding.WINDOWS_1252
        val skip = if (bomEncoding != null) bomEncoding.bom!!.size else 0
        val buffer = ByteBuffer.wrap(bytes, skip, bytes.size - skip)
        var malformed = false
        val raw = try {
            strictDecoder(encoding).decode(buffer.duplicate()).toString()
        } catch (_: CharacterCodingException) {
            malformed = true
            encoding.charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .decode(buffer).toString()
        }
        return TextContent(normalize(raw), encoding, bomEncoding != null, lineEndingOf(raw), malformed)
    }

    /** The bytes to store [text] (with `\n` line breaks) as. Throws [UnmappableTextException]. */
    fun encode(text: String, encoding: TextEncoding, bom: Boolean, lineEnding: LineEnding): ByteArray {
        val withEndings = if (lineEnding == LineEnding.LF) text else text.replace("\n", lineEnding.chars)
        val encoder = encoding.charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val encoded = try {
            encoder.encode(CharBuffer.wrap(withEndings))
        } catch (_: CharacterCodingException) {
            throw UnmappableTextException(encoding, firstUnmappable(withEndings, encoding))
        }
        val prefix = if (bom) encoding.bom ?: ByteArray(0) else ByteArray(0)
        val out = ByteArray(prefix.size + encoded.remaining())
        prefix.copyInto(out)
        encoded.get(out, prefix.size, encoded.remaining())
        return out
    }

    /** `\r\n` and lone `\r` become `\n`. */
    fun normalize(text: String): String =
        if ('\r' !in text) text else text.replace("\r\n", "\n").replace('\r', '\n')

    /** The most common line break in [text]; LF if there is none. */
    fun lineEndingOf(text: String): LineEnding {
        var crlf = 0
        var lf = 0
        var cr = 0
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '\r' -> if (i + 1 < text.length && text[i + 1] == '\n') {
                    crlf++
                    i++
                } else {
                    cr++
                }
                '\n' -> lf++
            }
            i++
        }
        return when {
            crlf > lf && crlf >= cr -> LineEnding.CRLF
            cr > lf && cr > crlf -> LineEnding.CR
            else -> LineEnding.LF
        }
    }

    private fun bomOf(bytes: ByteArray): TextEncoding? = TextEncoding.entries.firstOrNull { e ->
        val bom = e.bom ?: return@firstOrNull false
        bytes.size >= bom.size && bom.indices.all { bytes[it] == bom[it] }
    }

    private fun strictDecoder(encoding: TextEncoding) = encoding.charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)

    private fun isValid(bytes: ByteArray, encoding: TextEncoding): Boolean = try {
        strictDecoder(encoding).decode(ByteBuffer.wrap(bytes))
        true
    } catch (_: CharacterCodingException) {
        false
    }

    private fun firstUnmappable(text: String, encoding: TextEncoding): String {
        val encoder = encoding.charset.newEncoder()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val s = String(Character.toChars(cp))
            if (!encoder.canEncode(s)) return s
            i += Character.charCount(cp)
        }
        return ""
    }
}
