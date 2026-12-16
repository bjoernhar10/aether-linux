package org.aetherlinux.di

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.aetherlinux.compat.AndroidDeviceFactsCollector
import org.aetherlinux.compat.CompatibilityChecker
import org.aetherlinux.core.DefaultDispatcherProvider
import org.aetherlinux.core.DispatcherProvider
import org.aetherlinux.instance.FileInstanceRepository
import org.aetherlinux.instance.InstanceRepository
import org.aetherlinux.runtime.api.LinuxRuntime
import org.aetherlinux.runtime.api.ProcessRunner
import org.aetherlinux.runtime.nativeprobe.NativeProbeRunner
import org.aetherlinux.runtime.nativeprobe.ProbeExecutor
import org.aetherlinux.runtime.process.JvmProcessRunner
import org.aetherlinux.runtime.process.ProcessSupervisor
import org.aetherlinux.runtime.proot.ProotConfig
import org.aetherlinux.runtime.proot.ProotRuntime
import org.aetherlinux.storage.AppPaths
import org.aetherlinux.storage.StatFsStorageInfo
import org.aetherlinux.storage.StorageInfo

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
    val linuxRuntime: LinuxRuntime
}

class DefaultAppContainer(context: Context) : AppContainer {
    private val appContext = context.applicationContext

    override val dispatchers: DispatcherProvider = DefaultDispatcherProvider
    override val applicationScope = CoroutineScope(SupervisorJob() + dispatchers.default)
    override val paths: AppPaths = AppPaths.from(appContext)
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

    override val linuxRuntime: LinuxRuntime by lazy {
        ProotRuntime(
            ProotConfig(
                prootExecutable = paths.nativeExecutable(ProotRuntime.PROOT_LIBRARY),
                loaderExecutable = paths.nativeExecutable(ProotRuntime.LOADER_LIBRARY),
                tmpDirectory = paths.prootTmpDir,
            ),
        )
    }
}
