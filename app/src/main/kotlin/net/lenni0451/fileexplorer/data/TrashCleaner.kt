package net.lenni0451.fileexplorer.data

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.OperationSettings
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.ops.TrashRecord
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.StorageVolumes
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Empties the recycle bin by the user's limits (age, total size). Runs when the app starts, whenever the bin or
 * the limits change, and every hour while the app process lives. Nothing ends up in the bin without the app
 * running (the servers run inside it too), so no separate background job is needed.
 */
@Singleton
class TrashCleaner @Inject constructor(
    private val trash: TrashRepository,
    private val settings: SettingsRepository,
    private val registry: VfsRegistry,
    private val volumes: StorageVolumes,
    @ApplicationScope private val scope: CoroutineScope,
) {
    @OptIn(FlowPreview::class)
    fun start() {
        val ticks = flow {
            while (true) {
                emit(Unit)
                delay(CHECK_INTERVAL_MS)
            }
        }
        scope.launch {
            withContext(Dispatchers.IO) { trash.recoverPending(registry) }
            combine(settings.operations, trash.items, ticks) { limits, items, _ -> limits to items }
                // A big delete adds many records in a row; look once it has settled.
                .debounce(SETTLE_MS)
                .collect { (limits, items) ->
                    withContext(Dispatchers.IO) {
                        trash.recoverPending(registry)
                        clean(limits, items)
                    }
                }
        }
    }

    private suspend fun clean(limits: OperationSettings, items: List<TrashRecord>) {
        val doomed = expired(items, limits, System.currentTimeMillis())
        if (doomed.isEmpty()) return
        // Items on drives that aren't plugged in stay: they can't be deleted, and their records must not be lost.
        val mounted = volumes.mounted()
        val deletable = doomed.filter { volumes.volumeOf(it.trashPath, mounted) != null }
        val gone = mutableListOf<String>()
        for (record in deletable) {
            try {
                registry.fileSystemFor(record.trashPath).delete(record.trashPath)
                gone += record.id
            } catch (_: VfsException.NotFound) {
                gone += record.id
            } catch (e: Exception) {
                Log.w(TAG, "Could not empty ${record.trashPath} from the recycle bin", e)
            }
        }
        if (gone.isNotEmpty()) trash.remove(gone)
    }

    companion object {
        private const val TAG = "TrashCleaner"
        private const val CHECK_INTERVAL_MS = 60 * 60 * 1000L
        private const val SETTLE_MS = 3_000L
        private const val DAY_MS = 24 * 60 * 60 * 1000L

        /**
         * The items that have to go: everything older than the age limit, then the oldest of the rest until the
         * bin fits the size limit. Items of unknown size count as empty.
         */
        fun expired(items: List<TrashRecord>, limits: OperationSettings, now: Long): List<TrashRecord> {
            val cutoff = if (limits.trashMaxAgeDays > 0) now - limits.trashMaxAgeDays * DAY_MS else Long.MIN_VALUE
            val (old, kept) = items.partition { it.deletedAt < cutoff }
            if (limits.trashMaxSizeBytes <= 0) return old
            val maxBytes = limits.trashMaxSizeBytes
            var total = 0L
            val tooMuch = kept.sortedByDescending { it.deletedAt }.filter { record ->
                total += record.size.coerceAtLeast(0)
                total > maxBytes
            }
            return old + tooMuch
        }
    }
}
