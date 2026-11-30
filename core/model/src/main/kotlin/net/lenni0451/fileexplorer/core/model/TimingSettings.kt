package net.lenni0451.fileexplorer.core.model

/**
 * A timeout or delay the user can change, in milliseconds: its default, the range a typed value must be in and the
 * values offered as presets.
 */
enum class Timing(val defaultMillis: Long, val range: LongRange, val presets: List<Long>) {
    /** Establishing a connection to a server (FTP, SFTP, WebDAV). */
    NETWORK_CONNECT(15_000, 1_000L..300_000L, listOf(5_000, 10_000, 15_000, 30_000, 60_000)),

    /** Waiting for a server to answer a request or to send more data. */
    NETWORK_RESPONSE(60_000, 1_000L..600_000L, listOf(10_000, 30_000, 60_000, 120_000, 300_000)),

    /** How long an unused server connection stays open for the next request (FTP, SMB, SFTP). */
    NETWORK_IDLE(120_000, 5_000L..3_600_000L, listOf(30_000, 60_000, 120_000, 300_000, 900_000)),

    /** Network scan: how long each device gets to accept a connection on a server port. */
    SCAN_PROBE(600, 50L..10_000L, listOf(200, 400, 600, 1_000, 2_000)),

    /** Network scan: how long to listen for servers announcing themselves (mDNS). */
    SCAN_LISTEN(5_000, 500L..60_000L, listOf(2_000, 5_000, 10_000, 20_000)),

    /** Video player: the controls hide after this long without a touch. */
    PLAYER_CONTROLS_HIDE(3_000, 500L..60_000L, listOf(1_500, 3_000, 5_000, 10_000)),

    /** Sleep timer: the volume fades out over this long before playback stops (0: no fade). */
    SLEEP_FADE(10_000, 0L..120_000L, listOf(0, 5_000, 10_000, 30_000, 60_000)),

    /** A playback position is remembered only after this much has been played. */
    RESUME_MIN(5_000, 0L..600_000L, listOf(0, 5_000, 30_000, 60_000, 300_000)),

    /** ...and not within this much of the end (the file counts as finished). */
    RESUME_END_MARGIN(10_000, 0L..600_000L, listOf(0, 10_000, 30_000, 60_000, 300_000)),
}

/** The user's values for [Timing]s; the default for any not set. */
data class TimingSettings(private val values: Map<Timing, Long> = emptyMap()) {
    operator fun get(timing: Timing): Long = values[timing]?.coerceIn(timing.range) ?: timing.defaultMillis
}
