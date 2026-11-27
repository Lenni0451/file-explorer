package net.lenni0451.fileexplorer.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the cached copies within the user's limits: when the app starts, after copies were made or the limits
 * changed, and every 15 minutes while the app runs (copies only appear while it does).
 */
@Singleton
class CacheCleaner @Inject constructor(
    private val copies: LocalCopies,
    private val settings: SettingsRepository,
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
            combine(settings.cache, copies.changes, ticks) { limits, _, _ -> limits }
                .debounce(SETTLE_MS)
                .collect { copies.prune(it) }
        }
    }

    private companion object {
        const val CHECK_INTERVAL_MS = 15 * 60 * 1000L
        const val SETTLE_MS = 2_000L
    }
}
