package net.lenni0451.fileexplorer.elevated

import android.content.Intent
import android.os.IBinder
import com.topjohnwu.superuser.ipc.RootService

/** libsu starts this in a root process; it serves the same [ElevatedFileService] as Shizuku does. */
class ElevatedRootService : RootService() {
    override fun onBind(intent: Intent): IBinder = ElevatedFileService()
}
