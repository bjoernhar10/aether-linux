package org.aetherlinux.ui

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import org.aetherlinux.storage.StorageInfo
import org.aetherlinux.storage.StorageStats

/** Arbeitsspeicher des Geräts laut Android (`ActivityManager.MemoryInfo`). */
data class DeviceMemory(val totalBytes: Long, val availableBytes: Long, val low: Boolean) {
    val usedFraction: Float get() = if (totalBytes <= 0) 0f else (totalBytes - availableBytes).toFloat() / totalBytes
}

/** Unveränderliche Angaben zum Gerät. */
data class DeviceInfo(val model: String, val android: String, val sdk: Int, val abi: String, val kernel: String)

/** Messwerte des Android-Hosts; als Schnittstelle, damit Tests feste Werte liefern können. */
interface HostStats {
    fun memory(): DeviceMemory
    fun storage(): StorageStats
    fun device(): DeviceInfo
}

class AndroidHostStats(context: Context, private val storageInfo: StorageInfo, private val dataDir: File) : HostStats {
    private val activityManager = context.getSystemService(ActivityManager::class.java)

    override fun memory(): DeviceMemory {
        val info = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(info)
        return DeviceMemory(info.totalMem, info.availMem, info.lowMemory)
    }

    override fun storage(): StorageStats = storageInfo.stats(dataDir)

    override fun device(): DeviceInfo = DeviceInfo(
        model = listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.joinToString(" "),
        android = Build.VERSION.RELEASE.orEmpty(),
        sdk = Build.VERSION.SDK_INT,
        abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
        kernel = System.getProperty("os.version").orEmpty(),
    )
}
