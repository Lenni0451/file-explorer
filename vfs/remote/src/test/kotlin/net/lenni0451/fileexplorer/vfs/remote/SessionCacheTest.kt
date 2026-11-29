package net.lenni0451.fileexplorer.vfs.remote

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SessionCacheTest {
    private class Session { val closes = AtomicInteger() }
    private val connection = RemoteConnection(id = 1, protocol = RemoteProtocol.SFTP, host = "test")

    @Test
    fun cancellationIsNotRetriedEvenWhenSessionIsDead(): Unit = runBlocking {
        var attempts = 0
        var opens = 0
        val cache = SessionCache(
            open = { _: RemoteConnection -> opens++; Session() },
            isAlive = { false },
            close = { it.closes.incrementAndGet(); Unit },
        )
        val cancelled = CancellationException("cancelled")
        val thrown = assertThrows(CancellationException::class.java) {
            runBlocking { cache.use(connection) { attempts++; throw cancelled } }
        }
        assertThat(thrown).isSameInstanceAs(cancelled)
        assertThat(attempts).isEqualTo(1)
        assertThat(opens).isEqualTo(1)
        cache.invalidate(connection.id)
    }

    @Test
    fun reaperCannotCloseAHolderBeingAcquired() = acquisitionRace(invalidate = false)

    @Test
    fun invalidationCannotCloseAHolderBeingAcquired() = acquisitionRace(invalidate = true)

    private fun acquisitionRace(invalidate: Boolean): Unit = runBlocking {
        val checking = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val cache = SessionCache(
            open = { _: RemoteConnection -> Session() },
            isAlive = { checking.countDown(); check(proceed.await(5, TimeUnit.SECONDS)); true },
            close = { it.closes.incrementAndGet(); Unit },
        )
        val original = cache.lease(connection).also { it.release() }.session
        val threads = Executors.newFixedThreadPool(2)
        try {
            val acquiring = threads.submit<SessionCache<Session>.Lease> { runBlocking { cache.lease(connection) } }
            check(checking.await(5, TimeUnit.SECONDS))
            val cleanupStarted = CountDownLatch(1)
            val cleanup = threads.submit {
                cleanupStarted.countDown()
                if (invalidate) cache.invalidate(connection.id) else cache.closeIdle(Long.MAX_VALUE)
            }
            check(cleanupStarted.await(5, TimeUnit.SECONDS))
            // The liveness check is holding acquisition midway. Give cleanup a chance to expose the old race.
            try { cleanup.get(100, TimeUnit.MILLISECONDS) } catch (_: java.util.concurrent.TimeoutException) { }
            proceed.countDown()
            val lease = acquiring.get(5, TimeUnit.SECONDS)
            cleanup.get(5, TimeUnit.SECONDS)
            assertThat(lease.session).isSameInstanceAs(original)
            assertThat(original.closes.get()).isEqualTo(0)
            lease.release()
            cache.invalidate(connection.id)
            assertThat(original.closes.get()).isEqualTo(1)
        } finally {
            proceed.countDown()
            threads.shutdownNow()
        }
    }

    @Test
    fun retiredSessionClosesOnlyWhenLastStreamCloses(): Unit = runBlocking {
        val cache = SessionCache(open = { _: RemoteConnection -> Session() }, isAlive = { true }, close = { it.closes.incrementAndGet(); Unit })
        val first = cache.lease(connection)
        val second = cache.lease(connection)
        val stream = first.wrap(ByteArrayInputStream(byteArrayOf(1)))
        cache.invalidate(connection.id)
        cache.invalidate(connection.id)
        cache.closeIdle(Long.MAX_VALUE)
        val fresh = cache.lease(connection)
        assertThat(fresh.session).isNotSameInstanceAs(first.session)
        assertThat(first.session.closes.get()).isEqualTo(0)
        stream.close()
        stream.close()
        assertThat(first.session.closes.get()).isEqualTo(0)
        second.release()
        second.release()
        assertThat(first.session.closes.get()).isEqualTo(1)
        fresh.release()
        cache.closeIdle(Long.MAX_VALUE)
        cache.closeIdle(Long.MAX_VALUE)
        assertThat(fresh.session.closes.get()).isEqualTo(1)
    }

    @Test
    fun changedConnectionRetiresAnActiveSessionWithoutBreakingIt(): Unit = runBlocking {
        val cache = SessionCache(open = { _: RemoteConnection -> Session() }, isAlive = { true }, close = { it.closes.incrementAndGet(); Unit })
        val old = cache.lease(connection)
        val changed = cache.lease(connection.copy(password = "new"))
        assertThat(old.session.closes.get()).isEqualTo(0)
        old.release()
        assertThat(old.session.closes.get()).isEqualTo(1)
        changed.release()
        cache.invalidate(connection.id)
        assertThat(changed.session.closes.get()).isEqualTo(1)
    }
}
