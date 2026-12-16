package org.aetherlinux.compat

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.withContext
import org.aetherlinux.core.DispatcherProvider
import org.aetherlinux.storage.AppPaths
import org.aetherlinux.storage.StorageInfo

/**
 * Sammelt [DeviceFacts] ausschließlich über öffentliche Android-APIs.
 *
 * Bewusst NICHT gelesen: versteckte Einstellungen wie der Schalter für
 * Phantom-Prozesse (`settings_enable_monitor_phantom_procs`). Das wäre ein
 * nicht-öffentlicher Zugriff; der Status wird stattdessen als „manuell
 * prüfen“ gemeldet.
 */
class AndroidDeviceFactsCollector(
    private val context: Context,
    private val paths: AppPaths,
    private val storageInfo: StorageInfo,
    private val dispatchers: DispatcherProvider,
) : DeviceFactsProvider {
    override suspend fun collect(): DeviceFacts = withContext(dispatchers.io) {
        DeviceFacts(
            sdkInt = Build.VERSION.SDK_INT,
            release = Build.VERSION.RELEASE,
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            pageSizeBytes = pageSize(),
            totalRamBytes = totalRam(),
            availableStorageBytes = runCatching { storageInfo.stats(paths.filesDir).availableBytes }.getOrNull(),
            developerOptionsEnabled = Settings.Global.getInt(
                context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0,
            ) != 0,
            ignoringBatteryOptimizations = context.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName),
        )
    }

    private fun pageSize(): Long? = try {
        Os.sysconf(OsConstants._SC_PAGESIZE).takeIf { it > 0 }
    } catch (e: ErrnoException) {
        null
    }

    private fun totalRam(): Long? {
        val am = context.getSystemService(ActivityManager::class.java) ?: return null
        return ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    }
}
