package org.aetherlinux.ui

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.system.Os
import android.system.OsConstants
import java.io.File
import org.aetherlinux.storage.StorageInfo
import org.aetherlinux.storage.StorageStats

/** Arbeitsspeicher des Geräts laut Android (`ActivityManager.MemoryInfo`). */
data class DeviceMemory(val totalBytes: Long, val availableBytes: Long, val low: Boolean) {
    val usedFraction: Float get() = if (totalBytes <= 0) 0f else (totalBytes - availableBytes).toFloat() / totalBytes
}

/** Ladezustand des Geräteakkus laut `BatteryManager` (kein Verbrauch je App: den stellt Android Apps nicht bereit). */
data class BatteryLevel(val percent: Int, val charging: Boolean)

/**
 * Ressourcen der App und des Geräts, nur was Android einer App ohne Sonderrechte zeigt (ADR-046).
 * null = auf diesem Gerät nicht lesbar.
 */
data class AppResources(
    /** Swap des gesamten Geräts (`/proc/meminfo`, meist zram) – nicht der Linux-Instanz. */
    val swapTotalBytes: Long? = null,
    val swapFreeBytes: Long? = null,
    /** Speicher (PSS) des App-Prozesses selbst (Oberfläche, Desktop-Viewer, VirGL-Server im Prozess). */
    val appPssBytes: Long? = null,
    /** Prozesse der App-UID (App, PRoot-Tracer, Linux-Programme) – sie zählen für Androids Phantom-Prozess-Limit. */
    val uidProcesses: Int? = null,
    /** Kernel-Limit `Max processes` des App-Prozesses (RLIMIT_NPROC). */
    val nprocLimit: String? = null,
    /** Kill-Priorität des App-Prozesses (niedriger = später vom Low Memory Killer beendet). */
    val oomScoreAdj: Int? = null,
) {
    val swapUsedBytes: Long? get() = if (swapTotalBytes != null && swapFreeBytes != null) swapTotalBytes - swapFreeBytes else null

    companion object {
        /** Wert in Byte aus einer `/proc/meminfo`-Zeile wie `SwapTotal:  3145724 kB`. */
        fun meminfo(text: String, key: String): Long? =
            text.lineSequence().firstOrNull { it.startsWith("$key:") }
                ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()?.times(1024)

        /** Weiches Limit aus `/proc/self/limits` („Max processes  12345  12345  processes“). */
        fun nproc(limits: String): String? =
            limits.lineSequence().firstOrNull { it.startsWith("Max processes") }
                ?.removePrefix("Max processes")?.trim()?.split(Regex("\\s+"))?.firstOrNull()
    }
}

/** Unveränderliche Angaben zum Gerät. */
data class DeviceInfo(val model: String, val android: String, val sdk: Int, val abi: String, val kernel: String)

/** Messwerte des Android-Hosts; als Schnittstelle, damit Tests feste Werte liefern können. */
interface HostStats {
    fun memory(): DeviceMemory
    fun storage(): StorageStats
    fun device(): DeviceInfo
    /** Null, wenn das Gerät keinen Akkustand meldet. */
    fun battery(): BatteryLevel?
    /** Clock-Ticks je Sekunde (`_SC_CLK_TCK`) für CPU-Zeiten aus `/proc`. */
    val clockTicksPerSecond: Long
    fun resources(): AppResources = AppResources()
    /** Letzte Beendigungen des App-Prozesses laut Android (ab Android 11), neueste zuerst. */
    fun exitReasons(): List<String> = emptyList()
}

class AndroidHostStats(context: Context, private val storageInfo: StorageInfo, private val dataDir: File) : HostStats {
    private val activityManager = context.getSystemService(ActivityManager::class.java)
    private val batteryManager = context.getSystemService(BatteryManager::class.java)

    override val clockTicksPerSecond: Long = runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(0L)

    override fun battery(): BatteryLevel? {
        val bm = batteryManager ?: return null
        val percent = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        // Integer.MIN_VALUE bzw. 0 bei Geräten ohne Akku oder ohne diese Angabe.
        if (percent !in 1..100) return null
        return BatteryLevel(percent, bm.isCharging)
    }

    override fun memory(): DeviceMemory {
        val info = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(info)
        return DeviceMemory(info.totalMem, info.availMem, info.lowMemory)
    }

    override fun storage(): StorageStats = storageInfo.stats(dataDir)

    override fun resources(): AppResources {
        val meminfo = runCatching { File("/proc/meminfo").readText() }.getOrNull()
        val uid = android.os.Process.myUid()
        // Android zeigt Apps in /proc meist nur eigene Prozesse (hidepid); die UID-Prüfung gilt auch ohne.
        val processes = runCatching {
            File("/proc").listFiles { f -> f.name.all(Char::isDigit) }?.count { runCatching { Os.stat(it.path).st_uid == uid }.getOrDefault(false) }
        }.getOrNull()
        return AppResources(
            swapTotalBytes = meminfo?.let { AppResources.meminfo(it, "SwapTotal") },
            swapFreeBytes = meminfo?.let { AppResources.meminfo(it, "SwapFree") },
            appPssBytes = runCatching { android.os.Debug.getPss() * 1024 }.getOrNull()?.takeIf { it > 0 },
            uidProcesses = processes,
            nprocLimit = runCatching { AppResources.nproc(File("/proc/self/limits").readText()) }.getOrNull(),
            oomScoreAdj = runCatching { File("/proc/self/oom_score_adj").readText().trim().toInt() }.getOrNull(),
        )
    }

    override fun exitReasons(): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val am = activityManager ?: return emptyList()
        return runCatching {
            am.getHistoricalProcessExitReasons(null, 0, 5).map { e ->
                val time = java.time.Instant.ofEpochMilli(e.timestamp).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().withNano(0)
                "$time ${exitReason(e.reason)}" + (e.description?.takeIf { it.isNotBlank() }?.let { " – ${it.take(120)}" } ?: "") +
                    " (PSS ${e.pss / 1024} MiB)"
            }
        }.getOrDefault(emptyList())
    }

    private fun exitReason(r: Int): String = when (r) {
        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "Speichermangel (Low Memory Killer)"
        android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "übermäßiger Ressourcenverbrauch"
        android.app.ApplicationExitInfo.REASON_SIGNALED -> "Signal"
        android.app.ApplicationExitInfo.REASON_CRASH, android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "Absturz"
        android.app.ApplicationExitInfo.REASON_ANR -> "ANR (reagiert nicht)"
        android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "vom Nutzer beendet"
        android.app.ApplicationExitInfo.REASON_USER_STOPPED -> "vom Nutzer gestoppt"
        android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "selbst beendet"
        android.app.ApplicationExitInfo.REASON_OTHER -> "anderer Grund (System)"
        else -> "Grund $r"
    }

    override fun device(): DeviceInfo = DeviceInfo(
        model = listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.joinToString(" "),
        android = Build.VERSION.RELEASE.orEmpty(),
        sdk = Build.VERSION.SDK_INT,
        abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
        kernel = System.getProperty("os.version").orEmpty(),
    )
}
