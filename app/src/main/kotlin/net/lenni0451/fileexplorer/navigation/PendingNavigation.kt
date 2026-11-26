package net.lenni0451.fileexplorer.navigation

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import net.lenni0451.fileexplorer.vfs.VfsPath
import javax.inject.Inject
import javax.inject.Singleton

/** Navigation requests from outside Compose (home screen shortcuts, notifications). */
@Singleton
class PendingNavigation @Inject constructor() {
    private val channel = Channel<VfsPath>(Channel.CONFLATED)
    val folders: Flow<VfsPath> = channel.receiveAsFlow()

    fun openFolder(path: VfsPath) {
        channel.trySend(path)
    }

    private val serverChannel = Channel<Unit>(Channel.CONFLATED)

    /** Requests to show the network access screen. */
    val serverScreen: Flow<Unit> = serverChannel.receiveAsFlow()

    fun openServerScreen() {
        serverChannel.trySend(Unit)
    }
}
