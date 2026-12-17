package org.aetherlinux.runtime.linux

import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import org.aetherlinux.rootfs.ArchConfigurator
import org.aetherlinux.rootfs.GuestFiles
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.api.ProcessEvent
import org.aetherlinux.runtime.api.ProcessResult
import org.aetherlinux.runtime.api.ProcessRunner
import org.aetherlinux.runtime.proot.Binding
import org.aetherlinux.runtime.proot.GuestBindings
import org.aetherlinux.runtime.proot.ProotRuntime

/** Liefert Werte des Host-Systems, die vor jedem Sitzungsstart aktuell sein sollen. */
interface HostEnvironment {
    /** DNS-Server des aktiven Netzwerks (Android: LinkProperties). */
    fun nameservers(): List<String>
    fun facts(): GuestBindings.HostFacts
}

/**
 * Eine installierte Linux-Instanz, bereit zur Ausführung von Gast-Befehlen.
 * Jeder Start schreibt `/etc/resolv.conf` neu, aktualisiert die Hilfsprogramme
 * der App im Gast und bereitet die Bind-Mounts vor.
 */
class LinuxEnvironment(
    val rootfs: File,
    val stateDirectory: File,
    private val runtime: ProotRuntime,
    private val runner: ProcessRunner,
    private val host: HostEnvironment,
    private val configurator: ArchConfigurator = ArchConfigurator(),
    /** Zusätzliche Bindungen (nur Host-Tests: z. B. CA-Bündel eines Test-Proxys). */
    private val extraBindings: List<Binding> = emptyList(),
    /** Zusätzliche Gast-Umgebung jedes Prozesses (Instanzkonfiguration; in Host-Tests z. B. https_proxy). */
    private val extraEnvironment: Map<String, String> = emptyMap(),
    /** Hostname der Instanz für `/etc/hostname` und `/etc/hosts` (`null` = unverändert lassen). */
    private val hostname: String? = null,
    /** Eigene DNS-Server der Instanz; leer = Server des aktiven Android-Netzwerks. */
    private val nameserverOverride: List<String> = emptyList(),
    /** Wird vor jedem Prozessstart aufgerufen; wirft, wenn die Instanz gesperrt ist (Sicherung/Wiederherstellung). */
    private val launchGuard: () -> Unit = {},
    /**
     * `false` (Standard): Jeder Prozessbaum läuft mit `--loopback-bind`, Server im
     * Gast sind nur über 127.0.0.1/::1 erreichbar, nie aus dem lokalen Netz.
     * `true` nur nach ausdrücklicher Freigabe in der Instanzkonfiguration.
     */
    private val lanServers: Boolean = false,
) {
    val files: GuestFiles get() = GuestFiles(rootfs)

    /**
     * Bereitet eine Sitzung vor und liefert den Host-Prozess für [command].
     * [sessionBindings]: zusätzliche Bind-Mounts nur für diesen Prozess
     * (z. B. das Display-Verzeichnis der Desktop-Sitzung). [loopbackOnly]:
     * alle Netzwerk-Server dieses Prozessbaums nur an Loopback binden – auch
     * wenn die Instanz Server im lokalen Netz erlaubt ([lanServers]).
     */
    fun launchSpec(
        command: GuestCommand,
        timeout: Duration = DEFAULT_TIMEOUT,
        sessionBindings: List<Binding> = emptyList(),
        loopbackOnly: Boolean = false,
    ): LaunchSpec {
        launchGuard()
        configurator.writeResolvConf(files, nameserverOverride.ifEmpty { host.nameservers() })
        hostname?.let { configurator.applyHostname(files, it) }
        configurator.refreshHelpers(files)
        val bindings = GuestBindings(stateDirectory).prepare(host.facts()) + extraBindings + sessionBindings
        val effective = command.copy(environment = extraEnvironment + command.environment)
        return runtime.withBindings(bindings).withLoopbackBind(loopbackOnly || !lanServers).prepare(rootfs, effective).copy(timeout = timeout)
    }

    suspend fun run(
        command: GuestCommand,
        timeout: Duration = DEFAULT_TIMEOUT,
        sessionBindings: List<Binding> = emptyList(),
    ): ProcessResult = runner.run(launchSpec(command, timeout, sessionBindings))

    fun stream(
        command: GuestCommand,
        timeout: Duration = DEFAULT_TIMEOUT,
        sessionBindings: List<Binding> = emptyList(),
        loopbackOnly: Boolean = false,
    ): Flow<ProcessEvent> = runner.stream(launchSpec(command, timeout, sessionBindings, loopbackOnly))

    companion object {
        val DEFAULT_TIMEOUT: Duration = 10.minutes
    }
}
