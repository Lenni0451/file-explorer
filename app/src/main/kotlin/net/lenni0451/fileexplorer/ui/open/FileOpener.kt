package net.lenni0451.fileexplorer.ui.open

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.di.ApplicationScope
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.data.settings.ViewOptionsRepository
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.player.PlayerController
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswords
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import net.lenni0451.fileexplorer.ui.openwith.OpenWithController
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.FileListing
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.remote.RemotePaths
import javax.inject.Inject
import javax.inject.Singleton

/** Something the UI has to do to show an opened file. */
sealed interface OpenAction {
    /** Show [file] in the image viewer, paging through the images of [container]. */
    data class ShowImage(val container: VfsPath, val file: VfsPath) : OpenAction

    /** Show the content of an archive like a folder. */
    data class Browse(val path: VfsPath) : OpenAction
}

/**
 * Decides how a tapped file opens: built-in viewers where enabled, otherwise other apps. Screens collect
 * [actions] for the cases that need navigation.
 */
@Singleton
class FileOpener @Inject constructor(
    private val settings: SettingsRepository,
    private val openWith: OpenWithController,
    private val player: PlayerController,
    private val contents: FolderContents,
    private val copies: LocalCopies,
    private val passwords: ArchivePasswords,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _actions = MutableSharedFlow<OpenAction>(extraBufferCapacity = 1)
    val actions: SharedFlow<OpenAction> = _actions.asSharedFlow()

    /**
     * Opens [entry], which is shown inside [container] (a folder or a library category). [visible] is the
     * container's content as currently displayed (sorted and filtered); if null it is listed again.
     * [browse] shows a folder (an archive's content) in place; without it a new browser opens.
     */
    suspend fun open(
        entry: FileEntry,
        container: VfsPath,
        visible: List<FileEntry>? = null,
        browse: ((VfsPath) -> Unit)? = null,
    ) {
        val viewers = settings.viewers.first()
        when (entry.kind) {
            FileKind.IMAGE -> if (viewers.builtInImageViewer) {
                _actions.emit(OpenAction.ShowImage(container, entry.path))
                return
            }
            FileKind.AUDIO, FileKind.VIDEO -> if (viewers.builtInPlayer) {
                if (entry.path.scheme == VfsPath.SCHEME_FILE || RemotePaths.isRemote(entry.path)) {
                    // Network shares stream directly.
                    player.playFrom(entry, visible ?: contents.list(container))
                } else {
                    // Not streamable yet (archives): play a local copy on its own.
                    val local = localCopy(entry) { open(entry, container, visible, browse) } ?: return
                    player.playFrom(local, listOf(local))
                }
                return
            }
            FileKind.ARCHIVE -> if (viewers.browseArchives && ArchivePaths.isArchive(entry.name)) {
                val root = ArchivePaths.root(entry.path)
                if (browse != null) browse(root) else _actions.emit(OpenAction.Browse(root))
                return
            }
            FileKind.APK -> if (viewers.apkDirectInstall && openWith.install(entry)) return
            else -> Unit
        }
        openWith.open(entry)
    }

    private suspend fun localCopy(entry: FileEntry, retry: suspend () -> Unit): FileEntry? = try {
        copies.localEntry(entry)
    } catch (e: VfsException.PasswordRequired) {
        passwords.ask(e.path, e.wrong) { scope.launch { retry() } }
        null
    } catch (_: Exception) {
        null
    }
}

/** Lists a container the way the browser shows it: with its resolved view options (sort order, hidden files). */
@Singleton
class FolderContents @Inject constructor(
    private val registry: VfsRegistry,
    private val viewOptions: ViewOptionsRepository,
) {
    suspend fun list(container: VfsPath): List<FileEntry> {
        val entries = try {
            registry.fileSystemFor(container).list(container)
        } catch (_: VfsException) {
            return emptyList()
        }
        val options = viewOptions.snapshot.first().resolve(container.toString()).options
        return FileListing.apply(entries, options)
    }
}
