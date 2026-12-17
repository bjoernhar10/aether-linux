package org.aetherlinux.linux

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.aetherlinux.backup.BackupException
import org.aetherlinux.backup.BackupInstanceInfo
import org.aetherlinux.backup.BackupManifest
import org.aetherlinux.backup.BackupNaming
import org.aetherlinux.backup.BackupProgress
import org.aetherlinux.backup.BackupReader
import org.aetherlinux.backup.BackupWriter
import org.aetherlinux.backup.RootfsSwap
import org.aetherlinux.core.DispatcherProvider
import org.aetherlinux.desktop.DesktopManager
import org.aetherlinux.instance.Instance
import org.aetherlinux.instance.InstanceConfig
import org.aetherlinux.instance.InstanceRepository
import org.aetherlinux.instance.InstanceState
import org.aetherlinux.rootfs.FileTrees
import org.aetherlinux.rootfs.GuestFiles
import org.aetherlinux.rootfs.InstalledSystem
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.ProcessEvent
import org.aetherlinux.runtime.linux.GuestUsers
import org.aetherlinux.runtime.process.InstanceProcesses
import org.aetherlinux.session.SessionManager
import org.aetherlinux.storage.AppPaths

/** Laufzeitstatus einer Instanz (ADR-034). */
enum class InstanceStatus { STOPPED, STARTING, RUNNING, STOPPING, BUSY }

/** Was in einer Instanz gerade läuft. */
data class InstanceActivity(
    val status: InstanceStatus = InstanceStatus.STOPPED,
    val processes: List<InstanceProcesses.GuestProcess> = emptyList(),
    val terminalSessions: Int = 0,
    val desktopActive: Boolean = false,
    val autostartActive: Boolean = false,
) {
    val processCount: Int get() = processes.count { !it.isTracer }
    val memoryBytes: Long get() = processes.sumOf { it.memoryBytes }
    val isActive: Boolean get() = status == InstanceStatus.RUNNING || processes.isNotEmpty() || terminalSessions > 0 || desktopActive
}

/** Sicherungs-/Wiederherstellungsvorgang (eine pro Instanz bzw. einer für den Import). */
data class InstanceOperation(
    val kind: Kind,
    val title: String,
    val progress: BackupProgress? = null,
    val finished: Boolean = false,
    val error: String? = null,
    val result: String? = null,
) {
    enum class Kind { BACKUP, EXPORT, COPY, IMPORT, RESTORE, VERIFY, DELETE }
}

/** Eine interne Sicherung. */
data class BackupEntry(val file: File, val sizeBytes: Long, val modifiedMillis: Long) {
    val name: String get() = file.name
}

/** Belegter und freier Speicher einer Instanz. */
data class StorageReport(val rootfs: FileTrees.Usage, val backupsBytes: Long, val freeBytes: Long)

/**
 * Lebenszyklus laufender Instanzen und Sicherungen (ADR-034, ADR-035).
 *
 * „Starten“ bereitet die Instanz vor (Konfiguration, resolv.conf, Hostname,
 * Probelauf von PRoot) und führt ein optionales Autostart-Skript als
 * überwachten Prozess aus. Es gibt **kein** Init-System: Dienste laufen nur,
 * wenn sie im Autostart-Skript oder in einem Terminal gestartet werden.
 * „Stoppen“ beendet Desktop, Autostart und Terminals der Instanz und danach
 * alle übrigen Prozesse ihres RootFS (SIGTERM, Frist, SIGKILL).
 *
 * Sicherung und Wiederherstellung stoppen die Instanz vorher und sperren
 * Prozessstarts, bis sie abgeschlossen sind.
 */
class InstanceManager(
    private val context: Context,
    private val paths: AppPaths,
    private val repository: InstanceRepository,
    private val linux: LinuxManager,
    private val sessions: SessionManager,
    private val desktop: DesktopManager,
    private val foreground: ForegroundRequests,
    private val scope: CoroutineScope,
    private val dispatchers: DispatcherProvider,
    private val creator: String,
    private val processes: InstanceProcesses = InstanceProcesses(
        selfPid = android.os.Process.myPid(),
        signal = { pid, sig -> android.os.Process.sendSignal(pid, sig) },
    ),
) {
    private val transitions = MutableStateFlow<Map<String, InstanceStatus>>(emptyMap())
    private val started = MutableStateFlow<Set<String>>(emptySet())
    private val autostartJobs = HashMap<String, Job>()
    private val autostartIds = MutableStateFlow<Set<String>>(emptySet())
    private val _autostartLog = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val autostartLog: StateFlow<Map<String, List<String>>> = _autostartLog.asStateFlow()
    private val _messages = MutableStateFlow<Map<String, String>>(emptyMap())
    val messages: StateFlow<Map<String, String>> = _messages.asStateFlow()
    private val _operations = MutableStateFlow<Map<String, InstanceOperation>>(emptyMap())
    val operations: StateFlow<Map<String, InstanceOperation>> = _operations.asStateFlow()
    private val operationJobs = HashMap<String, Job>()
    private val lifecycle = HashMap<String, Mutex>()

    /** Prozesse je Instanz; wird nur abgefragt, solange jemand zusieht. */
    private val usage: StateFlow<Map<String, List<InstanceProcesses.GuestProcess>>> = flow {
        while (true) {
            emit(scanAll())
            delay(POLL_MILLIS)
        }
    }.flowOn(dispatchers.io).stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val activity: StateFlow<Map<String, InstanceActivity>> = combine(
        combine(usage, transitions, started) { u, t, s -> Triple(u, t, s) },
        sessions.sessions,
        desktop.active,
        desktop.state,
        autostartIds,
    ) { (u, t, s), terminalSessions, active, desktopState, auto ->
        val ids = repository.instances.value.map { it.id }
        ids.associateWith { id ->
            val procs = u[id].orEmpty()
            val terms = terminalSessions.count { it.instanceId == id && it.isRunning }
            val desk = active?.instanceId == id && desktopState !is org.aetherlinux.engine.desktop.DesktopState.Stopped &&
                desktopState !is org.aetherlinux.engine.desktop.DesktopState.Failed
            val status = t[id] ?: if (id in s || procs.isNotEmpty() || terms > 0 || desk) InstanceStatus.RUNNING else InstanceStatus.STOPPED
            InstanceActivity(status, procs, terms, desk, id in auto)
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    init {
        // Abgebrochene Wiederherstellungen (App beendet während des Tauschs) aufräumen.
        scope.launch(dispatchers.io) {
            paths.instancesDir.listFiles { f -> f.isDirectory }.orEmpty().forEach { dir ->
                runCatching { RootfsSwap.recover(File(dir, "rootfs").toPath()) }
            }
            paths.backupsDir.walkTopDown().filter { it.isFile && it.name.endsWith(PARTIAL) }.forEach { it.delete() }
        }
    }

    fun isBusy(id: String): Boolean =
        linux.isBusy(id) || operationJobs[id]?.isActive == true || transitions.value[id] != null

    fun dismissMessage(id: String) = _messages.update { it - id }
    fun dismissOperation(key: String) = _operations.update { m -> if (m[key]?.finished == true) m - key else m }

    // ---------------------------------------------------------------- Lebenszyklus

    fun start(id: String) {
        if (isBusy(id)) return
        scope.launch { lifecycleLock(id).withLock { startInternal(id) } }
    }

    fun stop(id: String) {
        if (isBusy(id)) return
        scope.launch {
            lifecycleLock(id).withLock {
                val result = stopInternal(id)
                post(id, stopMessage(result))
            }
        }
    }

    fun restart(id: String) {
        if (isBusy(id)) return
        scope.launch {
            lifecycleLock(id).withLock {
                val result = stopInternal(id)
                if (!result.success) {
                    post(id, stopMessage(result) + " – Neustart abgebrochen")
                    return@withLock
                }
                startInternal(id)
            }
        }
    }

    private suspend fun startInternal(id: String) {
        val instance = repository.instances.value.firstOrNull { it.id == id } ?: return
        if (instance.state != InstanceState.READY) {
            post(id, "Instanz ist nicht einsatzbereit")
            return
        }
        transitions.update { it + (id to InstanceStatus.STARTING) }
        try {
            val env = linux.environment(id)
            // Probelauf: schreibt Konfiguration (resolv.conf, Hostname) und prüft PRoot.
            val probe = withContext(dispatchers.io) { env.run(GuestCommand.script("true"), 2.minutes) }
            if (!probe.succeeded) {
                post(id, "Start fehlgeschlagen: " + (probe.launchError ?: (probe.stderr + probe.stdout).lastOrNull() ?: "Exit ${probe.exitCode}"))
                return
            }
            started.update { it + id }
            val script = instance.config.autostart.trim()
            if (script.isNotEmpty()) launchAutostart(instance, script)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            post(id, "Start fehlgeschlagen: ${e.message}")
        } finally {
            transitions.update { it - id }
        }
    }

    private fun launchAutostart(instance: Instance, script: String) {
        val id = instance.id
        val files = linux.environment(id).files
        val user = instance.config.autostartUser?.let { GuestUsers.find(files, it) } ?: linux.defaultUser(instance)
        _autostartLog.update { it + (id to listOf("[Autostart als ${user.name}]")) }
        autostartJobs[id] = scope.launch(dispatchers.io) {
            foreground.acquire("autostart-$id")
            autostartIds.update { it + id }
            try {
                linux.environment(id).stream(GuestCommand(listOf("/bin/bash", "--login", "-c", script), user), timeout = 3650.days).collect { event ->
                    val line = when (event) {
                        is ProcessEvent.Stdout -> event.line
                        is ProcessEvent.Stderr -> event.line
                        is ProcessEvent.Finished -> "[Autostart beendet: " + (event.result.exitCode?.let { "Exit $it" } ?: event.result.launchError ?: "abgebrochen") + "]"
                        ProcessEvent.Started -> null
                    }
                    if (line != null) _autostartLog.update { m -> m + (id to (m[id].orEmpty() + line).takeLast(MAX_LOG)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _autostartLog.update { m -> m + (id to (m[id].orEmpty() + "[Autostart fehlgeschlagen: ${e.message}]").takeLast(MAX_LOG)) }
            } finally {
                autostartIds.update { it - id }
                foreground.release("autostart-$id")
            }
        }
    }

    /**
     * Beendet alles, was zur Instanz gehört, in kontrollierter Reihenfolge:
     * Desktop (sauberes Abmelden), Autostart, Terminal-Sitzungen, dann alle
     * übrigen Prozesse des RootFS (SIGTERM → Frist → SIGKILL).
     */
    private suspend fun stopInternal(id: String): InstanceProcesses.TerminationResult {
        transitions.update { it + (id to InstanceStatus.STOPPING) }
        try {
            if (desktop.active.value?.instanceId == id) desktop.stopNow()
            autostartJobs.remove(id)?.cancelAndJoin()
            withContext(Dispatchers.Main) {
                sessions.sessions.value.filter { it.instanceId == id }.forEach(sessions::close)
            }
            val result = withContext(dispatchers.io) { processes.terminate(paths.rootfsDir(id), graceMillis = STOP_GRACE_MILLIS) }
            started.update { it - id }
            return result
        } finally {
            transitions.update { it - id }
        }
    }

    /** Für „Alle beenden“ aus der Benachrichtigung. */
    fun stopAllAutostarts() {
        autostartJobs.values.forEach { it.cancel() }
        autostartJobs.clear()
        started.value = emptySet()
    }

    private fun stopMessage(r: InstanceProcesses.TerminationResult): String = when {
        r.terminated == 0 && r.remaining.isEmpty() -> "Instanz gestoppt"
        r.success -> "Instanz gestoppt (${r.terminated} Prozesse beendet" + (if (r.killed > 0) ", ${r.killed} erzwungen" else "") + ")"
        else -> "Nicht alle Prozesse ließen sich beenden: " + r.remaining.take(5).joinToString { "${it.name} (${it.pid})" }
    }

    // ---------------------------------------------------------------- Metadaten

    /** Liefert Fehlermeldungen oder eine leere Liste bei Erfolg. */
    suspend fun rename(id: String, name: String): List<String> {
        if (!Instance.isValidName(name.trim())) return listOf("Name darf nicht leer sein und höchstens ${Instance.MAX_NAME_LENGTH} Zeichen haben")
        repository.rename(id, name)
        return emptyList()
    }

    suspend fun updateConfig(id: String, config: InstanceConfig): List<String> {
        val errors = config.validate().toMutableList()
        config.autostartUser?.let { u ->
            if (u != "root" && GuestUsers.find(linux.environment(id).files, u) == null) errors += "Benutzer $u existiert nicht"
        }
        if (errors.isNotEmpty()) return errors
        repository.update(id) { it.copy(config = config) }
        return emptyList()
    }

    suspend fun installedSystem(id: String): InstalledSystem =
        withContext(dispatchers.io) { InstalledSystem.inspect(GuestFiles(paths.rootfsDir(id))) }

    suspend fun storage(id: String): StorageReport = withContext(dispatchers.io) {
        val rootfs = paths.rootfsDir(id)
        StorageReport(
            rootfs = FileTrees.usage(rootfs.toPath()),
            backupsBytes = backups(id).sumOf { it.sizeBytes },
            freeBytes = freeBytes(paths.instancesDir),
        )
    }

    fun backups(id: String): List<BackupEntry> =
        paths.backupsDir(id).listFiles { f -> f.isFile && BackupNaming.isBackupFile(f.name) }.orEmpty()
            .map { BackupEntry(it, it.length(), it.lastModified()) }
            .sortedByDescending { it.modifiedMillis }

    // ---------------------------------------------------------------- Sicherungen

    /** Neue interne Sicherung (Instanz wird vorher gestoppt). */
    fun createBackup(id: String) = runOperation(id, InstanceOperation.Kind.BACKUP, "Sicherung erstellen") { report ->
        val instance = requireInstance(id)
        val dir = paths.backupsDir(id).apply { mkdirs() }
        if (freeBytes(dir) in 0 until MIN_FREE_BYTES) throw BackupException("Zu wenig freier Speicher für eine Sicherung")
        exclusive(id, report) {
            val now = System.currentTimeMillis()
            val file = File(dir, BackupNaming.fileName(id, now))
            val partial = File(dir, file.name + PARTIAL)
            try {
                FileOutputStream(partial).use { out ->
                    writeBackup(instance, now, out, report)
                    out.fd.sync()
                }
                verifyStream(report) { partial.inputStream() }
                if (!partial.renameTo(file)) throw BackupException("Sicherung konnte nicht gespeichert werden")
            } finally {
                partial.delete()
            }
            "Sicherung erstellt: ${file.name} (${formatBytes(file.length())})"
        }
    }

    /** Exportiert die Instanz als neue Sicherung in eine per SAF gewählte Datei. */
    fun exportInstance(id: String, uri: Uri) = runOperation(id, InstanceOperation.Kind.EXPORT, "Instanz exportieren") { report ->
        val instance = requireInstance(id)
        exclusive(id, report) {
            try {
                openOutput(uri).use { out -> writeBackup(instance, System.currentTimeMillis(), out, report) }
                verifyStream(report) { openInput(uri) }
            } catch (e: Throwable) {
                deleteDocument(uri)
                throw e
            }
            "Exportiert und geprüft: ${displayName(uri)}"
        }
    }

    /** Kopiert eine interne Sicherung nach außen (SAF) und prüft die Kopie. */
    fun exportBackup(id: String, backup: File, uri: Uri) = runOperation(id, InstanceOperation.Kind.COPY, "Sicherung exportieren") { report ->
        val total = backup.length()
        try {
            openOutput(uri).use { out ->
                backup.inputStream().use { input -> copyWithProgress(input, out, total, report) }
            }
            verifyStream(report) { openInput(uri) }
        } catch (e: Throwable) {
            deleteDocument(uri)
            throw e
        }
        "Exportiert und geprüft: ${displayName(uri)}"
    }

    fun verifyBackup(id: String, backup: File) = runOperation(id, InstanceOperation.Kind.VERIFY, "Sicherung prüfen") { report ->
        val result = verifyStream(report) { backup.inputStream() }
        "Sicherung ist intakt: ${result.manifest.entries} Einträge, ${formatBytes(result.manifest.contentBytes)}"
    }

    fun deleteBackup(id: String, backup: File) = runOperation(id, InstanceOperation.Kind.DELETE, "Sicherung löschen") { _ ->
        require(backup.parentFile == paths.backupsDir(id)) { "not an internal backup" }
        if (!backup.delete()) throw BackupException("Löschen fehlgeschlagen")
        "Sicherung gelöscht"
    }

    /** Liest nur das Manifest (für den Bestätigungsdialog vor Import/Wiederherstellung). */
    suspend fun readManifest(uri: Uri): BackupManifest = withContext(dispatchers.io) { openInput(uri).use { BackupReader().readManifest(it) } }
    suspend fun readManifest(file: File): BackupManifest = withContext(dispatchers.io) { file.inputStream().use { BackupReader().readManifest(it) } }

    /** Stellt eine interne Sicherung wieder her (ersetzt das RootFS). */
    fun restore(id: String, backup: File) = restoreFrom(id, external = false) { backup.inputStream() }

    /** Stellt eine externe Sicherung (SAF) in dieser Instanz wieder her. */
    fun restore(id: String, uri: Uri) = restoreFrom(id, external = true) { openInput(uri) }

    /**
     * [external]: Die Sicherung stammt nicht aus dem App-internen Speicher.
     * Dann werden Autostart und LAN-Freigabe nicht übernommen (ADR-040).
     */
    private fun restoreFrom(id: String, external: Boolean, open: () -> InputStream) =
        runOperation(id, InstanceOperation.Kind.RESTORE, "Wiederherstellen") { report ->
            requireInstance(id)
            exclusive(id, report) {
                val rootfs = paths.rootfsDir(id).toPath()
                val staging = RootfsSwap.stagingFor(rootfs)
                FileTrees.delete(staging)
                val result = open().use { input ->
                    BackupReader().restore(input, staging, freeSpace = { freeBytes(paths.instancesDir) }, onProgress = report)
                }
                withContext(NonCancellable) {
                    report(BackupProgress(BackupProgress.Phase.SWAPPING))
                    RootfsSwap.commit(staging, rootfs)
                    val info = result.manifest.instance
                    var notes = emptyList<String>()
                    repository.update(id) {
                        val config = if (external) {
                            InstanceConfig.fromExternalBackup(info.config, it.config).also { (_, n) -> notes = n }.first
                        } else {
                            info.config.takeIf(InstanceConfig::isValid) ?: it.config
                        }
                        it.copy(
                            state = InstanceState.READY,
                            lastError = null,
                            defaultUser = info.defaultUser?.takeIf(InstanceConfig::isValidUserName),
                            config = config,
                        )
                    }
                    restoreMessage("Wiederhergestellt", result, notes)
                }
            }
        }

    /** Importiert eine Sicherung als **neue** Instanz. */
    fun import(uri: Uri) = runOperation(IMPORT_KEY, InstanceOperation.Kind.IMPORT, "Instanz importieren") { report ->
        report(BackupProgress(BackupProgress.Phase.PREPARING))
        val manifest = openInput(uri).use { BackupReader().readManifest(it) }
        val info = manifest.instance
        val names = repository.instances.value.mapTo(HashSet()) { it.name }
        val name = if (info.name in names) "${info.name} (Import)".take(Instance.MAX_NAME_LENGTH) else info.name
        val (config, notes) = InstanceConfig.fromExternalBackup(info.config)
        val instance = repository.create(name, info.sourceId, config)
        repository.update(instance.id) {
            it.copy(state = InstanceState.INSTALLING, defaultUser = info.defaultUser?.takeIf(InstanceConfig::isValidUserName))
        }
        linux.lock(instance.id)
        try {
            val rootfs = paths.rootfsDir(instance.id).toPath()
            val staging = RootfsSwap.stagingFor(rootfs)
            val result = openInput(uri).use { input ->
                BackupReader().restore(input, staging, freeSpace = { freeBytes(paths.instancesDir) }, onProgress = report)
            }
            withContext(NonCancellable) {
                RootfsSwap.commit(staging, rootfs)
                repository.update(instance.id) { it.copy(state = InstanceState.READY, lastError = null) }
            }
            restoreMessage("Importiert als „$name“", result, notes)
        } catch (e: Throwable) {
            withContext(NonCancellable) {
                runCatching { FileTrees.delete(paths.instanceDir(instance.id).toPath()) }
                repository.remove(instance.id)
            }
            throw e
        } finally {
            linux.unlock(instance.id)
        }
    }

    /** Löscht eine Instanz samt internen Sicherungen, nachdem ihre Prozesse beendet wurden. */
    fun delete(id: String, onDone: () -> Unit) = runOperation(id, InstanceOperation.Kind.DELETE, "Instanz löschen") { report ->
        val instance = repository.instances.value.firstOrNull { it.id == id } ?: throw BackupException("Instanz nicht gefunden")
        report(BackupProgress(BackupProgress.Phase.STOPPING))
        lifecycleLock(id).withLock {
            val stopped = stopInternal(id)
            if (!stopped.success) throw BackupException(stopMessage(stopped))
            linux.lock(id)
            try {
                linux.delete(instance)
                FileTrees.delete(paths.backupsDir(id).toPath())
            } finally {
                linux.unlock(id)
            }
        }
        withContext(Dispatchers.Main) { onDone() }
        _operations.update { it - id }
        "Gelöscht"
    }

    fun cancelOperation(key: String) {
        operationJobs[key]?.cancel()
    }

    // ---------------------------------------------------------------- Hilfen

    /** Stoppt die Instanz, sperrt sie und führt [block] aus (Status BUSY). */
    private suspend fun <T> exclusive(id: String, report: (BackupProgress) -> Unit, block: suspend () -> T): T =
        lifecycleLock(id).withLock {
            report(BackupProgress(BackupProgress.Phase.STOPPING))
            val stopped = stopInternal(id)
            if (!stopped.success) throw BackupException(stopMessage(stopped))
            transitions.update { it + (id to InstanceStatus.BUSY) }
            linux.lock(id)
            try {
                block()
            } finally {
                linux.unlock(id)
                transitions.update { it - id }
            }
        }

    private suspend fun writeBackup(instance: Instance, now: Long, out: OutputStream, report: (BackupProgress) -> Unit) {
        val system = runCatching { InstalledSystem.inspect(GuestFiles(paths.rootfsDir(instance.id))) }.getOrNull()
        val info = BackupInstanceInfo(
            id = instance.id,
            name = instance.name,
            sourceId = instance.sourceId,
            createdAtMillis = instance.createdAtMillis,
            defaultUser = instance.defaultUser,
            config = instance.config,
            distribution = system?.distribution?.id,
            architecture = system?.architecture,
        )
        BackupWriter().write(paths.rootfsDir(instance.id).toPath(), info, creator, now, out, report)
    }

    private suspend fun verifyStream(report: (BackupProgress) -> Unit, open: () -> InputStream): BackupReader.Result =
        open().use { BackupReader().verify(it, report) }

    private fun copyWithProgress(input: InputStream, out: OutputStream, total: Long, report: (BackupProgress) -> Unit) {
        val buffer = ByteArray(64 * 1024)
        var done = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            done += n
            report(BackupProgress(BackupProgress.Phase.WRITING, done, total))
        }
    }

    private fun restoreMessage(prefix: String, r: BackupReader.Result, notes: List<String> = emptyList()): String = buildString {
        append("$prefix: ${r.manifest.entries} Einträge, ${formatBytes(r.manifest.contentBytes)}, Prüfsumme in Ordnung")
        if (r.rejectedSymlinks.isNotEmpty()) append(". ${r.rejectedSymlinks.size} Symlinks mit Ziel außerhalb des RootFS verworfen")
        if (r.droppedSpecialBits > 0) append(". ${r.droppedSpecialBits} setuid/setgid/sticky-Bits nicht anwendbar (Android)")
        notes.forEach { append(". ").append(it) }
    }

    private fun runOperation(
        key: String,
        kind: InstanceOperation.Kind,
        title: String,
        block: suspend (report: (BackupProgress) -> Unit) -> String,
    ) {
        if (operationJobs[key]?.isActive == true) return
        if (key != IMPORT_KEY && kind != InstanceOperation.Kind.DELETE && linux.isBusy(key)) {
            post(key, "Instanz ist beschäftigt (Installation oder andere Operation)")
            return
        }
        _operations.update { it + (key to InstanceOperation(kind, title, BackupProgress(BackupProgress.Phase.PREPARING))) }
        operationJobs[key] = scope.launch(dispatchers.io) {
            foreground.acquire("backup-$key")
            var lastEmit = 0L
            val report: (BackupProgress) -> Unit = { p ->
                val now = System.nanoTime()
                // UI höchstens ~10× pro Sekunde aktualisieren
                if (now - lastEmit > 100_000_000 || p.phase != _operations.value[key]?.progress?.phase) {
                    lastEmit = now
                    _operations.update { m -> m[key]?.let { m + (key to it.copy(progress = p)) } ?: m }
                }
            }
            try {
                val result = block(report)
                _operations.update { m -> m[key]?.let { m + (key to it.copy(finished = true, result = result)) } ?: m }
            } catch (e: CancellationException) {
                _operations.update { m -> m + (key to InstanceOperation(kind, title, finished = true, error = "Abgebrochen – bestehende Daten blieben unverändert")) }
                throw e
            } catch (e: Exception) {
                _operations.update { m -> m + (key to InstanceOperation(kind, title, finished = true, error = describe(e))) }
            } finally {
                foreground.release("backup-$key")
            }
        }
    }

    private fun describe(e: Exception): String {
        val msg = e.message.orEmpty()
        return when {
            e is BackupException -> msg
            msg.contains("ENOSPC") || msg.contains("No space left", ignoreCase = true) -> "Speicher voll – Vorgang abgebrochen, unvollständige Dateien wurden entfernt"
            e is SecurityException -> "Kein Zugriff auf die gewählte Datei: $msg"
            e is IOException -> "Ein-/Ausgabefehler: $msg"
            else -> "${e.javaClass.simpleName}: $msg"
        }
    }

    private fun requireInstance(id: String): Instance =
        repository.instances.value.firstOrNull { it.id == id }?.takeIf { it.state == InstanceState.READY }
            ?: throw BackupException("Instanz ist nicht einsatzbereit")

    private fun openInput(uri: Uri): InputStream =
        context.contentResolver.openInputStream(uri) ?: throw BackupException("Datei konnte nicht geöffnet werden")

    private fun openOutput(uri: Uri): OutputStream {
        val resolver = context.contentResolver
        // "wt" kürzt eine vorhandene Datei; nicht jeder Anbieter unterstützt es.
        return runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: resolver.openOutputStream(uri, "w")
            ?: throw BackupException("Zieldatei konnte nicht geöffnet werden")
    }

    private fun deleteDocument(uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
    }

    private fun displayName(uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private fun scanAll(): Map<String, List<InstanceProcesses.GuestProcess>> =
        repository.instances.value.filter { it.state == InstanceState.READY }.associate { instance ->
            instance.id to runCatching { processes.scan(paths.rootfsDir(instance.id)).processes }.getOrDefault(emptyList())
        }

    private fun freeBytes(dir: File): Long = allocatableBytes(context, dir)

    private fun post(id: String, message: String) = _messages.update { it + (id to message) }

    @Synchronized
    private fun lifecycleLock(id: String): Mutex = lifecycle.getOrPut(id) { Mutex() }

    companion object {
        const val IMPORT_KEY = "import"
        private const val PARTIAL = ".partial"
        private const val POLL_MILLIS = 3_000L
        private const val STOP_GRACE_MILLIS = 5_000L
        private const val MAX_LOG = 200
        private const val MIN_FREE_BYTES = 64L * 1024 * 1024

        fun formatBytes(bytes: Long): String = when {
            bytes >= 1L shl 30 -> "%.2f GiB".format(bytes / (1L shl 30).toDouble())
            bytes >= 1L shl 20 -> "%.1f MiB".format(bytes / (1L shl 20).toDouble())
            bytes >= 1L shl 10 -> "%.0f KiB".format(bytes / 1024.0)
            else -> "$bytes B"
        }
    }
}
