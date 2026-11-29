package net.lenni0451.fileexplorer.vfs

import java.io.InputStream

/**
 * Drops the next [count] bytes, or fewer if the stream ends first. `skip` alone may drop less than asked, and
 * `skipNBytes` needs Android 13. [check] runs between steps and throws to stop early (e.g. on cancellation).
 */
fun InputStream.skipFully(count: Long, check: () -> Unit = {}) {
    var remaining = count
    while (remaining > 0) {
        check()
        val skipped = skip(remaining)
        if (skipped > 0) {
            remaining -= skipped
        } else {
            // Nothing skipped doesn't mean the end: reading a byte tells.
            if (read() < 0) return
            remaining--
        }
    }
}
