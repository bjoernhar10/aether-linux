package org.aetherlinux.runtime.process

import java.io.File

/**
 * Findet, misst und beendet die Prozesse einer Linux-Instanz (ADR-034).
 *
 * Ein Prozess gehört zur Instanz, wenn
 *  1. er ein PRoot-Prozess mit `--rootfs=<RootFS der Instanz>` ist,
 *  2. er Nachfahre eines solchen PRoot-Prozesses ist, oder
 *  3. sein Arbeitsverzeichnis oder eine eingeblendete Datei (`/proc/<pid>/maps`)
 *     im RootFS liegt – das erfasst Daemons, die sich per Doppel-`fork`
 *     von ihrem Elternprozess gelöst haben und nun unter `init` hängen.
 *
 * Jeder Prozess bekommt eine [Role] (ADR-046): Desktop-Sitzung (Tracer mit eingeblendetem
 * Display-Verzeichnis oder Umgebungsvariable `AETHER_DISPLAY_DIR`), übrige Sitzung (Terminal,
 * Autostart) oder verwaist (nur über Fall 3 gefunden, ohne Desktop-Kennung).
 *
 * Android zeigt Apps in `/proc` nur Prozesse der eigenen UID (`hidepid`),
 * es werden also nie fremde Prozesse berührt. Vor jedem Signal wird die
 * Startzeit erneut verglichen, damit eine inzwischen wiederverwendete PID
 * nicht getroffen wird.
 */
class InstanceProcesses(
    private val procRoot: File = File("/proc"),
    private val selfPid: Int = -1,
    /** Sendet ein Signal (App: `android.os.Process.sendSignal`). */
    private val signal: (pid: Int, signal: Int) -> Unit,
    private val sleep: (Long) -> Unit = Thread::sleep,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class Role(val title: String) {
        DESKTOP("Desktop"),
        SESSION("Terminal/Autostart"),
        ORPHAN("verwaist"),
    }

    data class GuestProcess(
        val pid: Int,
        val parentPid: Int,
        val name: String,
        /** Startzeit in Clock-Ticks seit Boot (Feld 22 von `stat`), gegen PID-Wiederverwendung. */
        val startTime: Long,
        /** Kommandozeile (gekürzt). */
        val command: String,
        /** Ist das ein PRoot-Tracer (kein Gastprogramm)? */
        val isTracer: Boolean,
        /** Proportionaler Speicher (PSS) in Byte, oder RSS, falls PSS nicht lesbar ist. */
        val memoryBytes: Long,
        val memoryIsPss: Boolean,
        /** Verbrauchte CPU-Zeit (utime + stime, Felder 14/15 von `stat`) in Clock-Ticks. */
        val cpuTicks: Long = 0,
        val role: Role = Role.SESSION,
    )

    data class Usage(val processes: List<GuestProcess>) {
        val count: Int get() = processes.count { !it.isTracer }
        val memoryBytes: Long get() = processes.sumOf { it.memoryBytes }
        val cpuTicks: Long get() = processes.sumOf { it.cpuTicks }
        val isRunning: Boolean get() = processes.isNotEmpty()
    }

    /** Ergebnis von [terminate]. */
    data class TerminationResult(val terminated: Int, val killed: Int, val remaining: List<GuestProcess>) {
        val success: Boolean get() = remaining.isEmpty()
    }

    fun scan(rootfs: File, withMemory: Boolean = true): Usage {
        val root = rootfs.absoluteFile.normalize().path.trimEnd('/')
        val raw = procRoot.listFiles { f -> f.isDirectory && f.name.all(Char::isDigit) }.orEmpty()
            .mapNotNull { readEntry(it) }
            .filter { it.pid != selfPid }
        val byParent = raw.groupBy { it.parentPid }
        val members = LinkedHashMap<Int, Raw>()
        val roles = HashMap<Int, Role>()
        val queue = ArrayDeque<Pair<Raw, Role>>()
        raw.filter { isTracerFor(it.cmdline, root) }
            .forEach { queue += it to if (it.cmdline.any(::isDisplayBinding)) Role.DESKTOP else Role.SESSION }
        // Tracer und ihre Nachfahren zuerst: was danach nur über Dateien gefunden wird, ist verwaist.
        fun drain() {
            while (queue.isNotEmpty()) {
                val (p, role) = queue.removeFirst()
                if (members.put(p.pid, p) != null) continue
                roles[p.pid] = role
                byParent[p.pid].orEmpty().forEach { if (it.pid !in members) queue += it to role }
            }
        }
        drain()
        raw.filter { it.pid !in members && belongsByFiles(it.pid, root) }
            .forEach { queue += it to if (hasDisplayEnvironment(it.pid)) Role.DESKTOP else Role.ORPHAN }
        drain()
        return Usage(
            members.values.sortedBy { it.pid }.map { r ->
                val (mem, pss) = if (withMemory) memoryOf(r.pid) else 0L to false
                GuestProcess(
                    pid = r.pid,
                    parentPid = r.parentPid,
                    name = r.name,
                    startTime = r.startTime,
                    command = r.cmdline.joinToString(" ").take(MAX_COMMAND),
                    isTracer = isTracer(r.cmdline),
                    memoryBytes = mem,
                    memoryIsPss = pss,
                    cpuTicks = r.cpuTicks,
                    role = roles.getValue(r.pid),
                )
            },
        )
    }

    /**
     * Kontrolliertes Beenden: zuerst SIGTERM an alle Gastprogramme (die
     * Tracer leiten es weiter), bis zu [graceMillis] warten, danach SIGKILL
     * an alles Verbliebene inklusive der PRoot-Tracer. Zuletzt wird noch
     * einmal geprüft.
     */
    fun terminate(
        rootfs: File,
        graceMillis: Long = 5_000,
        killWaitMillis: Long = 2_000,
        /** Nur diese Prozesse (z. B. Reste der Desktop-Sitzung); Standard: alle. */
        which: (GuestProcess) -> Boolean = { true },
    ): TerminationResult {
        val initial = scan(rootfs, withMemory = false).processes.filter(which)
        if (initial.isEmpty()) return TerminationResult(0, 0, emptyList())
        initial.filterNot { it.isTracer }.forEach { send(it, SIGTERM) }
        // Ohne Gastprogramme (nur Tracer übrig) die Tracer direkt beenden.
        if (initial.all { it.isTracer }) initial.forEach { send(it, SIGTERM) }
        var remaining = waitUntilGone(rootfs, initial, graceMillis, which)
        var killed = 0
        if (remaining.isNotEmpty()) {
            // Gastprogramme zuerst, Tracer zuletzt
            remaining.sortedBy { it.isTracer }.forEach { if (send(it, SIGKILL)) killed++ }
            remaining = waitUntilGone(rootfs, initial, killWaitMillis, which)
        }
        return TerminationResult(terminated = initial.size - remaining.size, killed = killed, remaining = remaining)
    }

    /**
     * Wartet, bis weder ein Scan noch die Ausgangsliste lebende Prozesse
     * zeigt. Die Ausgangsliste zählt mit, weil ein Prozess, dessen Eltern
     * beendet wurden, sonst aus der Nachfahren-Kette fallen könnte.
     */
    private fun waitUntilGone(
        rootfs: File,
        initial: List<GuestProcess>,
        timeoutMillis: Long,
        which: (GuestProcess) -> Boolean,
    ): List<GuestProcess> {
        val deadline = clock() + timeoutMillis
        while (true) {
            val scanned = scan(rootfs, withMemory = false).processes.filter(which)
            val stillAlive = initial.filter { p -> scanned.none { it.pid == p.pid } && isSameProcess(p) }
            val left = (scanned + stillAlive).filterNot { isZombie(it.pid) }
            if (left.isEmpty() || clock() >= deadline) return left
            sleep(POLL_MILLIS)
        }
    }

    /** Sendet nur, wenn die PID noch denselben Prozess bezeichnet. */
    private fun send(p: GuestProcess, sig: Int): Boolean {
        val current = readEntry(File(procRoot, p.pid.toString())) ?: return false
        if (current.startTime != p.startTime) return false
        return runCatching { signal(p.pid, sig) }.isSuccess
    }

    private fun isSameProcess(p: GuestProcess): Boolean =
        readEntry(File(procRoot, p.pid.toString()))?.startTime == p.startTime

    private fun isZombie(pid: Int): Boolean =
        runCatching { File(procRoot, "$pid/stat").readText().substringAfterLast(')').trim().startsWith("Z") }.getOrDefault(true)

    private class Raw(val pid: Int, val parentPid: Int, val name: String, val startTime: Long, val cmdline: List<String>, val cpuTicks: Long)

    private fun readEntry(dir: File): Raw? = runCatching {
        val stat = File(dir, "stat").readText()
        val open = stat.indexOf('(')
        val close = stat.lastIndexOf(')')
        val pid = stat.substring(0, open).trim().toInt()
        val fields = stat.substring(close + 1).trim().split(' ')
        // fields[0] = state (Feld 3), fields[11]/[12] = utime/stime (14/15), fields[19] = starttime (Feld 22)
        val cmd = runCatching { File(dir, "cmdline").readBytes() }.getOrDefault(ByteArray(0))
            .toString(Charsets.UTF_8).split('\u0000').filter { it.isNotEmpty() }
        Raw(pid, fields[1].toInt(), stat.substring(open + 1, close), fields[19].toLong(), cmd, fields[11].toLong() + fields[12].toLong())
    }.getOrNull()

    private fun isTracer(cmdline: List<String>): Boolean =
        cmdline.firstOrNull()?.substringAfterLast('/')?.let { it == "proot" || it.startsWith("libproot") } == true &&
            cmdline.any { it.startsWith("--rootfs=") || it == "-r" || it == "--rootfs" }

    private fun isTracerFor(cmdline: List<String>, root: String): Boolean {
        if (!isTracer(cmdline)) return false
        cmdline.forEachIndexed { i, arg ->
            val value = when {
                arg.startsWith("--rootfs=") -> arg.removePrefix("--rootfs=")
                arg == "-r" || arg == "--rootfs" -> cmdline.getOrNull(i + 1)
                else -> null
            }
            if (value != null && File(value).absoluteFile.normalize().path.trimEnd('/') == root) return true
        }
        return false
    }

    /** Bind-Mount des Display-Verzeichnisses der Desktop-Sitzung (`--bind=<host>:/run/aether-display`). */
    private fun isDisplayBinding(arg: String): Boolean = arg.startsWith("--bind=") && arg.endsWith(":$DISPLAY_DIR")

    private fun hasDisplayEnvironment(pid: Int): Boolean = runCatching {
        File(procRoot, "$pid/environ").readBytes().toString(Charsets.UTF_8).split('\u0000').any { it.startsWith("AETHER_DISPLAY_DIR=") }
    }.getOrDefault(false)

    private fun belongsByFiles(pid: Int, root: String): Boolean {
        val prefix = "$root/"
        val cwd = runCatching { File(procRoot, "$pid/cwd").toPath().toRealPath().toString() }.getOrNull()
        if (cwd != null && (cwd == root || cwd.startsWith(prefix))) return true
        return runCatching {
            File(procRoot, "$pid/maps").useLines { lines ->
                lines.any { line ->
                    val i = line.indexOf('/')
                    i >= 0 && line.startsWith(prefix, i)
                }
            }
        }.getOrDefault(false)
    }

    /** PSS aus `smaps_rollup` (Kernel ≥ 4.14), sonst `VmRSS` aus `status`. */
    private fun memoryOf(pid: Int): Pair<Long, Boolean> {
        runCatching {
            File(procRoot, "$pid/smaps_rollup").useLines { lines ->
                lines.firstOrNull { it.startsWith("Pss:") }?.let { parseKb(it) }
            }
        }.getOrNull()?.let { return it * 1024 to true }
        val rss = runCatching {
            File(procRoot, "$pid/status").useLines { lines -> lines.firstOrNull { it.startsWith("VmRSS:") }?.let { parseKb(it) } }
        }.getOrNull()
        return (rss ?: 0L) * 1024 to false
    }

    private fun parseKb(line: String): Long? = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull()

    companion object {
        const val SIGTERM = 15
        const val SIGKILL = 9

        /**
         * CPU-Last zwischen zwei Messungen in Prozent eines Kerns (kann auf
         * Mehrkerngeräten über 100 liegen). Null, wenn nicht berechenbar.
         * shortcut: Prozesse, die zwischen den Messungen enden, fehlen in der
         * Summe (Wert eher zu niedrig); genügt für eine Übersicht.
         */
        fun cpuPercent(prevTicks: Long, prevMillis: Long, ticks: Long, millis: Long, ticksPerSecond: Long): Int? {
            val dt = millis - prevMillis
            if (dt <= 0 || ticksPerSecond <= 0 || ticks < prevTicks) return null
            return ((ticks - prevTicks) * 100_000L / (ticksPerSecond * dt)).toInt()
        }

        private const val POLL_MILLIS = 100L
        private const val DISPLAY_DIR = "/run/aether-display"
        private const val MAX_COMMAND = 200
    }
}
