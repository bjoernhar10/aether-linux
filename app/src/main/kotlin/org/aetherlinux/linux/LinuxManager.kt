package org.aetherlinux.linux

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.aetherlinux.instance.Instance
import org.aetherlinux.instance.InstanceConfig
import org.aetherlinux.instance.InstanceRepository
import org.aetherlinux.instance.InstanceState
import org.aetherlinux.rootfs.Distribution
import org.aetherlinux.rootfs.Distributions
import org.aetherlinux.rootfs.RootfsInstaller
import org.aetherlinux.rootfs.RootfsLayout
import org.aetherlinux.rootfs.RootfsSource
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.api.ProcessRunner
import org.aetherlinux.runtime.linux.GuestUsers
import org.aetherlinux.runtime.linux.HostEnvironment
import org.aetherlinux.runtime.linux.LinuxEnvironment
import org.aetherlinux.runtime.linux.RuntimeSelfTest
import org.aetherlinux.runtime.linux.setup.GuestShell
import org.aetherlinux.runtime.linux.setup.InstallProfile
import org.aetherlinux.runtime.linux.setup.SetupEvent
import org.aetherlinux.runtime.linux.setup.SetupPipeline
import org.aetherlinux.runtime.linux.setup.SetupRecord
import org.aetherlinux.runtime.linux.setup.SetupStage
import org.aetherlinux.runtime.linux.setup.SetupStatus
import org.aetherlinux.runtime.linux.setup.SetupStore
import org.aetherlinux.runtime.linux.setup.Transfer
import org.aetherlinux.runtime.linux.setup.VerificationOutcome
import org.aetherlinux.runtime.proot.ProotRuntime
import org.aetherlinux.storage.AppPaths

/** Fortschritt einer laufenden Installation/Einrichtung (für die UI). */
data class SetupProgress(
    val phase: String,
    /** 0..1 oder `null` (unbestimmt). */
    val fraction: Float?,
    val detail: String = "",
    val log: List<String> = emptyList(),
    val finished: Boolean = false,
    val error: String? = null,
)

/** Zustand einer Installation für den Assistenten: gespeicherter Stand + Live-Werte. */
data class SetupState(
    val record: SetupRecord,
    val running: Boolean = false,
    val stage: SetupStage? = record.currentStage,
    /** Anteil der laufenden Stufe (0..1) oder `null` (unbestimmt). */
    val stageFraction: Float? = null,
    val detail: String = "",
    val transfer: Transfer? = null,
    /** Letzte Protokollzeilen; vollständig in [SetupStore.logFile]. */
    val log: List<String> = emptyList(),
    val verification: List<VerificationOutcome> = record.verification,
) {
    val overallFraction: Float
        get() = if (record.isComplete) 1f else SetupStage.overall(record.completedStages, stage, stageFraction)
}

/**
 * Lebenszyklus der Linux-Instanzen: Installation, Ersteinrichtung,
 * Selbsttest, Löschen. Langläufer laufen im Anwendungs-Scope und halten über
 * [ForegroundRequests] den Foreground Service am Leben.
 */
class LinuxManager(
    private val paths: AppPaths,
    private val instances: InstanceRepository,
    private val runtime: ProotRuntime,
    private val runner: ProcessRunner,
    private val host: HostEnvironment,
    private val scope: CoroutineScope,
    private val foreground: ForegroundRequests,
    /** Freier Speicher eines Verzeichnisses (Android: [allocatableBytes]). */
    private val freeSpace: (File) -> Long,
    private val source: RootfsSource = RootfsSource.ARCH_LINUX_ARM_AARCH64,
) {
    private val _progress = MutableStateFlow<Map<String, SetupProgress>>(emptyMap())
    private val locks = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    val progress: StateFlow<Map<String, SetupProgress>> = _progress.asStateFlow()
    private val jobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val _setup = MutableStateFlow<Map<String, SetupState>>(emptyMap())

    /** Live-Zustand der Installationen je Instanz (Assistent). */
    val setup: StateFlow<Map<String, SetupState>> = _setup.asStateFlow()

    fun layout(id: String) = RootfsLayout(paths.rootfsDir(id))

    /**
     * Ausführungsumgebung mit der Konfiguration der Instanz (Umgebung,
     * Hostname, DNS). Prozessstarts scheitern, solange die Instanz gesperrt ist.
     */
    fun environment(id: String): LinuxEnvironment {
        val config = instances.instances.value.firstOrNull { it.id == id }?.config?.takeIf { it.isValid } ?: InstanceConfig()
        return LinuxEnvironment(
            rootfs = paths.rootfsDir(id).absoluteFile,
            stateDirectory = File(paths.instanceDir(id), "state"),
            runtime = runtime,
            runner = runner,
            host = host,
            extraEnvironment = config.guestEnvironment(),
            hostname = config.hostname,
            nameserverOverride = config.dnsServers,
            launchGuard = { check(id !in locks) { "Instanz ist gesperrt: Sicherung oder Wiederherstellung läuft" } },
            lanServers = config.lanServers,
        )
    }

    /** Sperrt Prozessstarts einer Instanz (Sicherung, Wiederherstellung, Löschen). */
    fun lock(id: String) { locks.add(id) }
    fun unlock(id: String) { locks.remove(id) }
    fun isLocked(id: String): Boolean = id in locks

    fun users(id: String): List<GuestUser> =
        runCatching { GuestUsers.list(environment(id).files) }.getOrDefault(emptyList())

    fun defaultUser(instance: Instance): GuestUser =
        instance.defaultUser?.let { name -> runCatching { GuestUsers.find(environment(instance.id).files, name) }.getOrNull() }
            ?: GuestUser.ROOT

    /** Persistenter Installationsstand der Instanz (`setup.json`, `setup.log`). */
    fun setupStore(id: String) = SetupStore(paths.instanceDir(id))

    /**
     * Legt eine Instanz an und startet die Installation mit [profile]
     * (Einrichtungsassistent, ADR-038). Nur installierbare Distributionen.
     */
    suspend fun startSetup(
        name: String,
        profile: InstallProfile,
        userName: String?,
        distribution: Distribution = Distributions.ARCH_LINUX_ARM,
    ): Instance {
        require(distribution.installable && distribution.source == source) { "${distribution.displayName} ist noch nicht installierbar" }
        val user = userName?.takeIf(GuestUsers::isValidName)
        val instance = instances.create(name, source.id)
        instances.update(instance.id) { it.copy(defaultUser = user, state = InstanceState.INSTALLING) }
        val record = SetupRecord(instanceId = instance.id, profile = profile, userName = user, createdAt = System.currentTimeMillis())
        setupStore(instance.id).save(record)
        _setup.update { it + (instance.id to SetupState(record)) }
        launchSetup(instance.id)
        return instance
    }

    /** Früherer Einstieg (Minimalprofil); neue Installationen laufen über den Assistenten. */
    suspend fun createAndInstall(name: String, userName: String?, distribution: Distribution = Distributions.ARCH_LINUX_ARM): Instance =
        startSetup(name, InstallProfile.MINIMAL, userName, distribution)

    fun isBusy(id: String) = jobs[id]?.isActive == true || isLocked(id)

    /** Setzt eine fehlgeschlagene, abgebrochene oder unterbrochene Installation fort. */
    fun install(id: String) = launchSetup(id)

    fun resumeSetup(id: String) = launchSetup(id)

    private fun launchSetup(id: String) {
        if (isBusy(id)) return
        val instance = instances.instances.value.firstOrNull { it.id == id } ?: return
        if (instance.sourceId != source.id) {
            scope.launch { fail(id, "Installationsquelle ${instance.sourceId} wird nicht unterstützt") }
            return
        }
        val store = setupStore(id)
        if (store.load() == null) {
            // Instanz aus einer älteren Version ohne Installationsstand: Minimalprofil.
            store.save(SetupRecord(instanceId = id, profile = InstallProfile.MINIMAL, userName = instance.defaultUser, createdAt = System.currentTimeMillis()))
        }
        jobs[id] = scope.launch {
            foreground.acquire("setup-$id")
            try {
                runSetup(id, store)
            } finally {
                foreground.release("setup-$id")
                jobs.remove(id)
                refreshSetup(id, running = false)
            }
        }
    }

    /** Bricht eine laufende Installation ab; der Stand bleibt zum Fortsetzen erhalten. */
    fun cancel(id: String) {
        val job = jobs[id] ?: return
        job.cancel()
        setProgress(id) { it.copy(finished = true, error = "Abgebrochen") }
        scope.launch {
            job.join()
            instances.update(id) { it.copy(state = InstanceState.BROKEN, lastError = CANCELLED_MESSAGE) }
        }
    }

    /**
     * Sauberes Zurücksetzen nach Bestätigung in der App: bricht ab und
     * entfernt RootFS, Staging, Installationsstand, Protokoll und – wenn keine
     * andere Installation läuft – die teilweise geladenen Archive.
     */
    suspend fun resetSetup(id: String) {
        jobs[id]?.cancelAndJoin()
        val instance = instances.instances.value.firstOrNull { it.id == id }
        RootfsInstaller(paths.downloadsDir).delete(layout(id))
        RootfsInstaller.deleteRecursively(paths.instanceDir(id).toPath())
        if (jobs.none { it.value.isActive }) {
            File(paths.downloadsDir, "${source.id}-${source.archiveFileName}").delete()
            File(paths.downloadsDir, "${source.id}-${source.archiveFileName}.sig").delete()
        }
        if (instance != null) instances.remove(id)
        _progress.update { it - id }
        _setup.update { it - id }
    }

    /**
     * Beim App-Start: Installationen, deren Prozess beendet wurde, als
     * unterbrochen markieren, und keine unvollständige Installation als bereit
     * anzeigen.
     */
    suspend fun recoverInterrupted() {
        for (instance in instances.instances.value) {
            if (jobs[instance.id]?.isActive == true) continue
            val store = setupStore(instance.id)
            var record = store.load()
            if (record != null && record.status == SetupStatus.RUNNING) {
                record = record.copy(status = SetupStatus.INTERRUPTED, error = INTERRUPTED_MESSAGE, failedStage = record.currentStage, updatedAt = System.currentTimeMillis())
                store.save(record)
            }
            val incomplete = record != null && !record.isComplete
            when {
                instance.state == InstanceState.INSTALLING ->
                    instances.update(instance.id) { it.copy(state = InstanceState.BROKEN, lastError = record?.error ?: INTERRUPTED_MESSAGE) }
                instance.state == InstanceState.READY && incomplete ->
                    instances.update(instance.id) { it.copy(state = InstanceState.BROKEN, lastError = record?.error ?: INTERRUPTED_MESSAGE) }
            }
            if (record != null) _setup.update { it + (instance.id to SetupState(record, log = store.tail(LOG_TAIL))) }
        }
    }

    /** Erste Instanz mit unvollständiger Installation (für den Assistenten). */
    fun pendingSetup(): SetupState? = _setup.value.values
        .filter { !it.record.isComplete && instances.instances.value.any { i -> i.id == it.record.instanceId } }
        .maxByOrNull { it.record.updatedAt }

    private suspend fun runSetup(id: String, store: SetupStore) {
        instances.update(id) { it.copy(state = InstanceState.INSTALLING, lastError = null) }
        _progress.update { it + (id to SetupProgress("Vorbereitung", null)) }
        refreshSetup(id, running = true)
        val pipeline = SetupPipeline(
            store = store,
            source = source,
            layout = layout(id),
            rootfs = RootfsInstaller(paths.downloadsDir),
            nameservers = host::nameservers,
            shell = { GuestShell.of(environment(id)) },
            freeBytes = { freeSpace(paths.instanceDir(id)) },
        )
        pipeline.run().collect { event -> onSetupEvent(id, event) }
        val record = store.load()
        if (record != null && record.isComplete) {
            instances.update(id) { it.copy(state = InstanceState.READY, lastError = null) }
            setProgress(id) { it.copy(phase = "Fertig", fraction = 1f, finished = true, error = null) }
        } else {
            fail(id, record?.error ?: "Installation unvollständig")
        }
    }

    private fun onSetupEvent(id: String, event: SetupEvent) {
        when (event) {
            is SetupEvent.RecordChanged -> updateSetup(id) {
                it.copy(record = event.record, stage = event.record.currentStage, verification = event.record.verification)
            }
            is SetupEvent.Progress -> {
                updateSetup(id) { it.copy(stage = event.stage, stageFraction = event.fraction, detail = event.detail, transfer = event.transfer) }
                val overall = SetupStage.overall(_setup.value[id]?.record?.completedStages.orEmpty(), event.stage, event.fraction)
                setProgress(id) { it.copy(phase = event.stage.title, fraction = overall, detail = event.detail, finished = false, error = null) }
            }
            is SetupEvent.Log -> {
                val line = if (event.isError) "! ${event.line}" else event.line
                updateSetup(id) { it.copy(log = (it.log + line).takeLast(LOG_TAIL)) }
                appendLog(id, event.line)
            }
            is SetupEvent.Verified -> updateSetup(id) { it.copy(verification = it.verification + event.outcome) }
        }
    }

    private fun updateSetup(id: String, change: (SetupState) -> SetupState) = _setup.update { map ->
        val current = map[id] ?: setupStore(id).load()?.let { SetupState(it) } ?: return@update map
        map + (id to change(current))
    }

    private fun refreshSetup(id: String, running: Boolean) {
        val store = setupStore(id)
        val record = store.load() ?: return
        _setup.update { map ->
            val current = map[id]
            map + (id to (current?.copy(record = record, running = running) ?: SetupState(record, running = running, log = store.tail(LOG_TAIL))))
        }
    }

    private suspend fun fail(id: String, reason: String) {
        instances.update(id) { it.copy(state = InstanceState.BROKEN, lastError = reason) }
        setProgress(id) { it.copy(finished = true, error = reason) }
    }

    suspend fun selfTest(instance: Instance, onResult: (RuntimeSelfTest.CheckResult) -> Unit): List<RuntimeSelfTest.CheckResult> {
        foreground.acquire("selftest-${instance.id}")
        try {
            val env = environment(instance.id)
            val user = defaultUser(instance).takeUnless { it.isRoot }
            val test = RuntimeSelfTest(env)
            return test.run(test.checks(user = user), onResult)
        } finally {
            foreground.release("selftest-${instance.id}")
        }
    }

    suspend fun delete(instance: Instance) {
        jobs[instance.id]?.cancelAndJoin()
        RootfsInstaller(paths.downloadsDir).delete(layout(instance.id))
        RootfsInstaller.deleteRecursively(paths.instanceDir(instance.id).toPath())
        instances.remove(instance.id)
        _progress.update { it - instance.id }
        _setup.update { it - instance.id }
    }

    private fun setProgress(id: String, change: (SetupProgress) -> SetupProgress) =
        _progress.update { map -> map + (id to change(map[id] ?: SetupProgress("", null))) }

    private fun appendLog(id: String, line: String) =
        setProgress(id) { it.copy(log = (it.log + line).takeLast(MAX_LOG)) }

    private companion object {
        const val MAX_LOG = 400
        const val LOG_TAIL = 500
        const val CANCELLED_MESSAGE = "Installation abgebrochen – im Assistenten fortsetzen oder zurücksetzen"
        const val INTERRUPTED_MESSAGE = "Installation unterbrochen – im Assistenten fortsetzen oder zurücksetzen"
    }
}

/** Halteanforderungen für den Foreground Service (Referenzzählung nach Schlüssel). */
interface ForegroundRequests {
    fun acquire(key: String)
    fun release(key: String)
}
