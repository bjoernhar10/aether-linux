package org.aetherlinux.ui.dashboard

import org.aetherlinux.instance.Instance
import org.aetherlinux.instance.InstanceState
import org.aetherlinux.linux.InstanceActivity
import org.aetherlinux.linux.InstanceStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActiveInstanceTest {
    private val installing = Instance("a", "A", "arch", 1, InstanceState.INSTALLING)
    private val ready = Instance("b", "B", "arch", 2, InstanceState.READY)
    private val running = Instance("c", "C", "arch", 3, InstanceState.READY)
    private val all = listOf(installing, ready, running)

    @Test
    fun preferenceWins() {
        assertEquals("a", resolveActiveInstance(all, emptyMap(), preferred = "a")?.id)
    }

    @Test
    fun runningBeforeReady() {
        val activity = mapOf("c" to InstanceActivity(status = InstanceStatus.RUNNING))
        assertEquals("c", resolveActiveInstance(all, activity, preferred = null)?.id)
        // Eine gelöschte bevorzugte Instanz fällt auf die laufende zurück.
        assertEquals("c", resolveActiveInstance(all, activity, preferred = "weg")?.id)
    }

    @Test
    fun readyBeforeInstalling() {
        assertEquals("b", resolveActiveInstance(all, emptyMap(), preferred = null)?.id)
        assertEquals("a", resolveActiveInstance(listOf(installing), emptyMap(), preferred = null)?.id)
        assertNull(resolveActiveInstance(emptyList(), emptyMap(), preferred = "a"))
    }
}
