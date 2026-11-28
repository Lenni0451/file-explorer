package net.lenni0451.fileexplorer.ui.common

import android.content.Context
import android.content.pm.PackageManager
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.key.Keyer
import coil3.request.Options
import java.io.File

/** Coil model for the launcher icon inside an APK file. */
data class ApkIcon(val file: File)

/** Reads an APK's icon with the package manager, without installing anything. */
class ApkIconFetcher(private val icon: ApkIcon, private val context: Context) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val pm = context.packageManager
        val path = icon.file.absolutePath
        val info = pm.getPackageArchiveInfo(path, PackageManager.GET_META_DATA)?.applicationInfo ?: return null
        // Resources are only found when the paths point at the archive itself.
        info.sourceDir = path
        info.publicSourceDir = path
        val drawable = info.loadIcon(pm) ?: return null
        return ImageFetchResult(image = drawable.asImage(), isSampled = false, dataSource = DataSource.DISK)
    }

    class Factory(private val context: Context) : Fetcher.Factory<ApkIcon> {
        override fun create(data: ApkIcon, options: Options, imageLoader: ImageLoader): Fetcher = ApkIconFetcher(data, context)
    }

    class IconKeyer : Keyer<ApkIcon> {
        override fun key(data: ApkIcon, options: Options): String = "apk:${data.file.path}:${data.file.lastModified()}"
    }
}

/** Coil model for an installed app's icon; [updated] keeps a cached icon from outliving an update. */
data class AppIcon(val packageName: String, val updated: Long)

class AppIconFetcher(private val icon: AppIcon, private val context: Context) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val pm = context.packageManager
        // Also apps removed for this user (the list of removed system apps shows them).
        val drawable = runCatching { pm.getApplicationInfo(icon.packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES).loadIcon(pm) }
            .getOrNull() ?: return null
        return ImageFetchResult(image = drawable.asImage(), isSampled = false, dataSource = DataSource.DISK)
    }

    class Factory(private val context: Context) : Fetcher.Factory<AppIcon> {
        override fun create(data: AppIcon, options: Options, imageLoader: ImageLoader): Fetcher = AppIconFetcher(data, context)
    }

    class IconKeyer : Keyer<AppIcon> {
        override fun key(data: AppIcon, options: Options): String = "app:${data.packageName}:${data.updated}"
    }
}
