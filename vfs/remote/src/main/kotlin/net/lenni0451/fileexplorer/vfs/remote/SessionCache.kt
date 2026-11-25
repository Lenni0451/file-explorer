package net.lenni0451.fileexplorer.vfs.remote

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
 * reopened, unused ones closed after [idleMillis].
 */
class SessionCache<S : Any>(
    private val open: suspend (RemoteConnection) -> S,
    private val isAlive: (S) -> Boolean,
    private val close: (S) -> Unit,
    private val idleMillis: Long = DEFAULT_IDLE_MILLIS,
) {
    inner class Lease internal constructor(private val holder: Holder<S>) {
        val session: S get() = holder.session
        private val released = AtomicBoolean(false)
        fun release() {
            if (released.compareAndSet(false, true)) {
                holder.lastUsed = System.currentTimeMillis()
                holder.users.decrementAndGet()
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

    private val sessions = ConcurrentHashMap<Long, Holder<S>>()
    private val locks = ConcurrentHashMap<Long, Mutex>()

    init {
        reaper.scheduleWithFixedDelay(::closeIdle, idleMillis, idleMillis / 2, TimeUnit.MILLISECONDS)
    }

    suspend fun lease(connection: RemoteConnection): Lease {
        val lock = locks.getOrPut(connection.id) { Mutex() }
        val holder = lock.withLock {
            val existing = sessions[connection.id]
            if (existing != null && existing.connection == connection && isAlive(existing.session)) {
                existing
            } else {
                if (existing != null) retire(connection.id, existing)
                Holder(connection, open(connection)).also { sessions[connection.id] = it }
            }.also { it.users.incrementAndGet() }
        }
        return Lease(holder)
    }

    /** Runs [block] with the session; retries once on a fresh session if the old one turned out to be dead. */
    suspend fun <T> use(connection: RemoteConnection, block: suspend (S) -> T): T {
        val lease = lease(connection)
        try {
            return block(lease.session)
        } catch (e: Exception) {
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
        sessions[id]?.let { retire(id, it) }
    }

    private fun retire(id: Long, holder: Holder<S>) {
        sessions.remove(id, holder)
        // Sessions still used by open streams close when those finish; closing under them would break transfers.
        if (holder.users.get() == 0) runCatching { close(holder.session) } else retired += holder
    }

    private val retired = ConcurrentHashMap.newKeySet<Holder<S>>()

    private fun closeIdle() {
        val now = System.currentTimeMillis()
        for ((id, holder) in sessions) {
            if (holder.users.get() == 0 && now - holder.lastUsed > idleMillis) {
                if (sessions.remove(id, holder)) runCatching { close(holder.session) }
            }
        }
        retired.removeAll { holder ->
            (holder.users.get() == 0).also { if (it) runCatching { close(holder.session) } }
        }
    }

    companion object {
        const val DEFAULT_IDLE_MILLIS = 120_000L

        private val reaper = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "remote-session-reaper").apply { isDaemon = true }
        }
    }
}
