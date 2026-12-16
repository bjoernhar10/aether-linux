package org.aetherlinux.runtime.nativeprobe

import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withContext
import org.aetherlinux.core.DispatcherProvider
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.api.ProcessResult
import org.aetherlinux.runtime.api.ProcessRunner
import org.aetherlinux.storage.AppPaths

/** Ein Einzelbefund der Paketierungsprüfung. */
data class PackagingCheck(val id: String, val passed: Boolean, val detail: String)

data class PackagingVerification(val executable: File, val checks: List<PackagingCheck>) {
    val passed: Boolean get() = checks.all { it.passed }
}

/** Gesamtergebnis des Runtime-Prototyps. */
data class ProbeRun(
    val packaging: PackagingVerification,
    /** Start mit `--noop`: beweist, dass execve() aus nativeLibraryDir funktioniert. */
    val noopExecution: ProcessResult?,
    /** Vollständiger Messlauf; nur wenn noop erfolgreich war. */
    val probeExecution: ProcessResult?,
    val report: ProbeReport?,
) {
    val executionWorks: Boolean get() = noopExecution?.succeeded == true
}

/**
 * Runtime-Prototyp (Phase 1): prüft, ob das in der APK paketierte native
 * Testprogramm korrekt vorliegt und ausgeführt werden kann, und liefert
 * die Messwerte von aether-probe.
 */
class NativeProbeRunner(
    private val paths: AppPaths,
    private val processRunner: ProcessRunner,
    private val dispatchers: DispatcherProvider,
    private val expectedMachine: Int = ElfHeader.EM_AARCH64,
) : ProbeExecutor {
    val executable: File get() = paths.nativeExecutable(LIBRARY_FILE)

    suspend fun verifyPackaging(): PackagingVerification = withContext(dispatchers.io) {
        val file = executable
        val checks = ArrayList<PackagingCheck>()
        val exists = file.isFile
        checks += PackagingCheck("present", exists, if (exists) "${file.length()} Bytes in ${file.parent}" else "fehlt: ${file.path}")
        if (exists) {
            checks += PackagingCheck("executable_bit", file.canExecute(), "Ausführungsrecht für die App-UID")
            val header = ElfInspector.read(file)
            checks += PackagingCheck("elf", header != null, if (header != null) "gültiger ELF-Kopf" else "kein ELF")
            if (header != null) {
                checks += PackagingCheck("elf64_le", header.is64Bit && header.isLittleEndian, "64-Bit, Little Endian")
                checks += PackagingCheck(
                    "machine",
                    header.machine == expectedMachine,
                    "e_machine=${header.machine} (erwartet $expectedMachine)",
                )
                checks += PackagingCheck("pie", header.isPositionIndependent, "e_type=${header.type} (erwartet ${ElfHeader.ET_DYN}, PIE)")
            }
        }
        PackagingVerification(file, checks)
    }

    override suspend fun run(): ProbeRun {
        val packaging = verifyPackaging()
        if (!packaging.checks.first().passed) return ProbeRun(packaging, null, null, null)

        val noop = processRunner.run(
            LaunchSpec(executable, listOf("--noop"), inheritEnvironment = false, timeout = 10.seconds),
        )
        if (!noop.succeeded) return ProbeRun(packaging, noop, null, null)

        val workDir = paths.probeWorkDir
        withContext(dispatchers.io) {
            workDir.deleteRecursively()
            workDir.mkdirs()
        }
        val probe = processRunner.run(
            LaunchSpec(
                executable,
                listOf(workDir.path),
                workingDirectory = workDir,
                inheritEnvironment = false,
                timeout = 30.seconds,
            ),
        )
        withContext(dispatchers.io) { workDir.deleteRecursively() }
        return ProbeRun(packaging, noop, probe, ProbeReport.parse(probe.stdout))
    }

    companion object {
        const val LIBRARY_FILE = "libaetherprobe.so"
    }
}

/** Abstraktion des Prototyp-Laufs für ViewModels/Tests. */
fun interface ProbeExecutor {
    suspend fun run(): ProbeRun
}
