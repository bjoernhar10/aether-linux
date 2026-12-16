package org.aetherlinux.runtime.proot

import java.io.File
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.api.LinuxRuntime
import org.aetherlinux.runtime.api.RuntimeAvailability

/**
 * PRoot-Backend. In Phase 1 ist PRoot noch nicht in der APK enthalten
 * (Build kommt in Phase 2); [availability] meldet das ehrlich.
 */
class ProotRuntime(private val config: ProotConfig) : LinuxRuntime {
    override val id: String = "proot"

    override suspend fun availability(): RuntimeAvailability = when {
        !config.prootExecutable.isFile ->
            RuntimeAvailability.Unavailable("PRoot ist noch nicht paketiert (${config.prootExecutable.name}) – folgt in Phase 2")
        !config.loaderExecutable.isFile ->
            RuntimeAvailability.Unavailable("PRoot-Loader fehlt (${config.loaderExecutable.name})")
        else -> RuntimeAvailability.Available
    }

    override fun prepare(rootfs: File, command: GuestCommand): LaunchSpec =
        ProotCommandBuilder.build(config, rootfs, command)

    companion object {
        /** Dateinamen in nativeLibraryDir (müssen mit `lib` beginnen und auf `.so` enden). */
        const val PROOT_LIBRARY = "libproot.so"
        const val LOADER_LIBRARY = "libproot-loader.so"
    }
}
