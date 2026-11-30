package net.lenni0451.fileexplorer.vfs.remote

/**
 * Timeouts for all network file systems, in milliseconds, set from the app's settings. New connections use the
 * values current when they connect; open ones keep theirs.
 */
object RemoteTimings {
    @Volatile var connectMillis: Long = 15_000

    @Volatile var responseMillis: Long = 60_000

    /** How long an unused connection stays open for the next request. */
    @Volatile var idleMillis: Long = 120_000
}
