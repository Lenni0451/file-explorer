package net.lenni0451.fileexplorer.vfs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicInteger

private val detached = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Runs blocking IO (connecting to a server, indexing an archive) so that the caller can always be cancelled
 * right away. Blocking calls don't react to coroutine cancellation, so [block] runs detached: when the caller is
 * cancelled, it gets control back immediately and the work is cancelled cooperatively. Whatever it still
 * produces afterwards goes to [onAbandoned], which closes it by default.
 */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun <T> cancellableIo(
    onAbandoned: (T) -> Unit = { (it as? AutoCloseable)?.close() },
    block: suspend CoroutineScope.() -> T,
): T {
    // Whoever comes second, the result or the caller giving up, makes sure the result isn't leaked.
    val state = AtomicInteger(RUNNING)
    // Resource-taking blocks must enter their cleanup scope even if cancellation wins before dispatch.
    val work = detached.async(start = CoroutineStart.ATOMIC) {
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

private const val RUNNING = 0
private const val DELIVERED = 1
private const val ABANDONED = 2
