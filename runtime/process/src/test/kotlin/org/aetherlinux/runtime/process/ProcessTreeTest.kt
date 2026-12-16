package org.aetherlinux.runtime.process

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessTreeTest {
    @Test
    fun parsesCommWithSpacesAndParens() {
        val e = ProcessTree.parseStat("1234 (my (odd) name) S 42 1234 1234 0 -1 4194560")
        assertEquals(ProcessTree.Entry(1234, 42, "my (odd) name"), e)
    }

    @Test
    fun findsTransitiveDescendants() {
        val entries = listOf(
            ProcessTree.Entry(1, 0, "init"), ProcessTree.Entry(10, 1, "proot"),
            ProcessTree.Entry(11, 10, "bash"), ProcessTree.Entry(12, 11, "sleep"), ProcessTree.Entry(20, 1, "other"),
        )
        assertEquals(listOf(11, 12), ProcessTree().descendantsOf(10, entries).map { it.pid })
    }

    @Test
    fun readsRealProcFs() {
        // sh startet ein Kind (sleep); beide müssen als Nachfahren erscheinen.
        val p = ProcessBuilder("sh", "-c", "sleep 5 & sleep 5; wait").start()
        try {
            Thread.sleep(300)
            val tree = ProcessTree()
            val shPid = p.pid().toInt() // nur im JVM-Test; App-Code nutzt kein Process.pid() (minSdk 29)
            assertTrue(tree.descendantsOf(shPid).count { it.name == "sleep" } >= 2)
        } finally {
            p.destroyForcibly()
            p.waitFor(5, TimeUnit.SECONDS)
        }
    }
}
