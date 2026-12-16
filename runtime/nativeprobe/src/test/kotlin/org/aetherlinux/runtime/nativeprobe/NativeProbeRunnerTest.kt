package org.aetherlinux.runtime.nativeprobe

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.aetherlinux.core.DispatcherProvider
import org.aetherlinux.runtime.process.JvmProcessRunner
import org.aetherlinux.storage.AppPaths
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Prüft die Ablauflogik des Prototyps auf dem Host. Als „Testprogramm“
 * dient ein Shell-Skript bzw. ein Host-ELF – das echte ARM64-Programm
 * läuft erst auf dem Gerät (androidTest / Gate G1).
 */
class NativeProbeRunnerTest {
    private val root: File = Files.createTempDirectory("probe").toFile()
    private val libDir = File(root, "lib").apply { mkdirs() }
    private val paths = AppPaths(File(root, "files"), File(root, "cache"), libDir)
    private val dispatchers = object : DispatcherProvider {
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }
    private val processRunner = JvmProcessRunner(dispatchers)

    @After
    fun cleanup() {
        root.deleteRecursively()
    }

    @Test
    fun missingProgramIsReportedWithoutExecution() = runBlocking {
        val run = NativeProbeRunner(paths, processRunner, dispatchers).run()
        assertFalse(run.packaging.passed)
        assertNull(run.noopExecution)
    }

    @Test
    fun scriptIsRejectedAsElfButExecutionFlowWorks() = runBlocking {
        val fake = File(libDir, NativeProbeRunner.LIBRARY_FILE)
        fake.writeText(
            """
            #!/bin/sh
            [ "${'$'}1" = "--noop" ] && exit 0
            echo "# aether-probe v0.1"
            echo "arch=test"
            echo "wx_mmap_exec_writable=ok"
            """.trimIndent() + "\n",
        )
        fake.setExecutable(true)
        val run = NativeProbeRunner(paths, processRunner, dispatchers).run()
        assertFalse("ein Skript ist kein gültiges Paket", run.packaging.passed)
        assertTrue(run.executionWorks)
        assertTrue(run.report!!.isOk("wx_mmap_exec_writable"))
        assertFalse("Arbeitsverzeichnis wird aufgeräumt", paths.probeWorkDir.exists())
    }

    @Test
    fun hostElfPassesStructureChecksForHostMachine() = runBlocking {
        val hostElf = File("/bin/true").canonicalFile
        val header = ElfInspector.read(hostElf)!!
        Files.copy(hostElf.toPath(), File(libDir, NativeProbeRunner.LIBRARY_FILE).toPath())
        File(libDir, NativeProbeRunner.LIBRARY_FILE).setExecutable(true)
        val verification = NativeProbeRunner(paths, processRunner, dispatchers, expectedMachine = header.machine)
            .verifyPackaging()
        assertTrue(verification.checks.first { it.id == "machine" }.passed)
        assertTrue(verification.checks.first { it.id == "elf64_le" }.passed)
    }
}
