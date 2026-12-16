package org.aetherlinux.rootfs

import java.io.File
import kotlinx.coroutines.flow.Flow

/** Fortschritt einer RootFS-Installation. */
sealed interface RootfsInstallState {
    data class Downloading(val file: String, val bytesDone: Long, val bytesTotal: Long?, val mirror: String) : RootfsInstallState
    data class VerifyingSignature(val bytesDone: Long, val bytesTotal: Long) : RootfsInstallState
    data class Extracting(val compressedDone: Long, val compressedTotal: Long, val entriesDone: Long) : RootfsInstallState
    data object Configuring : RootfsInstallState
    data class Completed(val stats: ExtractStats) : RootfsInstallState
    data class Failed(val reason: String, val cause: Throwable? = null) : RootfsInstallState
}

/** Feste Struktur eines installierten RootFS. */
class RootfsLayout(val root: File) {
    /** Wird erst nach erfolgreicher Installation geschrieben (atomarer Abschluss). */
    val completionMarker: File get() = File(root, ".aether-installed")
    val isInstalled: Boolean get() = completionMarker.isFile

    /** Entpack-Ziel während der Installation; wird erst am Ende umbenannt. */
    val staging: File get() = File(root.parentFile, root.name + ".partial")
}

/** Download, Prüfung, Entpacken und Erstkonfiguration. */
interface RootfsManager {
    fun install(source: RootfsSource, target: RootfsLayout, nameservers: List<String>): Flow<RootfsInstallState>
    suspend fun delete(target: RootfsLayout)
}
