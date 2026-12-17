package org.aetherlinux.storage

import android.content.Context
import java.io.File

/**
 * Einzige Quelle für alle Dateipfade der App (ARCHITECTURE.md §3).
 *
 * - [nativeLibraryDir]: schreibgeschützt, `execve()` erlaubt → Programme.
 * - [filesDir]/[cacheDir]: beschreibbar, `execve()` verboten (W^X) → Daten.
 */
class AppPaths(
    val filesDir: File,
    val cacheDir: File,
    val nativeLibraryDir: File,
) {
    val instancesDir: File get() = File(filesDir, "instances")
    val instanceStore: File get() = File(filesDir, "instances.json")
    val probeWorkDir: File get() = File(filesDir, "probe-work")
    val prootTmpDir: File get() = File(cacheDir, "proot-tmp")
    val downloadsDir: File get() = File(cacheDir, "downloads")
    /** Interne Sicherungen (eine Ebene pro Instanz). */
    val backupsDir: File get() = File(filesDir, "backups")

    fun instanceDir(instanceId: String): File {
        require(SAFE_SEGMENT.matches(instanceId)) { "invalid instance id: $instanceId" }
        return File(instancesDir, instanceId)
    }

    fun rootfsDir(instanceId: String): File = File(instanceDir(instanceId), "rootfs")

    fun backupsDir(instanceId: String): File {
        require(SAFE_SEGMENT.matches(instanceId)) { "invalid instance id: $instanceId" }
        return File(backupsDir, instanceId)
    }

    /**
     * Display-Verzeichnis der Desktop-Sitzung einer Instanz (privat, 0700).
     * Unix-Socket-Pfade sind auf 107 Byte begrenzt; deshalb ein kurzer,
     * aus der Instanz-Id abgeleiteter Name statt der Id selbst.
     */
    fun displayDir(instanceId: String): File {
        require(SAFE_SEGMENT.matches(instanceId)) { "invalid instance id: $instanceId" }
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(instanceId.toByteArray())
        val name = digest.take(4).joinToString("") { "%02x".format(it) }
        return File(File(filesDir, "d"), name)
    }

    /** Programm aus der APK. Android extrahiert nur Dateien `lib*.so`. */
    fun nativeExecutable(fileName: String): File {
        require(NATIVE_NAME.matches(fileName)) { "native executables must be named lib*.so: $fileName" }
        return File(nativeLibraryDir, fileName)
    }

    companion object {
        private val SAFE_SEGMENT = Regex("[a-z0-9][a-z0-9-]{0,39}")
        private val NATIVE_NAME = Regex("lib[A-Za-z0-9_.-]+\\.so")

        fun from(context: Context): AppPaths = AppPaths(
            filesDir = context.filesDir,
            cacheDir = context.cacheDir,
            nativeLibraryDir = File(context.applicationInfo.nativeLibraryDir),
        )
    }
}
