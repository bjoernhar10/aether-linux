package org.aetherlinux.runtime.proot

import java.io.File

/**
 * Virtuelle Dateisystem-Zuordnungen für den Gast (ADR-022), soweit Android
 * sie erlaubt. PRoot kann nichts einhängen; es kann nur Host-Pfade unter
 * anderen Gast-Pfaden sichtbar machen (`--bind`).
 *
 * - `/dev`, `/proc`, `/sys` werden vom Host durchgereicht (was die App selbst
 *   lesen darf, darf auch der Gast lesen – nicht mehr).
 * - `/dev/shm` → beschreibbares Verzeichnis der Instanz (Android hat kein shm).
 * - `/dev/fd`, `/dev/std*` → `/proc/self/fd/...` (fehlen unter Android).
 * - `/sys/fs/selinux` → leeres Verzeichnis, damit Gast-Programme nicht
 *   versuchen, SELinux-Kontexte zu setzen.
 * - Einige `/proc`-Dateien sind für Apps per SELinux unlesbar
 *   (z. B. `/proc/stat` seit Android 8). Nur *wenn* sie unlesbar sind, wird
 *   eine Ersatzdatei mit statischen, als solche gekennzeichneten Werten
 *   gebunden, damit Werkzeuge wie `top` oder `ps` nicht abbrechen. Diese
 *   Werte sind keine Messwerte.
 */
class GuestBindings(
    private val stateDirectory: File,
    private val isReadable: (String) -> Boolean = { File(it).canRead() && runCatching { File(it).inputStream().use { s -> s.read() } }.isSuccess },
) {
    data class HostFacts(val cpuCount: Int, val uptimeSeconds: Long, val kernelRelease: String)

    fun prepare(facts: HostFacts): List<Binding> {
        val shm = File(stateDirectory, "shm").apply { mkdirs() }
        val empty = File(stateDirectory, "empty").apply { mkdirs() }
        val proc = File(stateDirectory, "proc").apply { mkdirs() }
        val bindings = mutableListOf(
            Binding("/dev"),
            Binding("/proc"),
            Binding("/sys"),
            Binding(shm.absolutePath, "/dev/shm"),
            Binding("/proc/self/fd", "/dev/fd"),
            Binding("/proc/self/fd/0", "/dev/stdin"),
            Binding("/proc/self/fd/1", "/dev/stdout"),
            Binding("/proc/self/fd/2", "/dev/stderr"),
            Binding(empty.absolutePath, "/sys/fs/selinux"),
        )
        for ((guestPath, content) in fallbackContents(facts)) {
            if (isReadable(guestPath)) continue
            val file = File(proc, guestPath.removePrefix("/proc/").replace('/', '_'))
            file.writeText(content)
            bindings += Binding(file.absolutePath, guestPath)
        }
        return bindings
    }

    internal fun fallbackContents(facts: HostFacts): Map<String, String> {
        val cpus = facts.cpuCount.coerceIn(1, 64)
        val stat = buildString {
            append("cpu  0 0 0 0 0 0 0 0 0 0\n")
            repeat(cpus) { append("cpu$it 0 0 0 0 0 0 0 0 0 0\n") }
            append("intr 0\nctxt 0\nbtime ${System.currentTimeMillis() / 1000 - facts.uptimeSeconds}\n")
            append("processes 1\nprocs_running 1\nprocs_blocked 0\nsoftirq 0 0 0 0 0 0 0 0 0 0 0\n")
        }
        return mapOf(
            "/proc/loadavg" to "0.00 0.00 0.00 1/1 1\n",
            "/proc/stat" to stat,
            "/proc/uptime" to "${facts.uptimeSeconds}.00 0.00\n",
            "/proc/version" to "Linux version ${facts.kernelRelease} (Aether Linux: Ersatzdatei, Android verweigert den Zugriff) #1 SMP\n",
            "/proc/vmstat" to "nr_free_pages 0\npgpgin 0\npgpgout 0\npswpin 0\npswpout 0\n",
            "/proc/sys/kernel/cap_last_cap" to "40\n",
            "/proc/sys/fs/inotify/max_user_watches" to "8192\n",
        )
    }
}
