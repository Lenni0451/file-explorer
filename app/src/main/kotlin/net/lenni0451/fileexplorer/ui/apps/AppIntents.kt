package net.lenni0451.fileexplorer.ui.apps

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.net.toUri

/** Hands apps over to the system: uninstalling, their settings page, their store page. */
internal object AppIntents {
    /** The system's uninstall confirmation (for an updated system app: removing the update). */
    fun uninstall(context: Context, packageName: String) =
        start(context, Intent(Intent.ACTION_DELETE, Uri.fromParts("package", packageName, null)))

    fun open(context: Context, launch: Intent) = start(context, launch)

    fun systemInfo(context: Context, packageName: String) =
        start(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    /** The app's page in an app store; the Play Store website if no store app takes it. */
    fun storePage(context: Context, packageName: String) {
        if (!start(context, Intent(Intent.ACTION_VIEW, "market://details?id=$packageName".toUri()))) {
            start(context, Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$packageName".toUri()))
        }
    }

    /** The system page where the user allows usage access (needed to read other apps' data sizes). */
    fun usageAccessSettings(context: Context) {
        // Straight to this app's switch where the system supports it, else the list of apps.
        if (!start(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", context.packageName, null)))) {
            start(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK.takeIf { context !is android.app.Activity } ?: 0))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
