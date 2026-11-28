package net.lenni0451.fileexplorer.ui.open

import net.lenni0451.fileexplorer.data.ApkInstaller
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import net.lenni0451.fileexplorer.core.model.ApkAction
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.data.settings.ViewOptionsRepository
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import net.lenni0451.fileexplorer.ui.openwith.OpenWithController
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.FileListing
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decides how a tapped file opens: built-in viewers where enabled, otherwise other apps. Screens collect
 * [actions] for the cases that need navigation.
 */
@Singleton
class FileOpener @Inject constructor(
    private val installer: ApkInstaller,
    private val settings: SettingsRepository,
    private val openWith: OpenWithController,
    private val viewers: InternalViewers,
    private val openActions: OpenActions,
) {
    val actions: SharedFlow<OpenAction> = openActions.actions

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
        val enabled = settings.viewers.first()
        // A bundle of split APKs is a zip by type, but taps on it mean what they mean for an APK.
        if (ApkInstaller.isBundle(entry)) {
            when (enabled.apkAction) {
                ApkAction.DETAILS -> openActions.emit(OpenAction.ShowApk(entry.path))
                ApkAction.INSTALL -> installer.install(entry)
                ApkAction.OPEN_WITH -> openWith.open(entry, container = container, visible = visible)
            }
            return
        }
        val viewer = if (entry.mimeType == InternalViewer.PDF_MIME) {
            InternalViewer.PDF_VIEWER.takeIf { enabled.builtInPdfViewer }
        } else when (entry.kind) {
            FileKind.IMAGE -> InternalViewer.IMAGE_VIEWER.takeIf { enabled.builtInImageViewer }
            FileKind.AUDIO, FileKind.VIDEO -> InternalViewer.PLAYER.takeIf { enabled.builtInPlayer }
            FileKind.TEXT, FileKind.CODE -> InternalViewer.TEXT_EDITOR.takeIf { enabled.builtInTextEditor }
            FileKind.ARCHIVE -> {
                if (enabled.browseArchives && ArchivePaths.isArchive(entry.name)) {
                    val root = ArchivePaths.root(entry.path)
                    if (browse != null) browse(root) else openActions.emit(OpenAction.Browse(root))
                    return
                }
                null
            }
            FileKind.APK -> when (enabled.apkAction) {
                ApkAction.DETAILS -> {
                    openActions.emit(OpenAction.ShowApk(entry.path))
                    return
                }
                ApkAction.INSTALL -> {
                    // With "install without asking" this goes through extended access.
                    installer.install(entry)
                    return
                }
                ApkAction.OPEN_WITH -> null
            }
            else -> null
        }
        // A file type with an "always use" choice in "Open with" opens with that, also over the built-in viewer.
        if (viewer != null && !openWith.hasDefault(entry)) {
            viewers.open(viewer, entry, container, visible)
        } else {
            openWith.open(entry, container = container, visible = visible)
        }
    }
}

/** Lists a container the way the browser shows it: with its resolved view options (sort order, hidden files). */
@Singleton
class FolderContents @Inject constructor(
    private val registry: VfsRegistry,
    private val viewOptions: ViewOptionsRepository,
) {
    suspend fun stat(path: VfsPath): FileEntry? = try {
        registry.fileSystemFor(path).stat(path)
    } catch (_: VfsException) {
        null
    }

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
