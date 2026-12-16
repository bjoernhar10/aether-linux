package org.aetherlinux.linux

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import android.system.Os
import java.net.Inet6Address
import org.aetherlinux.runtime.linux.HostEnvironment
import org.aetherlinux.runtime.proot.GuestBindings

/**
 * Host-Werte von Android: DNS-Server des aktiven Netzwerks (öffentliche API
 * `LinkProperties.getDnsServers`, Berechtigung ACCESS_NETWORK_STATE) und
 * Systemangaben für die /proc-Ersatzdateien.
 */
class AndroidHostEnvironment(context: Context) : HostEnvironment {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    override fun nameservers(): List<String> {
        val network = connectivity?.activeNetwork ?: return emptyList()
        val properties = connectivity.getLinkProperties(network) ?: return emptyList()
        return properties.dnsServers.mapNotNull { address ->
            // Link-lokale IPv6-Adressen bräuchten eine Zonen-ID, die resolv.conf nicht kennt.
            if (address is Inet6Address && address.isLinkLocalAddress) null else address.hostAddress
        }
    }

    override fun facts() = GuestBindings.HostFacts(
        cpuCount = Runtime.getRuntime().availableProcessors(),
        uptimeSeconds = SystemClock.elapsedRealtime() / 1000,
        kernelRelease = runCatching { Os.uname().release }.getOrDefault("unknown"),
    )
}
