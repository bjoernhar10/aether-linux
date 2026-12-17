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
 * Konfiguration eines PRoot-Aufrufs (Optionen des Termux-PRoot-Forks).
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
    /** `--link2symlink`: Hardlinks sind in App-Daten nicht erlaubt (SELinux). */
    val linkToSymlink: Boolean = true,
    /** `--sysvipc`: SysV-IPC emulieren (vom App-seccomp-Filter blockiert). */
    val emulateSysVIpc: Boolean = true,
    /** `--kill-on-exit`: alle Gast-Prozesse enden mit PRoot. */
    val killOnExit: Boolean = true,
    /** `-L`: korrekte lstat-Größe für Symlinks (link2symlink-Artefakte). */
    val fixSymlinkSize: Boolean = true,
    /** `-p`: Bindungen an Ports < 1024 auf höhere Ports umlenken (Apps dürfen das nicht). */
    val remapPrivilegedPorts: Boolean = true,
    /**
     * `--loopback-bind` (eigene PRoot-Erweiterung, ADR-030): jedes IPv4/IPv6-bind()
     * auf 127.0.0.1/::1 zwingen – Server dieser Sitzung sind nie aus dem Netz erreichbar.
     */
    val loopbackBind: Boolean = false,
    /** `--ashmem-memfd`: memfd_create über ashmem nachbilden (nur Android; Kernel ohne memfd). */
    val emulateMemfdViaAshmem: Boolean = false,
    /** Nur für Host-Tests: fremde Architektur über qemu-user ausführen (`-q`). */
    val qemuExecutable: File? = null,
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
