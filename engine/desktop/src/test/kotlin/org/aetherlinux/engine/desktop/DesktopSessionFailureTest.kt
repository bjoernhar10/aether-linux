package org.aetherlinux.engine.desktop

import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.api.ProcessEvent
import org.aetherlinux.runtime.api.ProcessResult
import org.aetherlinux.runtime.api.ProcessRunner
import org.aetherlinux.runtime.linux.HostEnvironment
import org.aetherlinux.runtime.linux.LinuxEnvironment
import org.aetherlinux.runtime.proot.GuestBindings
import org.aetherlinux.runtime.proot.ProotConfig
import org.aetherlinux.runtime.proot.ProotRuntime
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Ein Start, der vor dem Prozessstart scheitert, darf die App nicht beenden (ungefangene Ausnahme im Scope). */
class DesktopSessionFailureTest {
    @get:Rule val tmp = TemporaryFolder()

    private object NoRunner : ProcessRunner {
        override suspend fun run(spec: LaunchSpec): ProcessResult = error("not used")
        override fun stream(spec: LaunchSpec): Flow<ProcessEvent> = emptyFlow()
    }

    private object Host : HostEnvironment {
        override fun nameservers() = listOf("192.0.2.53")
        override fun facts() = GuestBindings.HostFacts(cpuCount = 4, uptimeSeconds = 10, kernelRelease = "6.6.0")
    }

    @Test
    fun lockedInstanceFailsInsteadOfCrashing() = runBlocking {
        val root = tmp.newFolder()
        val env = LinuxEnvironment(
            rootfs = File(root, "rootfs").apply { mkdirs() },
            stateDirectory = File(root, "state"),
            runtime = ProotRuntime(ProotConfig(File("/lib/libproot.so"), File("/lib/libproot-loader.so"), File(root, "tmp"))),
            runner = NoRunner,
            host = Host,
            launchGuard = { throw IllegalStateException("Instanz wird gesichert") },
        )
        val uncaught = AtomicReference<Throwable?>()
        val scope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, e -> uncaught.set(e) })
        val session = DesktopSession(env, File(root, "d"), GuestUser.ROOT, scope)
        session.start(DisplayMode(800, 600, 1f))
        val state = withTimeout(5_000) { session.state.first { it is DesktopState.Failed } }
        assertTrue(state.toString(), "gesichert" in (state as DesktopState.Failed).reason)
        assertNull(uncaught.get())
    }
}
