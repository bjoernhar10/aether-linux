package org.aetherlinux.runtime.api

import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Vollständige Beschreibung eines Host-Prozesses, wie er auf Android
 * gestartet wird. [executable] muss in einem Verzeichnis liegen, aus dem
 * Android `execve()` erlaubt (bei targetSdk >= 29: nativeLibraryDir).
 */
data class LaunchSpec(
    val executable: File,
    val arguments: List<String> = emptyList(),
    val workingDirectory: File? = null,
    /** Zusätzliche Umgebungsvariablen; ersetzen gleichnamige geerbte. */
    val environment: Map<String, String> = emptyMap(),
    /** Wird die Umgebung des App-Prozesses geerbt? Für Gast-Prozesse: false. */
    val inheritEnvironment: Boolean = true,
    val timeout: Duration = 30.seconds,
) {
    init {
        require(executable.isAbsolute) { "executable must be absolute: $executable" }
        require(timeout.isPositive()) { "timeout must be positive" }
        environment.keys.forEach { key ->
            require(key.isNotEmpty() && '=' !in key && '\u0000' !in key) { "invalid env key: $key" }
        }
    }

    val commandLine: List<String> get() = listOf(executable.path) + arguments
}
