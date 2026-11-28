import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

/** Pure-JVM Kotlin library (VFS backends, servers) so logic is testable without Android. */
class JvmLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.jvm")

        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JAVA_VERSION
            targetCompatibility = JAVA_VERSION
        }
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions {
                jvmTarget.set(JvmTarget.JVM_17)
            }
        }
        tasks.withType<Test>().configureEach {
            useJUnit()
            // Live tests against the servers in tools/test-servers run only with these set. Declared as inputs, so
            // setting or changing one re-runs the tests instead of reusing a result (or a cached configuration
            // with the environment of an earlier build).
            for (name in LIVE_TEST_VARIABLES) {
                val value = providers.environmentVariable(name)
                inputs.property(name, value.orElse(""))
                value.orNull?.let { environment(name, it) }
            }
        }

        dependencies {
            add("testImplementation", libs.lib("junit"))
            add("testImplementation", libs.lib("truth"))
            add("testImplementation", libs.lib("kotlinx-coroutines-test"))
        }
    }
}

private val LIVE_TEST_VARIABLES = listOf("FE_SMB_HOST", "FE_FTP_HOST", "FE_WEBDAV_URL")
