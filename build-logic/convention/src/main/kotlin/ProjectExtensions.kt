import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.version(alias: String): String =
    findVersion(alias).orElseThrow { IllegalStateException("Missing version '$alias' in catalog") }.requiredVersion

internal fun VersionCatalog.lib(alias: String) =
    findLibrary(alias).orElseThrow { IllegalStateException("Missing library '$alias' in catalog") }

internal val JAVA_VERSION = JavaVersion.VERSION_17

/** Namespace derived from the project path, e.g. ":core:ui" -> "net.lenni0451.fileexplorer.core.ui". */
internal val Project.derivedNamespace: String
    get() = "net.lenni0451.fileexplorer" + path.replace(':', '.').replace('-', '_')
