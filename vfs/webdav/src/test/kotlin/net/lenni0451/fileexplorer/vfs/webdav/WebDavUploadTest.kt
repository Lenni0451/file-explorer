package net.lenni0451.fileexplorer.vfs.webdav

import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.DiscardableStream
import net.lenni0451.fileexplorer.vfs.VfsPath
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class WebDavUploadTest {
    @Test fun uploadsLargerThanThePipeAreComplete(): Unit = runBlocking {
        withServer { server, provider, path ->
            val received = CompletableDeferred<ByteArray>()
            server.createContext("/") { exchange ->
                received.complete(exchange.requestBody.use { it.readBytes() })
                exchange.sendResponseHeaders(201, -1)
                exchange.close()
            }
            val bytes = ByteArray(3_000_000) { (it % 251).toByte() }
            // A stream may outlive the coroutine that opened it; registration must not keep that job alive.
            val out = withContext(Dispatchers.IO) { provider.fileSystemFor(path).openWrite(path) }
            out.use { it.write(bytes) }
            assertThat(withTimeout(5000) { received.await() }).isEqualTo(bytes)
        }
    }

    @Test fun cancellingBlockedWriteAbortsTransport(): Unit = runBlocking {
        blockedUpload(closeBlocked = false)
    }

    @Test fun cancellingAcknowledgementWaitUnblocksClose(): Unit = runBlocking {
        blockedUpload(closeBlocked = true)
    }

    private suspend fun blockedUpload(closeBlocked: Boolean) {
        withServer { server, provider, path ->
            val release = CountDownLatch(1)
            val requestArrived = CompletableDeferred<Unit>()
            server.createContext("/") { exchange ->
                requestArrived.complete(Unit)
                if (closeBlocked) exchange.requestBody.use { it.readBytes() }
                release.await(10, TimeUnit.SECONDS)
                exchange.close()
            }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val startedIo = CompletableDeferred<Unit>()
            val stoppedIo = CompletableDeferred<Unit>()
            val operation = scope.launch {
                val out = provider.fileSystemFor(path).openWrite(path)
                try {
                    startedIo.complete(Unit)
                    if (closeBlocked) {
                        out.write(byteArrayOf(1, 2, 3))
                        out.close()
                    } else {
                        val chunk = ByteArray(256 * 1024)
                        repeat(256) { out.write(chunk) }
                    }
                } catch (_: IOException) {
                    // Cancellation must break blocking OutputStream calls, independently of checkpoints.
                } finally {
                    runCatching { out.close() }
                    stoppedIo.complete(Unit)
                }
            }
            try {
                withTimeout(5000) { requestArrived.await(); startedIo.await() }
                assertThat(withTimeoutOrNull(200) { stoppedIo.await() }).isNull()
                operation.cancel()
                withTimeout(2000) { stoppedIo.await(); operation.join() }
            } finally {
                operation.cancel()
                release.countDown()
                scope.cancel()
            }
        }
    }

    @Test fun discardAbortsWithoutWaitingForServer(): Unit = runBlocking {
        withServer { server, provider, path ->
            val release = CountDownLatch(1)
            server.createContext("/") { exchange -> release.await(10, TimeUnit.SECONDS); exchange.close() }
            try {
                val out = provider.fileSystemFor(path).openWrite(path)
                (out as DiscardableStream).discard()
                val error = runCatching { out.close() }.exceptionOrNull()
                assertThat(error).isInstanceOf(IOException::class.java)
                out.close()
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun serverRejectionIsReportedAtClose(): Unit = runBlocking {
        withServer { server, provider, path ->
            server.createContext("/") { exchange ->
                exchange.requestBody.use { it.readBytes() }
                exchange.sendResponseHeaders(403, -1)
                exchange.close()
            }
            val out = provider.fileSystemFor(path).openWrite(path)
            out.write(byteArrayOf(1))
            val error = runCatching { out.close() }.exceptionOrNull()
            assertThat(error).isInstanceOf(IOException::class.java)
            assertThat(error!!.message).contains("Access denied")
        }
    }

    private suspend fun withServer(block: suspend (HttpServer, WebDavFileSystemProvider, VfsPath) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        server.start()
        val connection = RemoteConnection(id = 1, protocol = RemoteProtocol.WEBDAV, host = "http://127.0.0.1:${server.address.port}")
        val provider = WebDavFileSystemProvider { connection }
        try {
            block(server, provider, VfsPath.of("webdav", "1", "/upload.bin"))
        } finally {
            provider.invalidate(1)
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
