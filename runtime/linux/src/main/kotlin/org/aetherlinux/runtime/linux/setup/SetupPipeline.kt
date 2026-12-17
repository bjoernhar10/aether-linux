package org.aetherlinux.runtime.linux.setup

import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import org.aetherlinux.rootfs.RootfsInstallState
import org.aetherlinux.rootfs.RootfsLayout
import org.aetherlinux.rootfs.RootfsManager
import org.aetherlinux.rootfs.RootfsSource
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.ProcessEvent
import org.aetherlinux.runtime.api.ProcessResult
import org.aetherlinux.runtime.linux.ArchBootstrap
import org.aetherlinux.runtime.linux.GuestUsers
import org.aetherlinux.runtime.linux.LinuxEnvironment
import org.aetherlinux.runtime.linux.PackageProfiles

/** Führt Skripte im Gast aus (Produktiv: [LinuxEnvironment] unter PRoot). */
fun interface GuestShell {
    fun stream(script: String, timeout: Duration): Flow<ProcessEvent>

    companion object {
        fun of(environment: LinuxEnvironment) = GuestShell { script, timeout ->
            environment.stream(GuestCommand.script(script), timeout)
        }
    }
}

/** Übertragungswerte für die Anzeige (Geschwindigkeit über ein gleitendes Fenster). */
data class Transfer(val bytesDone: Long, val bytesTotal: Long?, val bytesPerSecond: Long?, val remainingSeconds: Long?)

sealed interface SetupEvent {
    /** Persistierter Stand hat sich geändert (Stufe, Teilschritt, Fehler, Abschluss). */
    data class RecordChanged(val record: SetupRecord) : SetupEvent
    data class Progress(val stage: SetupStage, val fraction: Float?, val detail: String, val transfer: Transfer? = null) : SetupEvent
    data class Log(val line: String, val isError: Boolean = false) : SetupEvent
    data class Verified(val outcome: VerificationOutcome) : SetupEvent
}

/**
 * Installationsablauf des Einrichtungsassistenten (Schritte 9–15, ADR-038).
 *
 * - Jeder Lauf beginnt beim gespeicherten Stand: Abgeschlossene Stufen und
 *   Gast-Teilschritte werden übersprungen, der Download wird per HTTP-Range
 *   fortgesetzt.
 * - Wird das RootFS neu entpackt, gelten alle Gast-Teilschritte als offen.
 * - Die Überprüfung der Linux-Umgebung läuft bei jedem Lauf vollständig.
 * - [SetupRecord.isComplete] wird erst nach bestandener Überprüfung und
 *   geschriebenem Abschlussmarker wahr; Abbruch und Fehler werden gespeichert.
 */
class SetupPipeline(
    private val store: SetupStore,
    private val source: RootfsSource,
    private val layout: RootfsLayout,
    private val rootfs: RootfsManager,
    private val nameservers: () -> List<String>,
    /** Erst nach dem Entpacken aufrufen: die Gast-Umgebung braucht ein RootFS. */
    private val shell: () -> GuestShell,
    /** Freier Speicher auf dem Datenträger der Instanz. */
    private val freeBytes: () -> Long,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class StageFailure(val stage: SetupStage, val step: String?, message: String) : Exception(message)

    fun run(): Flow<SetupEvent> = flow {
        val initial = checkNotNull(store.load()) { "Kein Installationsstand gespeichert" }
        var record = initial.copy(
            status = SetupStatus.RUNNING,
            attempts = initial.attempts + 1,
            error = null,
            failedStage = null,
            failedStep = null,
            finishedAt = null,
            verification = emptyList(),
            createdAt = initial.createdAt.takeIf { it > 0 } ?: clock(),
        )
        val log = LogBuffer(store)

        suspend fun FlowCollector<SetupEvent>.commit(change: (SetupRecord) -> SetupRecord) {
            record = change(record).copy(updatedAt = clock())
            log.flush()
            store.save(record)
            emit(SetupEvent.RecordChanged(record))
        }

        suspend fun FlowCollector<SetupEvent>.line(text: String, isError: Boolean = false) {
            log.add(if (isError) "! $text" else text)
            emit(SetupEvent.Log(text, isError))
        }

        suspend fun FlowCollector<SetupEvent>.startStage(stage: SetupStage) {
            if (record.currentStage != stage) commit { it.copy(currentStage = stage) }
            line("== ${stage.title} ==")
            emit(SetupEvent.Progress(stage, if (stage in record.completedStages) 1f else 0f, ""))
        }

        suspend fun FlowCollector<SetupEvent>.completeStage(stage: SetupStage) {
            if (stage !in record.completedStages) commit { it.copy(completedStages = it.completedStages + stage) }
        }

        /** Führt ein Skript im Gast aus, streamt die Ausgabe und meldet Fortschritt aus pacman-Zeilen. */
        suspend fun FlowCollector<SetupEvent>.guest(
            stage: SetupStage,
            step: String,
            script: String,
            timeout: Duration,
            progress: (Float?) -> Float? = { it },
            detail: String = "",
        ): ProcessResult {
            line("$ ${script.lineSequence().first().take(200)}${if ('\n' in script) " …" else ""}")
            val pacman = PacmanProgress()
            var result: ProcessResult? = null
            // Beim Streaming enthält das Endergebnis keine Ausgabe: selbst sammeln (begrenzt).
            val stdout = ArrayDeque<String>()
            val stderr = ArrayDeque<String>()
            shell().stream(script, timeout).collect { event ->
                when (event) {
                    is ProcessEvent.Stdout -> {
                        line(event.line)
                        stdout.addLast(event.line)
                        if (stdout.size > KEEP_OUTPUT) stdout.removeFirst()
                        if (pacman.accept(event.line)) emit(SetupEvent.Progress(stage, progress(pacman.fraction), pacman.describe(detail)))
                    }
                    is ProcessEvent.Stderr -> {
                        line(event.line, isError = true)
                        stderr.addLast(event.line)
                        if (stderr.size > KEEP_OUTPUT) stderr.removeFirst()
                    }
                    is ProcessEvent.Finished -> result = event.result
                    ProcessEvent.Started -> Unit
                }
            }
            val finished = checkNotNull(result) { "Prozess ohne Ergebnis" }.let { r ->
                r.copy(stdout = r.stdout.ifEmpty { stdout.toList() }, stderr = r.stderr.ifEmpty { stderr.toList() })
            }
            line("→ $step: " + describe(finished))
            return finished
        }

        try {
            commit { record }

            // 9–11: Download, Signaturprüfung, Entpacken (RootfsInstaller).
            val rootfsStages = listOf(SetupStage.DOWNLOAD, SetupStage.VERIFY, SetupStage.EXTRACT)
            if (layout.isInstalled) {
                if (!record.completedStages.containsAll(rootfsStages)) {
                    commit { it.copy(completedStages = it.completedStages + rootfsStages) }
                }
            } else {
                // Neues RootFS: Gast-Schritte eines früheren Versuchs gelten nicht mehr.
                commit {
                    it.copy(
                        completedStages = emptySet(),
                        completedSteps = emptySet(),
                        measuredDownloadBytes = null,
                        measuredInstalledBytes = null,
                    )
                }
                startStage(SetupStage.DOWNLOAD)
                val meter = TransferMeter(clock)
                var failure: String? = null
                rootfs.install(source, layout, nameservers()).collect { state ->
                    when (state) {
                        is RootfsInstallState.Downloading -> {
                            val transfer = meter.sample(state.bytesDone, state.bytesTotal)
                            emit(
                                SetupEvent.Progress(
                                    SetupStage.DOWNLOAD,
                                    state.bytesTotal?.let { t -> state.bytesDone.toFloat() / t.coerceAtLeast(1) },
                                    "${state.file} · ${state.mirror.removePrefix("https://")}",
                                    transfer,
                                ),
                            )
                        }
                        is RootfsInstallState.VerifyingSignature -> {
                            if (record.currentStage == SetupStage.DOWNLOAD) {
                                line("Archiv vollständig: ${state.bytesTotal} Bytes")
                                completeStage(SetupStage.DOWNLOAD)
                                startStage(SetupStage.VERIFY)
                            }
                            emit(
                                SetupEvent.Progress(
                                    SetupStage.VERIFY,
                                    state.bytesDone.toFloat() / state.bytesTotal.coerceAtLeast(1),
                                    "OpenPGP-Signatur · Schlüssel ${source.signingKeyFingerprint}",
                                ),
                            )
                        }
                        is RootfsInstallState.Extracting -> {
                            if (record.currentStage != SetupStage.EXTRACT) {
                                line("Signatur gültig (Schlüssel ${source.signingKeyFingerprint})")
                                completeStage(SetupStage.DOWNLOAD)
                                completeStage(SetupStage.VERIFY)
                                startStage(SetupStage.EXTRACT)
                            }
                            emit(
                                SetupEvent.Progress(
                                    SetupStage.EXTRACT,
                                    state.compressedDone.toFloat() / state.compressedTotal.coerceAtLeast(1),
                                    "${state.entriesDone} Einträge",
                                ),
                            )
                        }
                        RootfsInstallState.Configuring ->
                            emit(SetupEvent.Progress(SetupStage.EXTRACT, null, "Grundkonfiguration (DNS, Hostname, pacman)"))
                        is RootfsInstallState.Completed -> {
                            line("RootFS installiert: ${state.stats.files} Dateien, ${state.stats.symlinks} Symlinks")
                            commit { it.copy(completedStages = it.completedStages + rootfsStages) }
                        }
                        is RootfsInstallState.Failed -> failure = state.reason
                    }
                }
                failure?.let { throw StageFailure(record.currentStage ?: SetupStage.DOWNLOAD, null, it) }
                if (!layout.isInstalled) throw StageFailure(SetupStage.EXTRACT, null, "RootFS ohne Abschlussmarker")
            }

            // 12: pacman initialisieren (Schlüsselbund, Kernelpakete entfernen, Vollaktualisierung).
            startStage(SetupStage.PACMAN_INIT)
            val initSteps = ArchBootstrap.stepsFor(ArchBootstrap.Options(userName = null)).filter { it.id != "done" }
            for ((index, step) in initSteps.withIndex()) {
                if (step.id in record.completedSteps) continue
                emit(SetupEvent.Progress(SetupStage.PACMAN_INIT, index.toFloat() / initSteps.size, step.title))
                val result = guest(
                    SetupStage.PACMAN_INIT, step.id, step.script, step.timeout,
                    progress = { f -> (index + (f ?: 0f)) / initSteps.size }, detail = step.title,
                )
                if (!result.succeeded) throw StageFailure(SetupStage.PACMAN_INIT, step.id, "${step.title}: ${describe(result)}")
                commit { it.copy(completedSteps = it.completedSteps + step.id) }
            }
            completeStage(SetupStage.PACMAN_INIT)

            // 13: Speicherbedarf messen, Profilpakete installieren, Benutzer anlegen.
            startStage(SetupStage.PACKAGES)
            val packages = record.profile.packages
            if (STEP_PACKAGES !in record.completedSteps) {
                emit(SetupEvent.Progress(SetupStage.PACKAGES, 0f, "Speicherbedarf der Pakete ermitteln"))
                val measured = guest(SetupStage.PACKAGES, STEP_MEASURE, measureScript(packages), 10.minutes)
                val sizes = (if (measured.succeeded) parseMeasurement(measured.stdout) else null)
                    ?: throw StageFailure(SetupStage.PACKAGES, STEP_MEASURE, "Paketgrößen konnten nicht ermittelt werden: ${describe(measured)}")
                commit { it.copy(measuredDownloadBytes = sizes.first, measuredInstalledBytes = sizes.second) }
                val needed = sizes.first + ProfileSizes.fs(sizes.second) + ProfileSizes.RESERVE_BYTES
                val free = freeBytes()
                line("Benötigt: ${mib(needed)} MiB (Download ${mib(sizes.first)} MiB, installiert ${mib(sizes.second)} MiB) · frei: ${mib(free)} MiB")
                if (free in 0 until needed) {
                    throw StageFailure(SetupStage.PACKAGES, STEP_MEASURE, "Zu wenig freier Speicher: ${mib(free)} MiB frei, ${mib(needed)} MiB benötigt")
                }
                val result = guest(
                    SetupStage.PACKAGES, STEP_PACKAGES, PackageProfiles.installScript(packages), 4.hours,
                    progress = { f -> 0.05f + 0.9f * (f ?: 0f) }, detail = "${record.profile.title}: ${packages.size} Pakete",
                )
                if (!result.succeeded) throw StageFailure(SetupStage.PACKAGES, STEP_PACKAGES, "Paketinstallation: ${describe(result)}")
                commit { it.copy(completedSteps = it.completedSteps + STEP_PACKAGES) }
            }
            record.userName?.let { name ->
                if (STEP_USER !in record.completedSteps) {
                    emit(SetupEvent.Progress(SetupStage.PACKAGES, 0.97f, "Benutzer $name anlegen"))
                    val result = guest(SetupStage.PACKAGES, STEP_USER, GuestUsers.createUserScript(name), 5.minutes)
                    if (!result.succeeded) throw StageFailure(SetupStage.PACKAGES, STEP_USER, "Benutzer $name: ${describe(result)}")
                    commit { it.copy(completedSteps = it.completedSteps + STEP_USER) }
                }
            }
            completeStage(SetupStage.PACKAGES)

            // 14: Linux-Umgebung überprüfen – immer vollständig, nie aus dem Speicher übernommen.
            startStage(SetupStage.VERIFY_ENVIRONMENT)
            commit { it.copy(completedStages = it.completedStages - SetupStage.VERIFY_ENVIRONMENT - SetupStage.FINISH, verification = emptyList()) }
            val checks = record.profile.verificationChecks + listOfNotNull(
                record.userName?.let { VerificationCheck("user", "Benutzer $it", "id $it && test -d \"\$(getent passwd $it | cut -d: -f6)\"") },
            )
            val outcomes = ArrayList<VerificationOutcome>()
            for ((index, check) in checks.withIndex()) {
                emit(SetupEvent.Progress(SetupStage.VERIFY_ENVIRONMENT, index.toFloat() / checks.size, check.title))
                val result = guest(SetupStage.VERIFY_ENVIRONMENT, check.id, check.script, check.timeout)
                val output = (result.stdout + result.stderr).joinToString("\n").trim().take(600)
                val outcome = VerificationOutcome(check.id, check.title, result.succeeded, output.ifEmpty { describe(result) })
                outcomes += outcome
                emit(SetupEvent.Verified(outcome))
            }
            commit { it.copy(verification = outcomes.toList()) }
            val failed = outcomes.filterNot { it.passed }
            if (failed.isNotEmpty()) {
                throw StageFailure(SetupStage.VERIFY_ENVIRONMENT, failed.first().id, "Überprüfung fehlgeschlagen: " + failed.joinToString { it.title })
            }
            completeStage(SetupStage.VERIFY_ENVIRONMENT)

            // 15: Abschluss – Marker erst jetzt.
            startStage(SetupStage.FINISH)
            val done = guest(SetupStage.FINISH, "done", ArchBootstrap.FINISH_SCRIPT, 1.minutes)
            if (!done.succeeded) throw StageFailure(SetupStage.FINISH, "done", "Abschlussmarker: ${describe(done)}")
            emit(SetupEvent.Progress(SetupStage.FINISH, 1f, "Fertig"))
            commit {
                it.copy(
                    status = SetupStatus.COMPLETED,
                    completedStages = it.completedStages + SetupStage.FINISH,
                    currentStage = null,
                    finishedAt = clock(),
                )
            }
            line("Installation abgeschlossen (${record.profile.title}).")
            log.flush()
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                log.add("Abgebrochen.")
                log.flush()
                record = record.copy(status = SetupStatus.CANCELLED, error = "Abgebrochen", failedStage = record.currentStage, updatedAt = clock())
                store.save(record)
            }
            throw e
        } catch (e: StageFailure) {
            line(e.message.orEmpty(), isError = true)
            commit { it.copy(status = SetupStatus.FAILED, failedStage = e.stage, failedStep = e.step, error = e.message) }
        } catch (e: Exception) {
            val stage = record.currentStage ?: SetupStage.DOWNLOAD
            line("${e.javaClass.simpleName}: ${e.message}", isError = true)
            commit { it.copy(status = SetupStatus.FAILED, failedStage = stage, error = e.message ?: e.javaClass.simpleName) }
        }
    }

    /** Gepufferte Protokollzeilen (eine Datei-Operation je 64 Zeilen oder Zustandsänderung). */
    private class LogBuffer(private val store: SetupStore) {
        private val lines = ArrayList<String>()
        fun add(line: String) {
            lines += line
            if (lines.size >= 64) flush()
        }
        fun flush() {
            store.appendLog(lines.toList())
            lines.clear()
        }
    }

    companion object {
        const val STEP_MEASURE = "measure"
        const val STEP_PACKAGES = "packages"
        const val STEP_USER = "user"
        private const val KEEP_OUTPUT = 200
        private const val MIB = 1024L * 1024

        private fun mib(bytes: Long) = bytes / MIB

        fun describe(result: ProcessResult): String = when {
            result.launchError != null -> "Start fehlgeschlagen: ${result.launchError}"
            result.timedOut -> "Zeitüberschreitung"
            result.exitCode == 0 -> "OK"
            else -> "Exit ${result.exitCode}" + (result.stderr.lastOrNull { it.isNotBlank() }?.let { ": $it" } ?: "")
        }

        /**
         * Misst im Gast Download- und Installationsgröße der noch fehlenden
         * Pakete samt Abhängigkeiten (`pacman -Sp` + `pacman -Si`).
         */
        fun measureScript(packages: List<String>): String {
            val install = PackageProfiles.installScript(packages) // validiert die Paketnamen
            val list = install.substringAfter("--noconfirm ")
            return """
                |set -o pipefail
                |targets=${'$'}(LC_ALL=C pacman -Sp --needed --print-format '%r/%n %s' $list) || exit 1
                |names=${'$'}(printf '%s\n' "${'$'}targets" | awk 'NF==2 {print ${'$'}1}')
                |dl=${'$'}(printf '%s\n' "${'$'}targets" | awk 'NF==2 {s+=${'$'}2} END {printf "%d", s}')
                |inst=0
                |if [ -n "${'$'}names" ]; then
                |  inst=${'$'}(LC_ALL=C pacman -Si ${'$'}names | awk -F': *' '/^Installed Size/ {split(${'$'}2, a, " "); m=1; if (a[2]=="KiB") m=1024; else if (a[2]=="MiB") m=1048576; else if (a[2]=="GiB") m=1073741824; s+=a[1]*m} END {printf "%d", s}') || exit 1
                |fi
                |echo "aether-size download=${'$'}dl installed=${'$'}inst count=${'$'}(printf '%s\n' "${'$'}names" | grep -c .)"
                |""".trimMargin()
        }

        private val MEASUREMENT = Regex("""aether-size download=(\d+) installed=(\d+) count=(\d+)""")

        /** (Download, installiert) in Bytes aus der Ausgabe von [measureScript]. */
        fun parseMeasurement(stdout: List<String>): Pair<Long, Long>? =
            stdout.firstNotNullOfOrNull { MEASUREMENT.find(it) }?.let { it.groupValues[1].toLong() to it.groupValues[2].toLong() }
    }
}

/**
 * Leitet Fortschritt aus der Ausgabe von pacman ohne Terminal ab:
 * `Packages (N)`, je Paket `<name> downloading...` und
 * `installing|upgrading|removing <name>...`.
 */
class PacmanProgress {
    var total: Int = 0; private set
    var downloaded: Int = 0; private set
    var processed: Int = 0; private set
    private var current: String? = null

    val fraction: Float?
        get() = if (total <= 0) null else ((downloaded.coerceAtMost(total) * 0.4f + processed.coerceAtMost(total) * 0.6f) / total)

    /** `true`, wenn die Zeile den Fortschritt verändert hat. */
    fun accept(line: String): Boolean {
        TOTAL.find(line)?.let { total = it.groupValues[1].toInt(); return true }
        if (total > 0 && DOWNLOAD.matches(line)) { downloaded++; current = line.trim().removeSuffix(" downloading..."); return true }
        PROCESS.matchEntire(line)?.let { processed++; current = "${it.groupValues[1]} ${it.groupValues[2]}"; return true }
        return false
    }

    fun describe(prefix: String): String = buildString {
        append(prefix)
        if (total > 0) {
            if (isNotEmpty()) append(" · ")
            append("$processed/$total Pakete")
            current?.let { append(" · ").append(it) }
        }
    }

    private companion object {
        val TOTAL = Regex("""^Packages \((\d+)\)""")
        val DOWNLOAD = Regex("""^\s*\S+ downloading\.\.\.$""")
        val PROCESS = Regex("""^(installing|upgrading|reinstalling|downgrading|removing) (\S+)\.\.\.$""")
    }
}

/** Geschwindigkeit über ein gleitendes Fenster von [windowMillis]. */
class TransferMeter(private val clock: () -> Long, private val windowMillis: Long = 5_000) {
    private val samples = ArrayDeque<Pair<Long, Long>>()

    fun sample(done: Long, total: Long?): Transfer {
        val now = clock()
        samples.addLast(now to done)
        while (samples.size > 2 && now - samples.first().first > windowMillis) samples.removeFirst()
        val first = samples.first()
        val elapsed = now - first.first
        val speed = if (elapsed >= 500) ((done - first.second) * 1000 / elapsed).coerceAtLeast(0) else null
        val remaining = if (speed != null && speed > 0 && total != null) (total - done).coerceAtLeast(0) / speed else null
        return Transfer(done, total, speed, remaining)
    }
}
