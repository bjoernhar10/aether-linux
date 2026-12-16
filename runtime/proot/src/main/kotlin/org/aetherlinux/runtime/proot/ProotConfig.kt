package org.aetherlinux.runtime.proot

import java.io.File

/** Ein Bind-Mount: Host-Pfad wird im Gast unter [guestPath] sichtbar. */
data class Binding(val hostPath: String, val guestPath: String = hostPath) {
    init {
        require(hostPath.startsWith("/")) { "host path must be absolute: $hostPath" }
        require(guestPath.startsWith("/")) { "guest path must be absolute: $guestPath" }
        // PRoot trennt Host- und Gastpfad mit ':' – Doppelpunkte im Pfad wären mehrdeutig.
        require(':' !in hostPath && ':' !in guestPath) { "':' is not allowed in bind paths" }
    }

    fun toArgument(): String = if (hostPath == guestPath) hostPath else "$hostPath:$guestPath"
}

/**
 * Konfiguration eines PRoot-Aufrufs.
 *
 * [prootExecutable] und [loaderExecutable] müssen in `nativeLibraryDir`
 * liegen (W^X, docs/FEASIBILITY.md §3) – der Loader wird von PRoot per
 * `execve()` gestartet und blendet die Gast-Binaries per `mmap` ein.
 */
data class ProotConfig(
    val prootExecutable: File,
    val loaderExecutable: File,
    val tmpDirectory: File,
    val bindings: List<Binding> = DEFAULT_BINDINGS,
    /** `-0`: Gast sieht UID/GID 0 (nötig für pacman). */
    val fakeRoot: Boolean = true,
    /** `--link2symlink`: Hardlinks sind in App-Daten nicht erlaubt. */
    val linkToSymlink: Boolean = true,
    /** `--sysvipc`: SysV-IPC emulieren (vom App-seccomp-Filter evtl. blockiert). */
    val emulateSysVIpc: Boolean = true,
    /** `--kill-on-exit`: alle Gast-Prozesse enden mit dem Sitzungsleiter. */
    val killOnExit: Boolean = true,
) {
    init {
        require(prootExecutable.isAbsolute && loaderExecutable.isAbsolute && tmpDirectory.isAbsolute) {
            "all PRoot paths must be absolute"
        }
    }

    companion object {
        val DEFAULT_BINDINGS = listOf(Binding("/dev"), Binding("/proc"), Binding("/sys"))
    }
}
