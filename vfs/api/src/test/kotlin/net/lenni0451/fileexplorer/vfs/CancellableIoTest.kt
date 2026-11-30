package net.lenni0451.fileexplorer.vfs

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CancellableIoTest {
    private class Resource : AutoCloseable {
        val closed = CompletableDeferred<Unit>()
        override fun close() {
            closed.complete(Unit)
        }
    }

    @Test
    fun cancelledCallerStillEntersCleanupForHandedInResource() = runBlocking {
        repeat(100) {
            val resource = Resource()
            val caller = launch(start = CoroutineStart.UNDISPATCHED) {
                currentCoroutineContext().cancel()
                cancellableIo(alwaysStart = true) {
                    try {
                        currentCoroutineContext().ensureActive()
                    } finally {
                        resource.close()
                    }
                }
            }
            caller.join()
            withTimeout(5000) { resource.closed.await() }
        }
    }

    @Test
    fun cancelledCallerStartsNothingByDefault() = runBlocking {
        val started = AtomicBoolean()
        repeat(100) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                currentCoroutineContext().cancel()
                cancellableIo { started.set(true) }
            }.join()
        }
        delay(100)
        assertThat(started.get()).isFalse()
    }

    @Test
    fun returnsResultAndPropagatesErrors() = runBlocking {
        assertThat(cancellableIo { 42 }).isEqualTo(42)
        val error = runCatching { cancellableIo<Int> { throw IllegalStateException("boom") } }.exceptionOrNull()
        assertThat(error).isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun cancelledCallerReturnsWhileBlockedAndLateResultIsClosed() = runBlocking {
        val release = CountDownLatch(1)
        val resource = Resource()
        val caller = async(Dispatchers.Default) {
            // Blocking like a connect that waits for its timeout: no suspension point to cancel at.
            cancellableIo { release.await(10, TimeUnit.SECONDS); resource }
        }
        delay(100)
        caller.cancel()
        // The caller is done right away, although the work still blocks.
        withTimeout(1000) { runCatching { caller.await() } }
        assertThat(caller.isCancelled).isTrue()
        assertThat(resource.closed.isCompleted).isFalse()
        release.countDown()
        withTimeout(5000) { resource.closed.await() }
    }

    @Test
    fun workIsCancelledCooperatively() = runBlocking {
        val stopped = CompletableDeferred<Throwable>()
        val caller = async(Dispatchers.Default) {
            cancellableIo {
                try {
                    delay(10_000)
                } catch (e: CancellationException) {
                    stopped.complete(e)
                    throw e
                }
            }
        }
        delay(100)
        caller.cancel()
        assertThat(withTimeout(1000) { stopped.await() }).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun abortOnCancelUnblocksTheBlockWhenTheCallerGivesUp() = runBlocking {
        val release = CountDownLatch(1)
        val aborted = AtomicBoolean()
        val started = CountDownLatch(1)
        val caller = launch(Dispatchers.IO) {
            abortOnCancel(graceMillis = 100, abort = { aborted.set(true); release.countDown() }) {
                started.countDown()
                // Stands in for a socket read that only ends when the socket is closed.
                release.await(10, TimeUnit.SECONDS)
            }
        }
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue()
        withTimeout(5000) { caller.cancelAndJoin() }
        assertThat(aborted.get()).isTrue()
    }

    @Test
    fun abortOnCancelLetsABlockFinishWithinTheGrace() = runBlocking {
        val aborted = AtomicBoolean()
        val started = CountDownLatch(1)
        val caller = launch(Dispatchers.IO) {
            abortOnCancel(graceMillis = 5_000, abort = { aborted.set(true) }) {
                started.countDown()
                // Ignores cancellation like a blocking call, but finishes on its own soon.
                Thread.sleep(300)
            }
        }
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue()
        withTimeout(5000) { caller.cancelAndJoin() }
        assertThat(aborted.get()).isFalse()
    }

    @Test
    fun abortOnCancelLeavesAFinishedBlockAlone() = runBlocking {
        val aborted = AtomicBoolean()
        repeat(100) {
            val result = abortOnCancel(graceMillis = 0, abort = { aborted.set(true) }) { 42 }
            assertThat(result).isEqualTo(42)
        }
        delay(100)
        assertThat(aborted.get()).isFalse()
    }
}
