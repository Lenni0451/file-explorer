package net.lenni0451.fileexplorer.vfs.remote

import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.FileSystemProvider
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.cancellableIo
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException

/** Looks up saved connections; implemented by the app's connection repository. */
fun interface ConnectionSource {
    suspend fun connection(id: Long): RemoteConnection?
}

/** Paths of remote connections: `<scheme>://<connection id>/<path on the server>`. */
object RemotePaths {
    fun root(connection: RemoteConnection): VfsPath = VfsPath.of(connection.protocol.scheme, connection.id.toString(), "")

    fun connectionId(path: VfsPath): Long? =
        if (RemoteProtocol.forScheme(path.scheme) != null) path.authority.toLongOrNull() else null

    fun isRemote(path: VfsPath): Boolean = connectionId(path) != null

    /** The server-side path, always absolute with `/` separators. */
    fun serverPath(path: VfsPath): String = path.path
}

/**
 * A provider for one remote protocol. File systems are per connection; sessions are opened lazily on first use
 * and closed again when idle.
 */
abstract class RemoteFileSystemProvider(protected val connections: ConnectionSource) : FileSystemProvider {
    abstract val protocol: RemoteProtocol
    final override val scheme: String get() = protocol.scheme

    private val fileSystems = ConcurrentHashMap<Long, FileSystem>()

    final override fun fileSystemFor(path: VfsPath): FileSystem {
        val id = path.authority.toLongOrNull() ?: throw VfsException.NotFound(path)
        return fileSystems.getOrPut(id) { createFileSystem(id) }
    }

    protected abstract fun createFileSystem(id: Long): FileSystem

    /** Where browsing [connection] starts: its configured folder, or the login folder of the server. */
    abstract suspend fun startPath(connection: RemoteConnection): VfsPath

    /** Logs in with [connection] (which may be unsaved) on a fresh session and lists its start folder. */
    abstract suspend fun test(connection: RemoteConnection)

    /** Drops open sessions of [id], e.g. after its settings changed. */
    abstract fun invalidate(id: Long)

    protected suspend fun connection(id: Long, path: VfsPath): RemoteConnection =
        connections.connection(id) ?: throw VfsException.NotFound(path)

    protected fun pathOf(connection: RemoteConnection, serverPath: String): VfsPath =
        VfsPath.of(connection.protocol.scheme, connection.id.toString(), serverPath)
}

/**
 * Runs [block] on the IO dispatcher, translating network errors into [VfsException]s. The caller can be cancelled
 * at any time, even while a connect waits for its timeout; see [cancellableIo].
 */
suspend fun <T> remoteIo(
    onAbandoned: (T) -> Unit = { (it as? AutoCloseable)?.close() },
    block: suspend () -> T,
): T = cancellableIo(onAbandoned) {
    try {
        block()
    } catch (e: VfsException) {
        throw e
    } catch (e: IOException) {
        throw e.toVfsException()
    }
}

fun Throwable.isNetworkFailure(): Boolean {
    var t: Throwable? = this
    while (t != null) {
        if (t is UnknownHostException || t is ConnectException || t is NoRouteToHostException ||
            t is SocketTimeoutException || t is TimeoutException
        ) return true
        t = t.cause
    }
    return false
}

fun Throwable.toVfsException(): VfsException = when {
    this is VfsException -> this
    isNetworkFailure() -> VfsException.Unreachable(rootMessage(), this)
    else -> VfsException.Io(rootMessage(), this)
}

fun Throwable.rootMessage(): String {
    var t: Throwable = this
    while (t.cause != null && t.cause !== t) t = t.cause!!
    // It has no message, and those of its wrappers only repeat class names (which R8 shortens).
    if (t is TimeoutException) return "timeout"
    return t.message ?: message ?: t.javaClass.simpleName
}
