package net.lenni0451.fileexplorer.data

import kotlinx.coroutines.flow.Flow
import net.lenni0451.fileexplorer.core.data.db.OpenWithDao
import net.lenni0451.fileexplorer.core.data.db.OpenWithDefaultEntity
import net.lenni0451.fileexplorer.core.data.db.OpenWithUsageEntity
import net.lenni0451.fileexplorer.core.model.OpenWithRanking
import javax.inject.Inject
import javax.inject.Singleton

/** One app that can open a file. */
data class AppChoice(val component: String, val label: String, val packageName: String)

@Singleton
class OpenWithRepository @Inject constructor(
    private val dao: OpenWithDao,
) {
    val defaults: Flow<List<OpenWithDefaultEntity>> = dao.observeDefaults()

    suspend fun defaultFor(key: String): OpenWithDefaultEntity? = dao.getDefault(key)
    suspend fun setDefault(key: String, app: AppChoice) = dao.setDefault(OpenWithDefaultEntity(key, app.component, app.label))
    suspend fun clearDefault(key: String) = dao.clearDefault(key)
    suspend fun recordUse(key: String, app: AppChoice) = dao.recordUse(key, app.component, System.currentTimeMillis())

    suspend fun rank(key: String, apps: List<AppChoice>, ranking: OpenWithRanking): List<AppChoice> {
        val byLabel = compareBy<AppChoice, String>(String.CASE_INSENSITIVE_ORDER) { it.label }
        if (ranking == OpenWithRanking.ALPHABETICAL) return apps.sortedWith(byLabel)
        val usage = dao.usage(key).associateBy(OpenWithUsageEntity::component)
        val primary: Comparator<AppChoice> = when (ranking) {
            OpenWithRanking.MOST_USED -> compareByDescending<AppChoice> { usage[it.component]?.count ?: 0 }
                .thenByDescending { usage[it.component]?.lastUsed ?: 0 }
            else -> compareByDescending { usage[it.component]?.lastUsed ?: 0 }
        }
        return apps.sortedWith(primary.then(byLabel))
    }
}
