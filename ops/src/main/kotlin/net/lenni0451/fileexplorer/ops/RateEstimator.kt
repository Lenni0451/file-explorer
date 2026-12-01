package net.lenni0451.fileexplorer.ops

import kotlin.math.exp

/**
 * A transfer rate smoothed over the last several seconds, for the remaining time. The rate of a single second
 * jumps around (network bursts, a slow folder of small files, the storage flushing its cache), and a remaining
 * time computed from it jumps by minutes. This is an exponential moving average: each sample counts by how long
 * it covers, so the estimate follows a lasting change of speed within a few [timeConstantMs] while single
 * outliers barely move it.
 */
internal class RateEstimator(private val timeConstantMs: Double = DEFAULT_TIME_CONSTANT_MS) {
    /** Bytes per second, or 0 before the first sample. */
    var bytesPerSecond: Double = 0.0
        private set
    private var hasSample = false

    /** [bytes] were transferred in [durationMs]. Time spent paused or waiting for an answer must not be included. */
    fun add(bytes: Long, durationMs: Long) {
        if (durationMs <= 0) return
        val rate = bytes * 1000.0 / durationMs
        if (!hasSample) {
            bytesPerSecond = rate
            hasSample = true
            return
        }
        val weight = 1 - exp(-durationMs / timeConstantMs)
        bytesPerSecond += (rate - bytesPerSecond) * weight
    }

    private companion object {
        const val DEFAULT_TIME_CONSTANT_MS = 8_000.0
    }
}
