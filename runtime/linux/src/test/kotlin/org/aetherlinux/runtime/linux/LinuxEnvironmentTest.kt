package org.aetherlinux.runtime.linux

import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.api.ProcessEvent
import org.aetherlinux.runtime.api.ProcessResult
import org.aetherlinux.runtime.api.ProcessRunner
import org.aetherlinux.runtime.proot.GuestBindings
import org.aetherlinux.runtime.proot.ProotConfig
import org.aetherlinux.runtime.proot.ProotRuntime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Netzwerk-Standard (ADR-040): Server im Gast sind ohne ausdrückliche Freigabe nur lokal erreichbar. */
class LinuxEnvironmentTest {
    @get:Rule val tmp = TemporaryFolder()

    private object NoRunner : ProcessRunner {
        override suspend fun run(spec: LaunchSpec): ProcessResult = error("not used")
        override fun stream(spec: LaunchSpec): Flow<ProcessEvent> = emptyFlow()
    }

    private object Host : HostEnvironment {
        override fun nameservers() = listOf("192.0.2.53")
        override fun facts() = GuestBindings.HostFacts(cpuCount = 4, uptimeSeconds = 10, kernelRelease = "6.6.0")
    }

    private fun environment(lanServers: Boolean): LinuxEnvironment {
        val root = tmp.newFolder()
        val runtime = ProotRuntime(
            ProotConfig(File("/lib/libproot.so"), File("/lib/libproot-loader.so"), File(root, "tmp")),
        )
        return LinuxEnvironment(
            rootfs = File(root, "rootfs").apply { mkdirs() },
            stateDirectory = File(root, "state"),
            runtime = runtime,
            runner = NoRunner,
            host = Host,
            lanServers = lanServers,
        )
    }

    private fun LinuxEnvironment.loopbackFlags(loopbackOnly: Boolean = false) =
        launchSpec(GuestCommand(listOf("/usr/bin/true")), loopbackOnly = loopbackOnly).arguments.count { it == "--loopback-bind" }

    @Test
    fun serversAreLoopbackOnlyByDefault() {
        assertEquals(1, environment(lanServers = false).loopbackFlags())
    }

    @Test
    fun lanServersOnlyAfterExplicitOptIn() {
        assertEquals(0, environment(lanServers = true).loopbackFlags())
        // Die Desktop-Sitzung verlangt Loopback auch bei freigegebenen LAN-Servern.
        assertEquals(1, environment(lanServers = true).loopbackFlags(loopbackOnly = true))
    }
}
