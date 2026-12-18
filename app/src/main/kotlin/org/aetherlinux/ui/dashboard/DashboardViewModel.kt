package org.aetherlinux.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.aetherlinux.desktop.DesktopManager
import org.aetherlinux.engine.desktop.DesktopSessionType
import org.aetherlinux.engine.desktop.DesktopState
import org.aetherlinux.engine.desktop.RenderBackend
import org.aetherlinux.engine.terminal.GuestTerminalSession
import org.aetherlinux.instance.Instance
import org.aetherlinux.instance.InstanceRepository
import org.aetherlinux.instance.InstanceState
import org.aetherlinux.linux.InstanceActivity
import org.aetherlinux.linux.InstanceManager
import org.aetherlinux.linux.InstanceStatus
import org.aetherlinux.linux.LinuxManager
import org.aetherlinux.linux.SetupProgress
import org.aetherlinux.rootfs.Distributions
import org.aetherlinux.rootfs.InstalledSystem
import org.aetherlinux.rootfs.SupportLevel
import org.aetherlinux.runtime.api.LinuxRuntime
import org.aetherlinux.runtime.api.RuntimeAvailability
import org.aetherlinux.runtime.process.InstanceProcesses
import org.aetherlinux.runtime.process.ProcessSupervisor
import org.aetherlinux.session.SessionManager
import org.aetherlinux.storage.StorageStats
import org.aetherlinux.ui.AppResources
import org.aetherlinux.ui.BatteryLevel
import org.aetherlinux.ui.DeviceInfo
import org.aetherlinux.ui.DeviceMemory
import org.aetherlinux.ui.HostStats
import org.aetherlinux.ui.UiPreferences

/** Kurzfassung einer Instanz für Auswahl und Anzeige. */
data class InstanceSummary(
    val id: String,
    val name: String,
    val state: InstanceState,
    val status: InstanceStatus,
    val defaultUser: String?,
    val distribution: String,
    val busy: Boolean,
    val setupPhase: String? = null,
    val setupFraction: Float? = null,
    val lastError: String? = null,
)

/** Installierte Distribution laut os-release und ELF-Header (nicht laut Katalog). */
data class SystemSummary(
    val title: String,
    val distribution: String?,
    val version: String?,
    val architecture: String?,
    val supported: Boolean,
    val packageManager: String?,
)

data class RuntimeSummary(
    val id: String,
    /** `null`, solange die Prüfung läuft. */
    val available: Boolean?,
    val reason: String?,
    val trackedProcesses: Int,
    val processLimit: Int,
)

data class MemorySummary(
    val device: DeviceMemory,
    /** Speicher der Gastprozesse der aktiven Instanz (PSS, sonst RSS). */
    val instanceBytes: Long,
    val instanceProcesses: Int,
    /** Prozesse und Speicher je Gruppe (Desktop, Terminal/Autostart, verwaist). */
    val byRole: Map<InstanceProcesses.Role, Pair<Int, Long>> = emptyMap(),
)

data class SessionSummary(
    val id: Int,
    val title: String,
    val instanceId: String,
    val user: String,
    val running: Boolean,
)

data class DesktopSummary(
    val state: DesktopState,
    val instanceId: String?,
    val user: String?,
    /** Sitzungsart und Bildweg, z. B. „KDE Plasma 6 · KWin (virtuell) → RFB-Brücke“. */
    val backend: String? = null,
    /** Renderer der Linux-Anwendungen laut Start-Einstellung (mit Rückfallgrund). */
    val renderer: String? = null,
)

data class DashboardUiState(
    val loaded: Boolean = false,
    val instances: List<InstanceSummary> = emptyList(),
    val active: InstanceSummary? = null,
    val system: SystemSummary? = null,
    val systemError: String? = null,
    val runtime: RuntimeSummary? = null,
    val memory: MemorySummary? = null,
    val storage: StorageStats? = null,
    /** CPU-Last der Gastprozesse der aktiven Instanz in Prozent eines Kerns; null = (noch) nicht messbar. */
    val cpuPercent: Int? = null,
    val battery: BatteryLevel? = null,
    val device: DeviceInfo? = null,
    val sessions: List<SessionSummary> = emptyList(),
    val desktop: DesktopSummary = DesktopSummary(DesktopState.Stopped, null, null),
    val resources: AppResources? = null,
    /** Erkannte Beendigungen: Desktop-Ereignisse und Android-Exit-Gründe des App-Prozesses. */
    val terminations: List<String> = emptyList(),
) {
    /** Sitzungen der aktiven Instanz zuerst. */
    val activeSessions: List<SessionSummary> get() = sessions.filter { it.instanceId == active?.id }
}

/**
 * Wählt die Instanz, die die Übersicht zeigt: die vom Nutzer gewählte, sonst
 * die erste laufende, sonst die erste bereite, sonst die erste überhaupt.
 */
fun resolveActiveInstance(instances: List<Instance>, activity: Map<String, InstanceActivity>, preferred: String?): Instance? =
    instances.firstOrNull { it.id == preferred }
        ?: instances.firstOrNull { activity[it.id]?.isActive == true }
        ?: instances.firstOrNull { it.state == InstanceState.READY }
        ?: instances.firstOrNull()

fun InstalledSystem.toSummary(): SystemSummary = SystemSummary(
    title = title,
    distribution = distribution?.displayName,
    version = osRelease?.versionId ?: osRelease?.values?.get("BUILD_ID"),
    architecture = architecture,
    supported = distribution?.support == SupportLevel.SUPPORTED,
    packageManager = distribution?.packageManager?.name?.lowercase(),
)

/**
 * Übersicht. Alle Werte stammen aus den laufenden Managern bzw. aus Android
 * (Speicher, Datenträger); Messwerte werden nur abgefragt, solange die
 * Übersicht sichtbar ist.
 */
class DashboardViewModel(
    private val repository: InstanceRepository,
    private val manager: InstanceManager,
    private val linux: LinuxManager,
    private val sessions: SessionManager,
    private val desktop: DesktopManager,
    private val runtime: LinuxRuntime,
    private val supervisor: ProcessSupervisor,
    private val host: HostStats,
    private val preferences: UiPreferences,
) : ViewModel() {
    private val availability = MutableStateFlow<RuntimeAvailability?>(null)
    private val system = MutableStateFlow<Pair<String, Result<SystemSummary>>?>(null)
    /** Historisch (vor diesem Start); einmal lesen genügt. */
    private val exitReasons = flow { emit(host.exitReasons()) }.flowOn(Dispatchers.IO)

    private data class HostSample(
        val memory: DeviceMemory,
        val storage: StorageStats?,
        val battery: BatteryLevel?,
        val cpuPercent: Int?,
        val resources: AppResources,
    )

    /** Gerätespeicher, Datenträger, Akku und CPU-Zeit der aktiven Instanz, alle 5 s. */
    private val hostSamples: Flow<HostSample> = flow {
        var prev: Triple<String, Long, Long>? = null // Instanz, CPU-Ticks, Zeitpunkt
        while (true) {
            val activity = manager.activity.value
            val active = resolveActiveInstance(repository.instances.value, activity, preferences.activeInstanceId.value)
            val now = System.currentTimeMillis()
            val ticks = active?.let { a -> activity[a.id]?.processes?.sumOf { it.cpuTicks } }
            val cpu = if (active != null && ticks != null && prev?.first == active.id && activity[active.id]?.processes?.isNotEmpty() == true) {
                InstanceProcesses.cpuPercent(prev.second, prev.third, ticks, now, host.clockTicksPerSecond)
            } else null
            prev = if (active != null && ticks != null) Triple(active.id, ticks, now) else null
            emit(HostSample(host.memory(), runCatching { host.storage() }.getOrNull(), host.battery(), cpu, host.resources()))
            delay(SAMPLE_MILLIS)
        }
    }.flowOn(Dispatchers.IO)

    /** Titel und Zustand der Terminals ändern sich ohne neue Liste; daher zyklisch abbilden. */
    private val sessionSummaries: Flow<List<SessionSummary>> = combine(sessions.sessions, ticker(SESSION_MILLIS)) { list, _ ->
        list.map(::summarize)
    }.distinctUntilChanged()

    private val core = combine(
        repository.instances,
        manager.activity,
        preferences.activeInstanceId,
        linux.progress,
    ) { instances, activity, preferred, progress ->
        val summaries = instances.map { summarize(it, activity[it.id], progress[it.id]) }
        val active = resolveActiveInstance(instances, activity, preferred)
        Triple(summaries, active?.let { a -> summaries.first { it.id == a.id } }, active?.let { activity[it.id] })
    }

    val state: StateFlow<DashboardUiState> = combine(
        core,
        combine(availability, supervisor.processes.map { it.size }) { a, n -> a to n },
        hostSamples,
        combine(sessionSummaries, desktop.state, desktop.active) { s, d, a -> s to desktopSummary(d, a) },
        combine(system, desktop.events, exitReasons) { sys, events, exits -> Triple(sys, events, exits) },
    ) { (instances, active, activity), (avail, tracked), sample, (sessionList, desktopSummary), (sys, events, exits) ->
        val sysForActive = sys?.takeIf { it.first == active?.id }?.second
        DashboardUiState(
            loaded = true,
            instances = instances,
            active = active,
            system = sysForActive?.getOrNull(),
            systemError = sysForActive?.exceptionOrNull()?.let { it.message ?: it.toString() },
            runtime = RuntimeSummary(
                id = runtime.id,
                available = avail?.let { it == RuntimeAvailability.Available },
                reason = (avail as? RuntimeAvailability.Unavailable)?.reason,
                trackedProcesses = tracked,
                processLimit = ProcessSupervisor.ANDROID_PHANTOM_PROCESS_LIMIT,
            ),
            memory = MemorySummary(
                sample.memory,
                activity?.memoryBytes ?: 0,
                activity?.processCount ?: 0,
                activity?.processes.orEmpty().filterNot { it.isTracer }.groupBy { it.role }
                    .mapValues { (_, list) -> list.size to list.sumOf { it.memoryBytes } },
            ),
            storage = sample.storage,
            cpuPercent = sample.cpuPercent,
            battery = sample.battery,
            device = host.device(),
            sessions = sessionList,
            desktop = desktopSummary,
            resources = sample.resources,
            terminations = events.reversed() + exits.map { "Android: $it" },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState())

    private fun desktopSummary(state: DesktopState, a: DesktopManager.Active?) = DesktopSummary(
        state, a?.instanceId, a?.user?.name,
        backend = a?.options?.session?.let {
            when (it) {
                DesktopSessionType.PLASMA -> "KDE Plasma 6 · KWin (virtuelle Ausgabe) → RFB-Brücke, Shared Memory"
                DesktopSessionType.OPENBOX -> "Openbox · Xvnc (X11) → RFB"
            }
        },
        renderer = a?.let {
            when (it.options.render) {
                RenderBackend.VIRGL -> "VirGL (OpenGL auf der Android-GPU)"
                RenderBackend.SOFTWARE -> "llvmpipe (Software, CPU)"
            } + (it.renderFallback?.let { f -> " – $f" } ?: "")
        },
    )

    init {
        viewModelScope.launch { availability.value = runtime.availability() }
        // Distribution der aktiven, installierten Instanz einmal je Wechsel lesen.
        viewModelScope.launch {
            core.map { (_, active, _) -> active?.takeIf { it.state == InstanceState.READY }?.id }
                .distinctUntilChanged()
                .collect { id ->
                    if (id == null) {
                        system.value = null
                        return@collect
                    }
                    val result = try {
                        Result.success(manager.installedSystem(id).toSummary())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    system.value = id to result
                }
        }
    }

    fun selectInstance(id: String) = preferences.setActiveInstance(id)
    fun startInstance(id: String) = manager.start(id)
    fun stopInstance(id: String) = manager.stop(id)
    fun stopDesktop() = desktop.stop()

    /** Öffnet ein Terminal (Standardbenutzer oder root); liefert die Sitzungsnummer. */
    fun openTerminal(id: String, asRoot: Boolean): Result<Int> = runCatching {
        val instance = repository.instances.value.first { it.id == id }
        val user = if (asRoot) org.aetherlinux.runtime.api.GuestUser.ROOT else linux.defaultUser(instance)
        sessions.open(id, user, user.name).id
    }

    private fun summarize(instance: Instance, activity: InstanceActivity?, progress: SetupProgress?) = InstanceSummary(
        id = instance.id,
        name = instance.name,
        state = instance.state,
        status = activity?.status ?: InstanceStatus.STOPPED,
        defaultUser = instance.defaultUser,
        distribution = Distributions.bySourceId(instance.sourceId)?.displayName ?: instance.sourceId,
        busy = manager.isBusy(instance.id),
        setupPhase = progress?.takeIf { !it.finished }?.phase,
        setupFraction = progress?.takeIf { !it.finished }?.fraction,
        lastError = instance.lastError,
    )

    private fun summarize(session: GuestTerminalSession) = SessionSummary(
        id = session.id,
        title = session.title.value,
        instanceId = session.instanceId,
        user = session.userName,
        running = session.isRunning,
    )

    private companion object {
        const val SAMPLE_MILLIS = 5_000L
        const val SESSION_MILLIS = 2_000L

        fun ticker(millis: Long): Flow<Unit> = flow {
            while (true) {
                emit(Unit)
                delay(millis)
            }
        }
    }
}
