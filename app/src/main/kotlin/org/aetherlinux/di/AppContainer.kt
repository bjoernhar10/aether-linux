package org.aetherlinux.di

import android.content.Context
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.aetherlinux.compat.AndroidDeviceFactsCollector
import org.aetherlinux.compat.CompatibilityChecker
import org.aetherlinux.core.DefaultDispatcherProvider
import org.aetherlinux.engine.terminal.TerminalSettingsStore
import org.aetherlinux.core.DispatcherProvider
import org.aetherlinux.desktop.AppManager
import org.aetherlinux.desktop.DesktopManager
import org.aetherlinux.diagnostics.CrashLog
import org.aetherlinux.diagnostics.DiagnosticsCollector
import org.aetherlinux.desktop.DesktopSettingsStore
import org.aetherlinux.instance.FileInstanceRepository
import org.aetherlinux.instance.InstanceRepository
import org.aetherlinux.linux.AndroidHostEnvironment
import org.aetherlinux.linux.InstanceManager
import org.aetherlinux.linux.LinuxManager
import org.aetherlinux.linux.allocatableBytes
import org.aetherlinux.runtime.api.ProcessRunner
import org.aetherlinux.runtime.gpu.GpuInfoRunner
import org.aetherlinux.runtime.gpu.VirglServer
import org.aetherlinux.runtime.nativeprobe.NativeProbeRunner
import org.aetherlinux.runtime.nativeprobe.ProbeExecutor
import org.aetherlinux.runtime.process.JvmProcessRunner
import org.aetherlinux.runtime.process.ProcessSupervisor
import org.aetherlinux.runtime.proot.ProotConfig
import org.aetherlinux.runtime.proot.ProotRuntime
import org.aetherlinux.service.ForegroundTracker
import org.aetherlinux.session.SessionManager
import org.aetherlinux.session.TerminalWorkspace
import org.aetherlinux.storage.AppPaths
import org.aetherlinux.storage.StatFsStorageInfo
import org.aetherlinux.storage.StorageInfo
import org.aetherlinux.ui.AndroidHostStats
import org.aetherlinux.ui.HostStats
import org.aetherlinux.ui.SharedUiPreferences
import org.aetherlinux.ui.UiPreferences

/**
 * Objektgraph der App. Bewusst ohne DI-Framework (ADR-012): wenige,
 * langlebige Singletons, explizit verdrahtet, ohne Annotation Processing.
 */
interface AppContainer {
    val dispatchers: DispatcherProvider
    val applicationScope: CoroutineScope
    val paths: AppPaths
    val storageInfo: StorageInfo
    val processSupervisor: ProcessSupervisor
    val processRunner: ProcessRunner
    val probeExecutor: ProbeExecutor
    val compatibilityChecker: CompatibilityChecker
    val instanceRepository: InstanceRepository
    val linuxRuntime: ProotRuntime
    val foregroundTracker: ForegroundTracker
    val linuxManager: LinuxManager
    val sessionManager: SessionManager
    val terminalSettings: TerminalSettingsStore
    val terminalWorkspace: TerminalWorkspace
    val desktopManager: DesktopManager
    val appManager: AppManager
    val desktopSettings: DesktopSettingsStore
    val instanceManager: InstanceManager
    val uiPreferences: UiPreferences
    val hostStats: HostStats
    val crashLog: CrashLog
    val diagnostics: DiagnosticsCollector
}

class DefaultAppContainer(context: Context) : AppContainer {
    private val appContext = context.applicationContext

    override val dispatchers: DispatcherProvider = DefaultDispatcherProvider
    override val paths: AppPaths = AppPaths.from(appContext)
    override val crashLog = CrashLog(java.io.File(paths.filesDir, "diagnostics"))
    // Letztes Netz: Fehler einer Hintergrundaufgabe protokollieren statt die App zu beenden.
    override val applicationScope = CoroutineScope(
        SupervisorJob() + dispatchers.default +
            CoroutineExceptionHandler { _, e ->
                android.util.Log.e("Aether", "Unbehandelter Fehler im Hintergrund", e)
                runCatching { crashLog.recordError("Hintergrundaufgabe", e) }
            },
    )
    override val storageInfo: StorageInfo = StatFsStorageInfo()
    override val processSupervisor = ProcessSupervisor()
    override val processRunner: ProcessRunner = JvmProcessRunner(dispatchers, processSupervisor)

    override val probeExecutor: ProbeExecutor by lazy {
        NativeProbeRunner(paths, processRunner, dispatchers)
    }

    override val compatibilityChecker: CompatibilityChecker by lazy {
        CompatibilityChecker(
            AndroidDeviceFactsCollector(appContext, paths, storageInfo, dispatchers),
            probeExecutor,
        )
    }

    override val instanceRepository: InstanceRepository by lazy {
        FileInstanceRepository(paths.instanceStore, dispatchers)
    }

    override val linuxRuntime: ProotRuntime by lazy {
        paths.prootTmpDir.mkdirs()
        ProotRuntime(
            ProotConfig(
                prootExecutable = paths.nativeExecutable(ProotRuntime.PROOT_LIBRARY),
                loaderExecutable = paths.nativeExecutable(ProotRuntime.LOADER_LIBRARY),
                tmpDirectory = paths.prootTmpDir,
                // Android-Kernel bieten memfd_create (ab 3.17); die ashmem-Nachbildung
                // ist nur für sehr alte Kernel nötig und bleibt aus.
                emulateMemfdViaAshmem = false,
            ),
        )
    }

    override val foregroundTracker: ForegroundTracker by lazy { ForegroundTracker(appContext) }

    override val linuxManager: LinuxManager by lazy {
        LinuxManager(
            paths = paths,
            instances = instanceRepository,
            runtime = linuxRuntime,
            runner = processRunner,
            host = AndroidHostEnvironment(appContext),
            scope = applicationScope,
            foreground = foregroundTracker,
            freeSpace = { dir -> allocatableBytes(appContext, dir) },
        )
    }

    override val terminalSettings: TerminalSettingsStore by lazy { TerminalSettingsStore(appContext) }

    override val terminalWorkspace: TerminalWorkspace by lazy { TerminalWorkspace() }

    override val desktopSettings: DesktopSettingsStore by lazy { DesktopSettingsStore(appContext) }

    override val desktopManager: DesktopManager by lazy {
        DesktopManager(
            linuxManager, paths, foregroundTracker, applicationScope,
            GpuInfoRunner(paths, processRunner), VirglServer(paths, processRunner, applicationScope),
            micPermission = {
                androidx.core.content.ContextCompat.checkSelfPermission(appContext, android.Manifest.permission.RECORD_AUDIO) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            },
        )
    }

    override val appManager: AppManager by lazy { AppManager(linuxManager, paths, applicationScope) }

    override val instanceManager: InstanceManager by lazy {
        InstanceManager(
            context = appContext,
            paths = paths,
            repository = instanceRepository,
            linux = linuxManager,
            sessions = sessionManager,
            desktop = desktopManager,
            foreground = foregroundTracker,
            scope = applicationScope,
            dispatchers = dispatchers,
            creator = "Aether Linux ${org.aetherlinux.BuildConfig.VERSION_NAME}",
        )
    }

    override val uiPreferences: UiPreferences by lazy { SharedUiPreferences(appContext) }

    override val diagnostics: DiagnosticsCollector by lazy {
        DiagnosticsCollector(appContext, paths, storageInfo, instanceRepository, linuxManager, compatibilityChecker, crashLog, desktopManager, hostStats)
    }

    override val hostStats: HostStats by lazy { AndroidHostStats(appContext, storageInfo, paths.filesDir) }

    override val sessionManager: SessionManager by lazy {
        SessionManager(appContext, linuxManager, foregroundTracker, terminalSettings, applicationScope)
    }
}
