package net.lenni0451.fileexplorer.ui.archive

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.archive.ArchiveFileSystem
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Asks for archive passwords from anywhere (browsing, opening, extracting); [ArchivePasswordHost] shows the
 * dialog. Passwords are kept in memory only, for as long as the app process lives.
 */
@Singleton
class ArchivePasswords @Inject constructor(private val archives: ArchiveFileSystem) {
    data class Request(val archive: VfsPath, val wrong: Boolean, val then: (() -> Unit)?)

    private val _request = MutableStateFlow<Request?>(null)
    val request: StateFlow<Request?> = _request.asStateFlow()

    private val _unlocked = MutableSharedFlow<VfsPath>(extraBufferCapacity = 8)

    /** Archives that just got a password; screens showing them reload. */
    val unlocked: SharedFlow<VfsPath> = _unlocked.asSharedFlow()

    /** Asks for the password of [archive]; [then] runs once one was entered. */
    fun ask(archive: VfsPath, wrong: Boolean = false, then: (() -> Unit)? = null) {
        _request.value = Request(archive, wrong, then)
    }

    fun submit(password: String) {
        val request = _request.value ?: return
        _request.value = null
        archives.setPassword(request.archive, password)
        _generation.value++
        _unlocked.tryEmit(request.archive)
        request.then?.invoke()
    }

    fun dismiss() {
        _request.value = null
    }

    private val askedUpFront = mutableSetOf<VfsPath>()

    /** Number of passwords entered so far; content (thumbnails, images) that failed before reloads when it changes. */
    private val _generation = MutableStateFlow(0)
    val generation: StateFlow<Int> = _generation.asStateFlow()

    /**
     * Archives whose file names are readable but whose content is encrypted: ask once when they are entered,
     * so previews work right away instead of silently failing.
     */
    suspend fun askIfLocked(archive: VfsPath) {
        if (!archives.needsPassword(archive)) return
        if (synchronized(askedUpFront) { askedUpFront.add(archive) }) ask(archive)
    }
}
