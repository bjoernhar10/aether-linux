package org.aetherlinux

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.api.RuntimeAvailability
import org.aetherlinux.engine.terminal.GuestTerminalSession
import org.aetherlinux.engine.terminal.TerminalState
import org.aetherlinux.storage.AppPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Gate G2 (ROADMAP), Blocker-Prüfung O-21: Läuft PRoot unter Android auf
 * diesem Gerät? Als Gast dient das Android-Dateisystem selbst (`-r /`), es ist
 * also kein Arch-Download nötig. Scheitert der Test, enthält die Meldung die
 * Ausgabe von PRoot – das ist der konkrete Blocker für TESTLOG.
 */
@RunWith(AndroidJUnit4::class)
class ProotInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val container = (context.applicationContext as AetherApplication).container
    private val paths = AppPaths.from(context)

    private fun prootSpec(vararg guest: String) = LaunchSpec(
        executable = paths.nativeExecutable("libproot.so"),
        arguments = listOf("--kill-on-exit", "--root-id", "--rootfs=/", "--cwd=/") + guest,
        environment = mapOf(
            "PROOT_LOADER" to paths.nativeExecutable("libproot-loader.so").absolutePath,
            "PROOT_TMP_DIR" to paths.prootTmpDir.apply { mkdirs() }.absolutePath,
        ),
        timeout = 60.seconds,
    )

    @Test
    fun prootIsPackagedAndAvailable() = runBlocking {
        val availability = container.linuxRuntime.availability()
        assertEquals(availability.toString(), RuntimeAvailability.Available, availability)
    }

    @Test
    fun prootTracesAndExecutesGuestPrograms() = runBlocking {
        // fork + execve unter ptrace, Pipe, Fake-root (-0): Kernfunktionen von PRoot.
        val result = container.processRunner.run(
            prootSpec("/system/bin/sh", "-c", "id -u; echo hallo | /system/bin/cat; echo ende"),
        )
        val output = (result.stdout + result.stderr).joinToString("\n")
        assertTrue("PRoot-Lauf fehlgeschlagen (exit ${result.exitCode}, ${result.launchError}):\n$output", result.succeeded)
        assertEquals(output, listOf("0", "hallo", "ende"), result.stdout.takeLast(3))
    }

    /** Termux-PTY (libtermux.so) + Emulator: echte Shell, Ausgabe und Exit-Code. */
    @Test
    fun terminalSessionRunsShellOnPty() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var session: GuestTerminalSession? = null
        val finished = java.util.concurrent.CountDownLatch(1)
        instrumentation.runOnMainSync {
            session = GuestTerminalSession(
                id = 1, instanceId = "test", userName = "test", label = "sh",
                spec = LaunchSpec(File("/system/bin/sh"), listOf("-c", "echo pty-ok; stty size; exit 7"), inheritEnvironment = false),
                transcriptRows = 100,
                callbacks = object : GuestTerminalSession.Callbacks {
                    override fun onFinished(session: GuestTerminalSession, exitCode: Int) = finished.countDown()
                    override fun onCopyToClipboard(session: GuestTerminalSession, text: String) = Unit
                    override fun onPasteRequested(session: GuestTerminalSession) = Unit
                },
            ).also { it.start(columns = 100, rows = 30) }
        }
        assertTrue("Sitzung nicht beendet", finished.await(30, java.util.concurrent.TimeUnit.SECONDS))
        var screen = ""
        instrumentation.runOnMainSync { screen = session!!.terminal.emulator.screen.transcriptText }
        assertEquals(TerminalState.Exited(7), session!!.state.value)
        assertTrue(screen, screen.contains("pty-ok"))
        assertTrue(screen, screen.contains("30 100"))
    }
}
