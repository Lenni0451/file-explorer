package net.lenni0451.fileexplorer.ui.external

import net.lenni0451.fileexplorer.ui.open.DownloadHost
import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.MainViewModel
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.ui.theme.FileExplorerTheme
import net.lenni0451.fileexplorer.core.ui.theme.isDarkTheme
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.ops.ImportItem
import net.lenni0451.fileexplorer.ops.OperationRequest
import net.lenni0451.fileexplorer.ops.OperationService
import net.lenni0451.fileexplorer.ops.OperationsController
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswordHost
import net.lenni0451.fileexplorer.ui.common.FileShare
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileReplacement
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.ContentFileSystem
import javax.inject.Inject

/** Shared setup: the app's theme and edge-to-edge, around [content]. */
private fun ComponentActivity.setThemedContent(viewModel: MainViewModel, content: @Composable () -> Unit) {
    setContent {
        val appearance by viewModel.appearance.collectAsStateWithLifecycle()
        val current = appearance ?: return@setContent
        val dark = current.isDarkTheme()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
        )
        FileExplorerTheme(appearance = current) {
            content()
            ArchivePasswordHost()
            DownloadHost()
        }
    }
}

/** Answers GET_CONTENT / PICK: other apps let the user choose files with File Explorer. */
@AndroidEntryPoint
class PickerActivity : ComponentActivity() {
    private val mainViewModel: MainViewModel by viewModels()
    @Inject lateinit var copies: LocalCopies

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mimeTypes = intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList()?.ifEmpty { null }
            ?: listOf(intent.type ?: "*/*")
        val multiple = intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
        val mode = ExternalMode.Pick(mimeTypes, multiple, ::deliver)
        setThemedContent(mainViewModel) {
            ExternalNavHost(mode, onClose = { setResult(RESULT_CANCELED); finish() })
        }
    }

    private fun deliver(entries: List<FileEntry>) {
        lifecycleScope.launch {
            val uris = try {
                // Files inside archives only exist as cached copies for other apps.
                entries.map { FileShare.contentUri(this@PickerActivity, copies.localEntry(it).path) }
            } catch (_: VfsException.PasswordRequired) {
                return@launch // the next tap works once the password was entered
            } catch (e: CancellationException) {
                throw e // The download was cancelled: nothing failed.
            } catch (_: Exception) {
                Toast.makeText(this@PickerActivity, R.string.external_pick_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (uris.isEmpty()) return@launch
            val result = Intent().setData(uris.first()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            result.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            setResult(RESULT_OK, result)
            finish()
        }
    }
}

/** Share target ("Save to File Explorer"): stores shared files (or text) in a folder the user picks. */
@AndroidEntryPoint
class SaveActivity : ComponentActivity() {
    private val mainViewModel: MainViewModel by viewModels()
    @Inject lateinit var operations: OperationsController
    @Inject lateinit var content: ContentFileSystem
    @Inject lateinit var registry: VfsRegistry

    private val streams: List<Uri> by lazy {
        when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
    }
    private val text: String? by lazy { intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val count = streams.size.takeIf { it > 0 } ?: if (text != null) 1 else 0
        if (count == 0) {
            finish()
            return
        }
        setThemedContent(mainViewModel) {
            ExternalNavHost(ExternalMode.Save(count, ::save), onClose = ::finish)
        }
    }

    private fun save(folder: VfsPath) {
        lifecycleScope.launch {
            if (streams.isNotEmpty()) saveStreams(folder) else saveText(folder)
            finish()
        }
    }

    private suspend fun saveStreams(folder: VfsPath) {
        val items = withContext(Dispatchers.IO) {
            streams.mapNotNull { uri ->
                if (isPrivateFile(uri)) return@mapNotNull null
                // file:// URIs are percent-encoded ("My%20file.txt"); content URIs are their own path.
                val path = runCatching { if (uri.scheme == "file") VfsPath.local(uri.path!!) else VfsPath.parse(uri.toString()) }
                    .getOrNull() ?: return@mapNotNull null
                val name = content.describe(uri).first ?: uri.lastPathSegment ?: "file"
                ImportItem(path, name)
            }
        }
        if (items.isEmpty()) {
            Toast.makeText(this, R.string.external_save_failed, Toast.LENGTH_SHORT).show()
            return
        }
        operations.start(OperationRequest.Import(items, folder))
        // The read permission for the shared URIs belongs to this activity, which is about to close. Handing them
        // to the operation service keeps them readable until the job is done.
        val grant = Intent(this, OperationService::class.java)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        grant.clipData = ClipData.newRawUri(null, streams.first()).apply { streams.drop(1).forEach { addItem(ClipData.Item(it)) } }
        runCatching { startForegroundService(grant) }
        Toast.makeText(this, getString(R.string.external_saving_to, folder.name.ifEmpty { folder.path }), Toast.LENGTH_SHORT).show()
    }

    /** Shared text without a file becomes a .txt file named after its subject. */
    private suspend fun saveText(folder: VfsPath) {
        val body = text ?: return
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.take(60)?.replace('/', '_')?.trim()
        val base = subject?.takeIf { VfsPath.isValidName("$it.txt") } ?: getString(R.string.external_shared_text_name)
        val ok = withContext(Dispatchers.IO) {
            try {
                val fs = registry.fileSystemFor(folder)
                var target = folder.child("$base.txt")
                var n = 1
                while (fs.stat(target) != null) target = folder.child("$base (${n++}).txt")
                // Through a temporary file like every other save: a failure leaves no half-written file.
                FileReplacement.write(fs, target, overwrite = false, discardIfNew = true) { it.write(body.toByteArray()) }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
        // Browsers showing the folder reload, and the media index learns about the file.
        if (ok) operations.engine.notifyChanged(setOf(folder))
        Toast.makeText(this, if (ok) R.string.external_saved else R.string.external_save_failed, Toast.LENGTH_SHORT).show()
    }
}

/**
 * A file:// URI into this app's own data (any app can send one): saving or opening it would expose or change the
 * app's private files, such as its database.
 */
internal fun Context.isPrivateFile(uri: Uri): Boolean {
    if (uri.scheme != "file") return false
    val path = uri.path ?: return true
    val file = runCatching { java.io.File(path).canonicalFile }.getOrNull() ?: return true
    val own = listOfNotNull(applicationInfo.dataDir, applicationInfo.deviceProtectedDataDir, filesDir.parent)
        .mapNotNull { runCatching { java.io.File(it).canonicalFile }.getOrNull() }
    return own.any { file.startsWith(it) }
}
