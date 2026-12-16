package org.aetherlinux.runtime.process

import java.io.File

/**
 * Liest die Prozesshierarchie aus `/proc` (nur Prozesse der eigenen UID sind
 * für Apps sichtbar – genau die, die uns interessieren). Dient zum Zählen
 * der Gast-Prozesse einer Sitzung, denn Android beendet bei mehr als 32
 * Kindprozessen aller Apps zusammen ältere Prozesse (Phantom Process Killer).
 */
class ProcessTree(private val procRoot: File = File("/proc")) {

    data class Entry(val pid: Int, val parentPid: Int, val name: String)

    fun snapshot(): List<Entry> =
        procRoot.listFiles { f -> f.isDirectory && f.name.all(Char::isDigit) }.orEmpty().mapNotNull { dir ->
            runCatching { parseStat(File(dir, "stat").readText()) }.getOrNull()
        }

    /** Alle Nachfahren von [pid] (ohne [pid] selbst). */
    fun descendantsOf(pid: Int, entries: List<Entry> = snapshot()): List<Entry> {
        val children = entries.groupBy { it.parentPid }
        val result = ArrayList<Entry>()
        val queue = ArrayDeque(listOf(pid))
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (child in children[current].orEmpty()) {
                if (result.none { it.pid == child.pid }) {
                    result += child
                    queue += child.pid
                }
            }
        }
        return result
    }

    companion object {
        /** `pid (comm) state ppid ...` – comm darf Leerzeichen und Klammern enthalten. */
        fun parseStat(stat: String): Entry {
            val open = stat.indexOf('(')
            val close = stat.lastIndexOf(')')
            require(open > 0 && close > open) { "malformed stat" }
            val pid = stat.substring(0, open).trim().toInt()
            val rest = stat.substring(close + 1).trim().split(' ')
            return Entry(pid, rest[1].toInt(), stat.substring(open + 1, close))
        }
    }
}
