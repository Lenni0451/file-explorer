package net.lenni0451.fileexplorer.vfs.local

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * A way into other apps' `Android/data` and `Android/obb` without Shizuku or root, for when neither is set up.
 *
 * Android keeps apps out of these folders in its storage layer (MediaProvider's FUSE daemon), which recognizes them
 * by their path. An invisible formatting character in front of `Android` (`/storage/emulated/0/⁦Android/data`)
 * hides the path from that check, while the file system below, which ignores such characters in names just like
 * it ignores case, still finds the real folder. Other file managers rely on the same behaviour.
 *
 * It is a gap that a system update may close at any time. So it is only used while a probe shows that it works on
 * the volume; otherwise paths stay as they are and Android's refusal shows as usual.
 */
internal object HiddenAndroidRoute {
    /** Characters the file system ignores in names; the first one that works on a volume is used. */
    private val MARKERS = listOf('⁦', '​')

    private class Probe(val marker: Char?, val at: Long)

    private val probes = ConcurrentHashMap<String, Probe>()

    /**
     * [path] with the marker in front of its `Android` folder, if it is a restricted path ([isRestrictedByAndroid])
     * and the route works on its volume; otherwise null.
     */
    fun rewrite(path: String): String? {
        val android = androidSegment(path) ?: return null
        val marker = markerFor(volumeOf(path, android)) ?: return null
        return withMarker(path, marker)
    }

    /** [path] with [marker] in front of its `Android` folder; null unless it is a restricted path. */
    fun withMarker(path: String, marker: Char): String? {
        val android = androidSegment(path) ?: return null
        val segments = path.trimStart('/').split('/')
        return volumeOf(path, android) + "/" + marker + segments.drop(android).joinToString("/")
    }

    /** Probes [path]'s volume again (the route may have closed since): whether the route works there now. */
    fun recheck(path: String): Boolean {
        val android = androidSegment(path) ?: return false
        probes.remove(volumeOf(path, android))
        return rewrite(path) != null
    }

    private fun volumeOf(path: String, android: Int) = "/" + path.trimStart('/').split('/').take(android).joinToString("/")

    private fun markerFor(volume: String): Char? {
        val now = System.currentTimeMillis()
        probes[volume]?.takeIf { now - it.at < PROBE_MILLIS }?.let { return it.marker }
        // Not needed where Android lets the app in anyway (before Android 11). Otherwise listing works only if both
        // parts hold: the check doesn't apply and the folder is found.
        val marker = if (File("$volume/Android/data").list() != null) null
        else MARKERS.firstOrNull { File("$volume/${it}Android/data").list() != null }
        probes[volume] = Probe(marker, now)
        return marker
    }

    /** Index of the `Android` segment of a restricted path, or null. */
    private fun androidSegment(path: String): Int? {
        if (!isRestrictedByAndroid(path)) return null
        val segments = path.trimStart('/').split('/')
        return when {
            segments[0] == "storage" && segments[1] == "emulated" -> 3
            segments[0] == "storage" -> 2
            else -> 3 // /mnt/media_rw/<volume id>
        }
    }

    /** Long enough to not list a folder before every call, short enough to notice a volume coming and going. */
    private const val PROBE_MILLIS = 60_000L
}
