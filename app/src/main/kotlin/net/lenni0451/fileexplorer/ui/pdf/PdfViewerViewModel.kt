package net.lenni0451.fileexplorer.ui.pdf

import android.content.Context
import androidx.core.net.toUri
import android.os.ParcelFileDescriptor
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.navigation.PdfViewerRoute
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswords
import net.lenni0451.fileexplorer.ui.openwith.OpenWithController
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.toFile
import javax.inject.Inject

sealed interface PdfViewerState {
    data object Loading : PdfViewerState

    /** The document is protected; [wrong] after a password that didn't fit. */
    data class Password(val wrong: Boolean) : PdfViewerState

    /** Protected, and this Android version's renderer can't open protected documents. */
    data object ProtectedUnsupported : PdfViewerState
    data class Failed(val reason: String) : PdfViewerState
    data class Ready(val document: PdfDocument) : PdfViewerState
}

@HiltViewModel
class PdfViewerViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val copies: LocalCopies,
    private val passwords: ArchivePasswords,
    private val openWithController: OpenWithController,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<PdfViewerRoute>()
    val path: VfsPath = VfsPath.parse(route.path)
    val title: String = route.title ?: path.name
    val entry = FileEntry(path, isDirectory = false)

    private val _state = MutableStateFlow<PdfViewerState>(PdfViewerState.Loading)
    val state: StateFlow<PdfViewerState> = _state.asStateFlow()

    /** The page shown at the top, kept across rotation and process death. */
    var page: Int
        get() = savedStateHandle[KEY_PAGE] ?: 0
        set(value) {
            savedStateHandle[KEY_PAGE] = value
        }

    private var loading: Job? = null

    init {
        load(null)
    }

    fun submitPassword(password: String) = load(password)

    fun retry() = load(null)

    private fun load(password: String?) {
        loading?.cancel()
        _state.value = PdfViewerState.Loading
        loading = viewModelScope.launch {
            _state.value = try {
                val fd = open()
                PdfViewerState.Ready(PdfDocument.open(fd, password))
            } catch (e: PdfPasswordException) {
                PdfViewerState.Password(e.wrong)
            } catch (_: PdfProtectedException) {
                PdfViewerState.ProtectedUnsupported
            } catch (e: VfsException.PasswordRequired) {
                // A PDF in an encrypted archive: the archive's password first, then this again.
                passwords.ask(e.path, e.wrong) { retry() }
                PdfViewerState.Failed(e.message ?: "")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                PdfViewerState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** A descriptor the renderer can seek in: the file itself, the providing app's, or a cached copy. */
    private suspend fun open(): ParcelFileDescriptor = withContext(Dispatchers.IO) {
        when (path.scheme) {
            VfsPath.SCHEME_FILE -> ParcelFileDescriptor.open(path.toFile(), ParcelFileDescriptor.MODE_READ_ONLY)
            "content" -> {
                val fd = context.contentResolver.openFileDescriptor(path.toString().toUri(), "r")
                // Not every provider hands out seekable descriptors (a pipe has no size); a copy always is one.
                if (fd != null && fd.statSize >= 0) {
                    fd
                } else {
                    fd?.close()
                    ParcelFileDescriptor.open(copies.fileFor(path), ParcelFileDescriptor.MODE_READ_ONLY)
                }
            }
            else -> ParcelFileDescriptor.open(copies.fileFor(path), ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    fun openWith() {
        viewModelScope.launch { openWithController.open(entry, forceChooser = true) }
    }

    /** Hands the document to [launch] as a local file (a copy for ones on shares or in archives). */
    fun withLocalCopy(launch: (FileEntry) -> Unit) {
        viewModelScope.launch {
            runCatching { copies.localEntry(entry) }.getOrNull()?.let(launch)
        }
    }

    override fun onCleared() {
        (_state.value as? PdfViewerState.Ready)?.document?.close()
    }

    private companion object {
        const val KEY_PAGE = "page"
    }
}
