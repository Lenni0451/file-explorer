package net.lenni0451.fileexplorer.core.model

/**
 * Installing apps through extended access (Shizuku or root). With [withoutAsking] off, Android's own installer
 * asks as usual and the other options don't apply.
 */
data class ApkInstallOptions(
    val withoutAsking: Boolean = false,
    /** Allow replacing an app with an older version. */
    val allowDowngrade: Boolean = false,
    /** Allow builds marked as test only. */
    val allowTestOnly: Boolean = false,
    /** Grant every runtime permission the app asks for. */
    val grantPermissions: Boolean = false,
    /** Install apps made for Android versions so old that Android blocks them (Android 14+). */
    val allowOldTarget: Boolean = false,
)
