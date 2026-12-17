package org.aetherlinux.runtime.proot

import java.io.File
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.api.LinuxRuntime
import org.aetherlinux.runtime.api.RuntimeAvailability

/** PRoot-Backend (ADR-003, ADR-017). */
class ProotRuntime(private val config: ProotConfig) : LinuxRuntime {
    override val id: String = "proot"

    override suspend fun availability(): RuntimeAvailability = when {
        !config.prootExecutable.isFile ->
            RuntimeAvailability.Unavailable("PRoot fehlt in der APK (${config.prootExecutable.name})")
        !config.loaderExecutable.isFile ->
            RuntimeAvailability.Unavailable("PRoot-Loader fehlt (${config.loaderExecutable.name})")
        !config.prootExecutable.canExecute() ->
            RuntimeAvailability.Unavailable("${config.prootExecutable.name} ist nicht ausführbar")
        else -> RuntimeAvailability.Available
    }

    override fun prepare(rootfs: File, command: GuestCommand): LaunchSpec =
        ProotCommandBuilder.build(config, rootfs, command)

    /** Dieselbe Runtime mit anderen Bind-Mounts (pro Instanz). */
    fun withBindings(bindings: List<Binding>): ProotRuntime = ProotRuntime(config.copy(bindings = bindings))

    /** Dieselbe Runtime mit erzwungener Loopback-Bindung aller Netzwerk-Server (Desktop-Sitzung). */
    fun withLoopbackBind(enabled: Boolean): ProotRuntime = ProotRuntime(config.copy(loopbackBind = enabled))

    companion object {
        /** Dateinamen in nativeLibraryDir (müssen mit `lib` beginnen und auf `.so` enden). */
        const val PROOT_LIBRARY = "libproot.so"
        const val LOADER_LIBRARY = "libproot-loader.so"
    }
}
