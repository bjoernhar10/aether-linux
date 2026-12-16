import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

/** Zugriff auf gradle/libs.versions.toml aus Convention-Plugins. */
internal val Project.catalog: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun VersionCatalog.int(name: String): Int =
    findVersion(name).get().requiredVersion.toInt()

internal fun VersionCatalog.str(name: String): String =
    findVersion(name).get().requiredVersion

internal fun VersionCatalog.lib(alias: String) = findLibrary(alias).get()

/** Bytecode-Ziel aller Module. */
internal const val JVM_TARGET = 17
