plugins {
    id("fe.android.application")
    id("fe.android.compose")
    id("fe.android.hilt")
    alias(libs.plugins.kotlin.serialization)
}

// Release builds get their version from the git tag (-PappVersion=1.2.3, optionally with a suffix like -beta1).
val appVersion = providers.gradleProperty("appVersion").orNull
val appVersionCode = appVersion?.let { version ->
    val match = requireNotNull(Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})(-[0-9A-Za-z.-]+)?""").matchEntire(version)) {
        "appVersion must look like 1.2.3 or 1.2.3-beta1, not '$version'"
    }
    val (major, minor, patch) = match.destructured
    major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt()
}

// A keystore of one's own, given through the environment (see the release workflow).
val releaseKeystore = providers.environmentVariable("RELEASE_KEYSTORE").orNull

android {
    packaging {
        resources {
            // License/manifest metadata of the protocol libraries (Bouncy Castle, sshj, smbj) clash; none is needed at runtime.
            excludes += setOf(
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
                "META-INF/versions/*/OSGI-INF/MANIFEST.MF",
                "META-INF/INDEX.LIST",
            )
        }
    }
    namespace = "net.lenni0451.fileexplorer"

    defaultConfig {
        applicationId = "net.lenni0451.fileexplorer"
        versionCode = appVersionCode ?: 1
        versionName = appVersion ?: "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("RELEASE_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without a keystore the debug key keeps local release builds installable.
            signingConfig = signingConfigs.getByName(if (releaseKeystore != null) "release" else "debug")
        }
    }

    buildFeatures {
        buildConfig = true
        // The elevated (Shizuku/root) file service talks to the app through Binder.
        aidl = true
    }

    androidResources {
        generateLocaleConfig = true
    }
}

dependencies {
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.libsu.core)
    implementation(libs.libsu.service)
    implementation(project(":core:ui"))
    implementation(project(":core:data"))
    implementation(project(":vfs:api"))
    implementation(project(":vfs:local"))
    implementation(project(":vfs:media"))
    implementation(project(":vfs:archive"))
    implementation(project(":vfs:remote"))
    implementation(project(":vfs:smb"))
    implementation(project(":vfs:ftp"))
    implementation(project(":vfs:sftp"))
    implementation(project(":vfs:webdav"))
    implementation(project(":ops"))
    implementation(project(":server:ftp"))
    implementation(project(":server:http"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)
    implementation(libs.androidx.exifinterface)
    implementation(libs.coil.video)
    implementation(libs.telephoto.zoomable.image.coil3)
    implementation(libs.reorderable)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui.compose)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
}
