package net.lenni0451.fileexplorer.vfs.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.vfs.VfsException
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * One shared session per connection (for protocols that multiplex, like SMB and SFTP). Broken sessions are
 * reopened, unused ones closed after [idleMillis] (read at each check, so a changed setting applies right away).
 */
class SessionCache<S : Any>(
    private val open: suspend (RemoteConnection) -> S,
    private val isAlive: (S) -> Boolean,
    private val close: (S) -> Unit,
    private val idleMillis: () -> Long = { RemoteTimings.idleMillis },
) {
    inner class Lease internal constructor(private val holder: Holder<S>) {
        val session: S get() = holder.session
        private val released = AtomicBoolean(false)
        fun release() {
            if (released.compareAndSet(false, true)) {
                releaseHolder(holder)
            }
        }

        /** Keeps the session in use until the stream is closed. */
        fun wrap(input: InputStream): InputStream = object : FilterInputStream(input) {
            override fun close() = try { super.close() } finally { release() }
        }

        fun wrap(output: OutputStream): OutputStream = object : FilterOutputStream(output) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() = try { super.close() } finally { release() }
        }
    }

    class Holder<S>(val connection: RemoteConnection, val session: S) {
        @Volatile var lastUsed = System.currentTimeMillis()
        val users = AtomicInteger()
    }

    // Selecting a cached holder and taking a reference must be atomic with removing it for closure.
    private val state = Any()
    private val sessions = HashMap<Long, Holder<S>>()
    private val locks = ConcurrentHashMap<Long, Mutex>()

    init {
        reaper.scheduleWithFixedDelay({ closeIdle() }, IDLE_CHECK_MILLIS, IDLE_CHECK_MILLIS, TimeUnit.MILLISECONDS)
    }

    suspend fun lease(connection: RemoteConnection): Lease {
        val lock = locks.getOrPut(connection.id) { Mutex() }
        val holder = lock.withLock {
            val existing = synchronized(state) {
                sessions[connection.id]?.takeIf { it.connection == connection && isAlive(it.session) }
                    ?.also { it.users.incrementAndGet() }
            }
            if (existing != null) {
                existing
            } else {
                invalidate(connection.id)
                // Opening may suspend: no cache monitor is held while connecting to a server.
                Holder(connection, open(connection)).also {
                    it.users.incrementAndGet()
                    synchronized(state) { sessions[connection.id] = it }
                }
            }
        }
        return Lease(holder)
    }

    /** Runs [block] with the session; retries once on a fresh session if the old one turned out to be dead. */
    suspend fun <T> use(connection: RemoteConnection, block: suspend (S) -> T): T {
        val lease = lease(connection)
        try {
            return block(lease.session)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is VfsException && e !is VfsException.Io && e !is VfsException.Unreachable) throw e
            if (isAlive(lease.session)) throw e
        } finally {
            lease.release()
        }
        invalidate(connection.id)
        val retry = lease(connection)
        try {
            return block(retry.session)
        } finally {
            retry.release()
        }
    }

    fun invalidate(id: Long) {
        val unused = synchronized(state) {
            val holder = sessions.remove(id) ?: return
            // Open streams keep a retired session alive until their last lease is released.
            if (holder.users.get() == 0) holder else {
                retired += holder
                null
            }
        }
        unused?.let(::closeHolder)
    }

    private val retired = HashSet<Holder<S>>()

    private fun releaseHolder(holder: Holder<S>) {
        val unused = synchronized(state) {
            holder.lastUsed = System.currentTimeMillis()
            holder.users.decrementAndGet() == 0 && retired.remove(holder)
        }
        if (unused) closeHolder(holder)
    }

    /** Removes idle sessions atomically with acquisition; the clock is supplied in tests. */
    internal fun closeIdle(now: Long = System.currentTimeMillis()) {
        val idle = idleMillis()
        val unused = synchronized(state) {
            val expired = sessions.values.filter { it.users.get() == 0 && now - it.lastUsed > idle }
            expired.forEach { sessions.remove(it.connection.id) }
            val released = retired.filter { it.users.get() == 0 }
            retired.removeAll(released.toSet())
            expired + released
        }
        unused.forEach(::closeHolder)
    }

    private fun closeHolder(holder: Holder<S>) {
        runCatching { close(holder.session) }
    }

    companion object {
        /** How often idle sessions are looked for; how long they may idle is [idleMillis]. */
        private const val IDLE_CHECK_MILLIS = 5_000L

        private val reaper = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "remote-session-reaper").apply { isDaemon = true }
        }
    }
}
