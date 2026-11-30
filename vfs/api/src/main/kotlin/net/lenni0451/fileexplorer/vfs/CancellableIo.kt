package net.lenni0451.fileexplorer.vfs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private val detached = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Runs blocking IO (connecting to a server, indexing an archive) so that the caller can always be cancelled
 * right away. Blocking calls don't react to coroutine cancellation, so [block] runs detached: when the caller is
 * cancelled, it gets control back immediately and the work is cancelled cooperatively. Whatever it still
 * produces afterwards goes to [onAbandoned], which closes it by default.
 *
 * A caller that is already cancelled doesn't start [block] at all, unless [alwaysStart] is set: for a block that
 * takes over a resource and has to run to release it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun <T> cancellableIo(
    onAbandoned: (T) -> Unit = { (it as? AutoCloseable)?.close() },
    alwaysStart: Boolean = false,
    block: suspend CoroutineScope.() -> T,
): T {
    if (!alwaysStart) currentCoroutineContext().ensureActive()
    // Whoever comes second, the result or the caller giving up, makes sure the result isn't leaked.
    val state = AtomicInteger(RUNNING)
    val work = detached.async(start = if (alwaysStart) CoroutineStart.ATOMIC else CoroutineStart.DEFAULT) {
        val result = block()
        if (!state.compareAndSet(RUNNING, DELIVERED)) runCatching { onAbandoned(result) }
        result
    }
    try {
        return work.await()
    } catch (e: CancellationException) {
        if (!currentCoroutineContext().isActive) {
            if (state.compareAndSet(RUNNING, ABANDONED)) {
                work.cancel()
            } else {
                // The result was handed over just as the caller was cancelled.
                work.invokeOnCompletion { cause -> if (cause == null) runCatching { onAbandoned(work.getCompleted()) } }
            }
        }
        throw e
    }
}

/**
 * Runs the blocking [block] and calls [abort] from another thread if the caller is cancelled and [block] still
 * hasn't returned [graceMillis] later, e.g. closing the socket [block] waits on, so that it fails instead of
 * holding its resources until the other side answers. The grace keeps what was about to finish anyway (and
 * whatever is costly to set up again, like a login) from being torn down. [abort] is never called once [block]
 * has returned. Use it inside [cancellableIo], so the caller itself never waits for any of this.
 */
suspend fun <T> abortOnCancel(graceMillis: Long, abort: () -> Unit, block: suspend () -> T): T {
    val finished = AtomicBoolean(false)
    var result: Result<T>? = null
    try {
        coroutineScope {
            // Undispatched, so it is waiting before the block starts and can't miss an early cancellation.
            val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    if (!finished.get()) {
                        withContext(NonCancellable) {
                            withTimeoutOrNull(graceMillis) { while (!finished.get()) delay(ABORT_POLL_MILLIS) }
                        }
                        if (!finished.get()) runCatching(abort)
                    }
                }
            }
            try {
                result = runCatching { block() }
            } finally {
                finished.set(true)
                watcher.cancel()
            }
        }
    } catch (e: CancellationException) {
        // A cancelled scope throws even though the block finished: what it produced (or threw) still counts, so
        // the caller can tell a clean finish (a connection fit for reuse) from an aborted one.
        result?.let { return it.getOrThrow() }
        throw e
    }
    return result!!.getOrThrow()
}

private const val ABORT_POLL_MILLIS = 20L
private const val RUNNING = 0
private const val DELIVERED = 1
private const val ABANDONED = 2
