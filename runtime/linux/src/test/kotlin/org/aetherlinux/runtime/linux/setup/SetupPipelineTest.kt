package org.aetherlinux.runtime.linux.setup

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.aetherlinux.rootfs.ExtractStats
import org.aetherlinux.rootfs.RootfsInstallState
import org.aetherlinux.rootfs.RootfsLayout
import org.aetherlinux.rootfs.RootfsManager
import org.aetherlinux.rootfs.RootfsSource
import org.aetherlinux.runtime.api.ProcessEvent
import org.aetherlinux.runtime.api.ProcessResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupPipelineTest {

    private val dir: File = Files.createTempDirectory("setup-test").toFile()
    private val layout = RootfsLayout(File(dir, "rootfs"))
    private val store = SetupStore(dir)
    private val source = RootfsSource.ARCH_LINUX_ARM_AARCH64

    @After
    fun cleanup() {
        dir.deleteRecursively()
    }

    /** Simuliert den RootfsInstaller: Download → Prüfung → Entpacken → Marker. */
    private inner class FakeRootfs(var fail: String? = null) : RootfsManager {
        var installs = 0
        override fun install(source: RootfsSource, target: RootfsLayout, nameservers: List<String>): Flow<RootfsInstallState> = flow {
            installs++
            if (target.isInstalled) {
                emit(RootfsInstallState.Completed(ExtractStats()))
                return@flow
            }
            emit(RootfsInstallState.Downloading("a.tar.gz", 0, 100, "https://m"))
            emit(RootfsInstallState.Downloading("a.tar.gz", 100, 100, "https://m"))
            fail?.let { emit(RootfsInstallState.Failed(it)); return@flow }
            emit(RootfsInstallState.VerifyingSignature(100, 100))
            emit(RootfsInstallState.Extracting(50, 100, 10))
            emit(RootfsInstallState.Configuring)
            target.root.mkdirs()
            target.completionMarker.writeText("x")
            emit(RootfsInstallState.Completed(ExtractStats(files = 3)))
        }

        override suspend fun delete(target: RootfsLayout) {
            target.root.deleteRecursively()
        }
    }

    /** Gast-Shell: Antworten je Skript, Protokoll der ausgeführten Skripte. */
    private class FakeShell(val respond: (String) -> ProcessResult = { ok() }) : GuestShell {
        val scripts = ArrayList<String>()
        override fun stream(script: String, timeout: kotlin.time.Duration): Flow<ProcessEvent> = flow {
            scripts += script
            val result = respond(script)
            emit(ProcessEvent.Started)
            result.stdout.forEach { emit(ProcessEvent.Stdout(it)) }
            result.stderr.forEach { emit(ProcessEvent.Stderr(it)) }
            // Wie JvmProcessRunner.stream: das Endergebnis trägt keine Ausgabe.
            emit(ProcessEvent.Finished(result.copy(stdout = emptyList(), stderr = emptyList())))
        }
    }

    private fun pipeline(rootfs: RootfsManager, shell: GuestShell, free: Long = Long.MAX_VALUE / 4) =
        SetupPipeline(store, source, layout, rootfs, { emptyList() }, { shell }, { free }, clock = { 1_000L })

    private fun begin(profile: InstallProfile = InstallProfile.DEVELOPER, user: String? = "alex") =
        store.save(SetupRecord(instanceId = "i1", profile = profile, userName = user))

    @Test
    fun `vollstaendiger Lauf endet erst nach Ueberpruefung und Marker als abgeschlossen`() = runTest {
        begin()
        val shell = FakeShell(::answer)
        val events = pipeline(FakeRootfs(), shell).run().toList()

        val record = store.load()!!
        assertTrue(record.isComplete)
        assertEquals(SetupStage.entries.toSet(), record.completedStages)
        assertEquals(setOf("keyring-init", "keyring-populate", "remove-kernel", "upgrade", "packages", "user"), record.completedSteps)
        assertEquals(1, record.attempts)
        assertEquals(200L * MIB, record.measuredDownloadBytes)
        assertTrue(record.verification.isNotEmpty() && record.verification.all { it.passed })
        assertTrue(shell.scripts.last().contains("bootstrap-done"))
        // Download-Fortschritt mit Übertragungswerten.
        assertTrue(events.any { it is SetupEvent.Progress && it.stage == SetupStage.DOWNLOAD && it.transfer != null })
        assertTrue(store.tail(1000).any { it.contains("Installation abgeschlossen") })
    }

    @Test
    fun `fehlgeschlagene Ueberpruefung wird nie als erfolgreich gespeichert`() = runTest {
        begin()
        val shell = FakeShell { s -> if (s.startsWith("set -e; git --version")) fail(127, "nvim: command not found") else answer(s) }
        pipeline(FakeRootfs(), shell).run().toList()

        val record = store.load()!!
        assertFalse(record.isComplete)
        assertEquals(SetupStatus.FAILED, record.status)
        assertEquals(SetupStage.VERIFY_ENVIRONMENT, record.failedStage)
        assertEquals("tools", record.failedStep)
        assertFalse(SetupStage.FINISH in record.completedStages)
        assertFalse(shell.scripts.any { it.contains("bootstrap-done") })
        assertTrue(record.verification.any { !it.passed && it.output.contains("nvim") })
    }

    @Test
    fun `Fortsetzen ueberspringt abgeschlossene Stufen und Teilschritte`() = runTest {
        begin()
        var upgradeFails = true
        val shell = FakeShell { s -> if (s == "pacman -Syu --noconfirm" && upgradeFails) fail(1, "error: failed retrieving file") else answer(s) }
        val rootfs = FakeRootfs()
        pipeline(rootfs, shell).run().toList()

        val failed = store.load()!!
        assertEquals(SetupStatus.FAILED, failed.status)
        assertEquals(SetupStage.PACMAN_INIT, failed.failedStage)
        assertEquals("upgrade", failed.failedStep)
        assertTrue(failed.isResumable)
        assertEquals(setOf("keyring-init", "keyring-populate", "remove-kernel"), failed.completedSteps)

        upgradeFails = false
        shell.scripts.clear()
        pipeline(rootfs, shell).run().toList()

        val done = store.load()!!
        assertTrue(done.isComplete)
        assertEquals(2, done.attempts)
        assertNull(done.error)
        // Kein zweites pacman-key --init, aber das Upgrade wurde wiederholt.
        assertFalse(shell.scripts.contains("pacman-key --init"))
        assertTrue(shell.scripts.contains("pacman -Syu --noconfirm"))
    }

    @Test
    fun `neu entpacktes RootFS verwirft alte Gast-Teilschritte`() = runTest {
        store.save(
            SetupRecord(
                instanceId = "i1", profile = InstallProfile.MINIMAL, status = SetupStatus.FAILED,
                completedStages = setOf(SetupStage.DOWNLOAD, SetupStage.VERIFY, SetupStage.EXTRACT, SetupStage.PACMAN_INIT),
                completedSteps = setOf("keyring-init", "keyring-populate", "remove-kernel", "upgrade"),
            ),
        )
        // RootFS fehlt (z. B. manuell gelöscht): alles muss neu laufen.
        val shell = FakeShell(::answer)
        pipeline(FakeRootfs(), shell).run().toList()
        assertTrue(shell.scripts.contains("pacman-key --init"))
        assertTrue(store.load()!!.isComplete)
    }

    @Test
    fun `Downloadfehler wird der Stufe zugeordnet`() = runTest {
        begin()
        pipeline(FakeRootfs(fail = "Download oder Signaturprüfung fehlgeschlagen"), FakeShell(::answer)).run().toList()
        val record = store.load()!!
        assertEquals(SetupStatus.FAILED, record.status)
        assertEquals(SetupStage.DOWNLOAD, record.failedStage)
        assertTrue(record.error!!.contains("Download"))
        assertFalse(layout.isInstalled)
    }

    @Test
    fun `zu wenig Speicher bricht vor der Paketinstallation ab`() = runTest {
        begin()
        val shell = FakeShell(::answer)
        pipeline(FakeRootfs(), shell, free = 100L * MIB).run().toList()
        val record = store.load()!!
        assertEquals(SetupStage.PACKAGES, record.failedStage)
        assertEquals(SetupPipeline.STEP_MEASURE, record.failedStep)
        assertTrue(record.error!!.contains("Zu wenig freier Speicher"))
        assertFalse(shell.scripts.any { it.startsWith("pacman -Syu --needed") })
    }

    @Test
    fun `Abbruch wird als CANCELLED gespeichert und ist fortsetzbar`() = runTest {
        begin()
        val reached = CompletableDeferred<Unit>()
        val hanging = GuestShell { script, _ ->
            flow {
                if (script == "pacman -Syu --noconfirm") {
                    reached.complete(Unit)
                    awaitCancellation()
                }
                emit(ProcessEvent.Finished(answer(script)))
            }
        }
        val job = async { pipeline(FakeRootfs(), hanging).run().toList() }
        reached.await()
        yield()
        job.cancel()
        job.join()

        val record = store.load()!!
        assertEquals(SetupStatus.CANCELLED, record.status)
        assertEquals(SetupStage.PACMAN_INIT, record.currentStage)
        assertTrue(record.isResumable)
        assertFalse(record.isComplete)
        assertTrue(store.tail(5).contains("Abgebrochen."))
    }

    @Test
    fun `pacman-Ausgabe ergibt Fortschritt`() {
        val p = PacmanProgress()
        assertFalse(p.accept(" core downloading..."))
        assertTrue(p.accept("Packages (4) a-1  b-1  c-1  d-1"))
        assertTrue(p.accept(" a-1-aarch64 downloading..."))
        assertTrue(p.accept(" b-1-any downloading..."))
        assertTrue(p.accept("installing a..."))
        assertEquals((2 * 0.4f + 1 * 0.6f) / 4, p.fraction!!, 0.0001f)
        assertTrue(p.describe("x").contains("1/4 Pakete"))
    }

    @Test
    fun `Messung wird aus der Skriptausgabe gelesen`() {
        assertEquals(10L to 20L, SetupPipeline.parseMeasurement(listOf("warning: x", "aether-size download=10 installed=20 count=3")))
        assertNull(SetupPipeline.parseMeasurement(listOf("error: target not found: foo")))
        assertTrue(SetupPipeline.measureScript(listOf("git", "rust")).contains("pacman -Sp --needed --print-format '%r/%n %s' git rust"))
    }

    @Test
    fun `Geschwindigkeit ueber gleitendes Fenster`() {
        var now = 0L
        val meter = TransferMeter({ now })
        assertNull(meter.sample(0, 1000).bytesPerSecond)
        now = 1000
        val t = meter.sample(200, 1000)
        assertEquals(200L, t.bytesPerSecond)
        assertEquals(4L, t.remainingSeconds)
    }

    @Test
    fun `Gesamtfortschritt gewichtet die Stufen`() {
        assertEquals(0f, SetupStage.overall(emptySet(), null, null))
        assertEquals(1f, SetupStage.overall(SetupStage.entries.toSet(), null, null))
        val half = SetupStage.overall(emptySet(), SetupStage.DOWNLOAD, 0.5f)
        assertEquals(15f / 100f, half, 0.0001f)
    }

    companion object {
        const val MIB = 1024L * 1024

        fun ok(vararg out: String) = ProcessResult(0, out.toList(), emptyList(), 1, false)
        fun fail(code: Int, err: String) = ProcessResult(code, emptyList(), listOf(err), 1, false)

        fun answer(script: String): ProcessResult = when {
            script.contains("aether-size") -> ok("aether-size download=${200L * MIB} installed=${800L * MIB} count=85")
            script.startsWith("pacman -Syu --needed") -> ok("Packages (2) a-1  b-1", " a-1-aarch64 downloading...", "installing a...", "installing b...")
            else -> ok("ok")
        }
    }
}
