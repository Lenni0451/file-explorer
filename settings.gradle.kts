pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // libsu (root access) is only published there.
        maven("https://jitpack.io") {
            content { includeGroup("com.github.topjohnwu.libsu") }
        }
    }
}

rootProject.name = "FileExplorer"

include(":app")
include(":core:ui")
include(":core:data")
include(":core:model")
include(":vfs:api")
include(":vfs:local")
include(":vfs:local-io")
include(":vfs:media")
include(":vfs:archive")
include(":vfs:remote")
include(":vfs:smb")
include(":vfs:ftp")
include(":vfs:sftp")
include(":vfs:webdav")
include(":ops")
include(":server:common")
include(":server:ftp")
include(":server:http")
