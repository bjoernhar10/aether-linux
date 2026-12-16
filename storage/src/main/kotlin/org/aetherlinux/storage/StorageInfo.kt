package org.aetherlinux.storage

import android.os.StatFs
import java.io.File

data class StorageStats(val availableBytes: Long, val totalBytes: Long)

/** Speicherplatzabfrage, abstrahiert für Tests. */
fun interface StorageInfo {
    fun stats(directory: File): StorageStats
}

class StatFsStorageInfo : StorageInfo {
    override fun stats(directory: File): StorageStats {
        val statFs = StatFs(directory.path)
        return StorageStats(statFs.availableBytes, statFs.totalBytes)
    }
}
