package org.aetherlinux.linux

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
import org.aetherlinux.rootfs.RootfsInstallState
import org.aetherlinux.rootfs.RootfsInstaller
import org.aetherlinux.rootfs.RootfsLayout
import org.aetherlinux.rootfs.RootfsSource
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.api.ProcessRunner
import org.aetherlinux.runtime.linux.ArchBootstrap
import org.aetherlinux.runtime.linux.GuestUsers
import org.aetherlinux.runtime.linux.HostEnvironment
import org.aetherlinux.runtime.linux.LinuxEnvironment
import org.aetherlinux.runtime.linux.RuntimeSelfTest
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
    private val source: RootfsSource = RootfsSource.ARCH_LINUX_ARM_AARCH64,
) {
    private val _progress = MutableStateFlow<Map<String, SetupProgress>>(emptyMap())
    private val locks = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    val progress: StateFlow<Map<String, SetupProgress>> = _progress.asStateFlow()
    private val jobs = HashMap<String, Job>()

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

    /**
     * Legt eine Instanz an und startet Download, Prüfung, Entpacken und
     * Einrichtung. Nur installierbare Distributionen (derzeit Arch Linux ARM).
     */
    suspend fun createAndInstall(name: String, userName: String?, distribution: Distribution = Distributions.ARCH_LINUX_ARM): Instance {
        require(distribution.installable && distribution.source == source) { "${distribution.displayName} ist noch nicht installierbar" }
        val instance = instances.create(name, source.id)
        instances.update(instance.id) { it.copy(defaultUser = userName?.takeIf(GuestUsers::isValidName)) }
        install(instance.id)
        return instance
    }

    fun isBusy(id: String) = jobs[id]?.isActive == true || isLocked(id)

    fun install(id: String) {
        if (isBusy(id)) return
        val instance = instances.instances.value.firstOrNull { it.id == id } ?: return
        if (instance.sourceId != source.id) {
            scope.launch { fail(id, "Installationsquelle ${instance.sourceId} wird nicht unterstützt") }
            return
        }
        jobs[id] = scope.launch {
            foreground.acquire("setup-$id")
            try {
                runInstall(id)
            } finally {
                foreground.release("setup-$id")
            }
        }
    }

    fun cancel(id: String) {
        jobs[id]?.cancel()
        setProgress(id) { it.copy(finished = true, error = "Abgebrochen") }
        scope.launch { instances.updateState(id, InstanceState.BROKEN) }
    }

    private suspend fun runInstall(id: String) {
        val instance = instances.instances.value.first { it.id == id }
        instances.update(id) { it.copy(state = InstanceState.INSTALLING, lastError = null) }
        _progress.update { it + (id to SetupProgress("Vorbereitung", null)) }
        val installer = RootfsInstaller(paths.downloadsDir)
        var failure: String? = null
        installer.install(source, layout(id), host.nameservers()).collect { state ->
            when (state) {
                is RootfsInstallState.Downloading -> setProgress(id) {
                    it.copy(
                        phase = "Download (HTTPS)",
                        fraction = state.bytesTotal?.let { t -> state.bytesDone.toFloat() / t },
                        detail = "${state.bytesDone / MIB} / ${state.bytesTotal?.div(MIB) ?: "?"} MiB · ${state.mirror.removePrefix("https://")}",
                    )
                }
                is RootfsInstallState.VerifyingSignature -> setProgress(id) {
                    it.copy(phase = "Signaturprüfung (OpenPGP)", fraction = state.bytesDone.toFloat() / state.bytesTotal.coerceAtLeast(1), detail = "Schlüssel ${source.signingKeyFingerprint}")
                }
                is RootfsInstallState.Extracting -> setProgress(id) {
                    it.copy(phase = "Entpacken", fraction = state.compressedDone.toFloat() / state.compressedTotal.coerceAtLeast(1), detail = "${state.entriesDone} Einträge")
                }
                RootfsInstallState.Configuring -> setProgress(id) { it.copy(phase = "Konfiguration", fraction = null, detail = "") }
                is RootfsInstallState.Completed -> appendLog(id, "RootFS installiert: ${state.stats.files} Dateien, ${state.stats.symlinks} Symlinks, ${state.stats.hardlinksCopied} Hardlinks als Kopie")
                is RootfsInstallState.Failed -> failure = state.reason
            }
        }
        if (failure != null) return fail(id, failure)

        val bootstrap = ArchBootstrap(environment(id))
        if (!bootstrap.isBootstrapped()) {
            val options = ArchBootstrap.Options(userName = instance.defaultUser)
            var failedStep: String? = null
            bootstrap.run(options).collect { event ->
                when (event) {
                    is ArchBootstrap.Event.StepStarted -> setProgress(id) {
                        it.copy(phase = "Einrichtung ${event.index + 1}/${event.total}: ${event.step.title}", fraction = event.index.toFloat() / event.total, detail = "")
                    }
                    is ArchBootstrap.Event.Output -> appendLog(id, event.line)
                    is ArchBootstrap.Event.StepFinished -> appendLog(id, "→ ${event.step.title}: Exit ${event.result.exitCode}")
                    is ArchBootstrap.Event.Failed -> failedStep = "${event.step.title} fehlgeschlagen (Exit ${event.result.exitCode ?: event.result.launchError})"
                    ArchBootstrap.Event.Completed -> Unit
                }
            }
            if (failedStep != null) return fail(id, failedStep)
        }
        instances.update(id) { it.copy(state = InstanceState.READY, lastError = null) }
        setProgress(id) { it.copy(phase = "Fertig", fraction = 1f, finished = true) }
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
        jobs[instance.id]?.cancel()
        RootfsInstaller(paths.downloadsDir).delete(layout(instance.id))
        RootfsInstaller.deleteRecursively(paths.instanceDir(instance.id).toPath())
        instances.remove(instance.id)
        _progress.update { it - instance.id }
    }

    private fun setProgress(id: String, change: (SetupProgress) -> SetupProgress) =
        _progress.update { map -> map + (id to change(map[id] ?: SetupProgress("", null))) }

    private fun appendLog(id: String, line: String) =
        setProgress(id) { it.copy(log = (it.log + line).takeLast(MAX_LOG)) }

    private companion object {
        const val MIB = 1024L * 1024
        const val MAX_LOG = 400
    }
}

/** Halteanforderungen für den Foreground Service (Referenzzählung nach Schlüssel). */
interface ForegroundRequests {
    fun acquire(key: String)
    fun release(key: String)
}
