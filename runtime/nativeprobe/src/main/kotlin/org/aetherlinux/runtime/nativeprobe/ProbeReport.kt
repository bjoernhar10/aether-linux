package org.aetherlinux.runtime.nativeprobe

/** Ein Messwert von aether-probe: `key=value [detail]`. */
data class ProbeValue(val value: String, val detail: String)

/** Ausgewertete Ausgabe von aether-probe (Format: tools/probe/README.md). */
class ProbeReport(val values: Map<String, ProbeValue>, val version: String?) {

    operator fun get(key: String): ProbeValue? = values[key]

    fun valueOf(key: String): String? = values[key]?.value

    fun isOk(key: String): Boolean = values[key]?.value == "ok"

    /** Syscalls, die der seccomp-Filter der App mit SIGSYS abfängt. */
    val seccompBlockedSyscalls: List<String>
        get() = values.filter { (k, v) -> k.startsWith("syscall_") && v.value == "blocked" }
            .keys.map { it.removePrefix("syscall_") }.sorted()

    val pageSize: Long? get() = valueOf("page_size")?.toLongOrNull()

    companion object {
        fun parse(lines: List<String>): ProbeReport {
            val values = LinkedHashMap<String, ProbeValue>()
            var version: String? = null
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                if (line.startsWith("#")) {
                    val v = line.removePrefix("#").trim()
                    if (v.startsWith("aether-probe")) version = v.removePrefix("aether-probe").trim()
                    continue
                }
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val key = line.substring(0, eq)
                val rest = line.substring(eq + 1)
                val space = rest.indexOf(' ')
                values[key] = if (space < 0) ProbeValue(rest, "") else ProbeValue(rest.substring(0, space), rest.substring(space + 1))
            }
            return ProbeReport(values, version)
        }
    }
}
