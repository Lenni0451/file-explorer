package net.lenni0451.fileexplorer.ops

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RateEstimatorTest {
    private val mb = 1_000_000L

    @Test
    fun firstSampleIsTakenAsIs() {
        val rate = RateEstimator()
        assertThat(rate.bytesPerSecond).isEqualTo(0.0)
        rate.add(10 * mb, 1000)
        assertThat(rate.bytesPerSecond).isWithin(1.0).of(10.0 * mb)
    }

    @Test
    fun singleOutliersBarelyMoveIt() {
        val rate = RateEstimator()
        repeat(10) { rate.add(10 * mb, 1000) }
        // One second of a stall and one burst, as a network transfer does.
        rate.add(0, 1000)
        assertThat(rate.bytesPerSecond).isGreaterThan(8.5 * mb)
        rate.add(30 * mb, 1000)
        assertThat(rate.bytesPerSecond).isWithin(1.5 * mb).of(10.0 * mb)
    }

    @Test
    fun followsALastingChange() {
        val rate = RateEstimator()
        repeat(10) { rate.add(100 * mb, 1000) }
        repeat(30) { rate.add(10 * mb, 1000) }
        assertThat(rate.bytesPerSecond).isWithin(3.0 * mb).of(10.0 * mb)
    }

    @Test
    fun longerSamplesCountMore() {
        val short = RateEstimator().apply { add(10 * mb, 1000); add(20 * mb, 1000) }
        val long = RateEstimator().apply { add(10 * mb, 1000); add(40 * mb, 2000) }
        assertThat(long.bytesPerSecond).isGreaterThan(short.bytesPerSecond)
    }

    @Test
    fun emptyDurationsAreIgnored() {
        val rate = RateEstimator().apply { add(10 * mb, 1000) }
        rate.add(5 * mb, 0)
        assertThat(rate.bytesPerSecond).isWithin(1.0).of(10.0 * mb)
    }

    @Test
    fun remainingTimeUsesTheAverage() {
        val job = JobInfo(
            id = 1,
            request = OperationRequest.Delete(emptyList()),
            bytesDone = 0,
            bytesTotal = 100 * mb,
            bytesPerSecond = 50 * mb,
            averageBytesPerSecond = 10 * mb,
            createdAt = 0,
        )
        assertThat(job.etaSeconds).isEqualTo(10)
    }
}
