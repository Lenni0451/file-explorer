package net.lenni0451.fileexplorer.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import net.lenni0451.fileexplorer.data.TrashRepository
import net.lenni0451.fileexplorer.ops.OperationEngine
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object OpsModule {
    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Jobs live in the process, not in any screen; the foreground service only keeps the process alive. */
    @Provides
    @Singleton
    fun provideOperationEngine(registry: VfsRegistry, trash: TrashRepository): OperationEngine =
        OperationEngine(registry, trash, CoroutineScope(SupervisorJob() + Dispatchers.IO))
}
