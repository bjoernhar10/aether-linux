package org.aetherlinux.linux

import android.annotation.SuppressLint
import android.content.Context
import android.os.storage.StorageManager
import java.io.File

/**
 * Für die App verfügbarer Speicher in [dir], inklusive Cache, den das System
 * bei Bedarf freigeben kann (StorageManager). Fällt auf `usableSpace` zurück.
 */
@SuppressLint("UsableSpace")
fun allocatableBytes(context: Context, dir: File): Long = runCatching {
    val storage = context.getSystemService(StorageManager::class.java)
    storage.getAllocatableBytes(storage.getUuidForPath(dir.apply { mkdirs() }))
}.getOrElse { dir.usableSpace }
