package org.aetherlinux.runtime.process

import app.cash.turbine.test
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.aetherlinux.core.DispatcherProvider
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.api.ProcessEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Host-Tests mit /bin/sh – prüfen die Prozesslogik, nicht Android. */
class JvmProcessRunnerTest {
    private val dispatchers = object : DispatcherProvider {
        override val io: CoroutineDispatcher = Dispatchers.IO
        override val default: CoroutineDispatcher = Dispatchers.Default
    }
    private val supervisor = ProcessSupervisor()
    private val runner = JvmProcessRunner(dispatchers, supervisor, killGraceMillis = 200)
    private val sh = File("/bin/sh")

    @Test
    fun capturesStdoutStderrAndExitCode() = runBlocking {
        val result = runner.run(LaunchSpec(sh, listOf("-c", "echo out; echo err >&2; exit 3")))
        assertEquals(3, result.exitCode)
        assertEquals(listOf("out"), result.stdout)
        assertEquals(listOf("err"), result.stderr)
        assertFalse(result.timedOut)
        assertFalse(result.succeeded)
    }

    @Test
    fun passesEnvironmentWithoutInheriting() = runBlocking {
        val result = runner.run(
            LaunchSpec(
                sh,
                listOf("-c", "echo \"\$AETHER_X|\${HOME:-unset}\""),
                environment = mapOf("AETHER_X" to "42"),
                inheritEnvironment = false,
            ),
        )
        assertEquals(listOf("42|unset"), result.stdout)
        assertTrue(result.succeeded)
    }

    @Test
    fun killsProcessOnTimeout() = runBlocking {
        val result = runner.run(LaunchSpec(sh, listOf("-c", "exec sleep 30"), timeout = 300.milliseconds))
        assertTrue(result.timedOut)
        assertNull(result.exitCode)
        assertTrue(result.durationMillis < 5_000)
        assertTrue("supervisor must be empty", supervisor.processes.value.isEmpty())
    }

    @Test
    fun doesNotHangWhenGrandchildKeepsPipesOpen() = runBlocking {
        val result = runner.run(LaunchSpec(sh, listOf("-c", "sleep 30 & echo started"), timeout = 300.milliseconds))
        assertEquals(listOf("started"), result.stdout)
        assertTrue(result.durationMillis < 10_000)
    }

    @Test
    fun reportsLaunchErrorForMissingBinary() = runBlocking {
        val result = runner.run(LaunchSpec(File("/nonexistent/aether-binary")))
        assertNotNull(result.launchError)
        assertNull(result.exitCode)
    }

    @Test
    fun drainsLargeOutputWithoutDeadlock() = runBlocking {
        val result = runner.run(
            LaunchSpec(sh, listOf("-c", "i=0; while [ \$i -lt 20000 ]; do echo line\$i; echo e\$i >&2; i=\$((i+1)); done")),
        )
        assertTrue(result.succeeded)
        assertEquals(10_000, result.stdout.size) // Obergrenze maxCapturedLines
    }

    @Test
    fun streamsEventsInOrder() = runBlocking {
        runner.stream(LaunchSpec(sh, listOf("-c", "echo a; echo b"))).test {
            assertEquals(ProcessEvent.Started, awaitItem())
            assertEquals(ProcessEvent.Stdout("a"), awaitItem())
            assertEquals(ProcessEvent.Stdout("b"), awaitItem())
            val finished = awaitItem() as ProcessEvent.Finished
            assertEquals(0, finished.result.exitCode)
            awaitComplete()
        }
    }
}
