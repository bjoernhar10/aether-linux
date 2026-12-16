package org.aetherlinux.rootfs

import java.io.File
import kotlinx.coroutines.flow.Flow

/** Fortschritt einer RootFS-Installation. */
sealed interface RootfsInstallState {
    data class Downloading(val bytesDone: Long, val bytesTotal: Long?) : RootfsInstallState
    data object VerifyingSignature : RootfsInstallState
    data class Extracting(val entriesDone: Long) : RootfsInstallState
    data object Configuring : RootfsInstallState
    data object Completed : RootfsInstallState
    data class Failed(val reason: String) : RootfsInstallState
}

/** Feste Struktur eines installierten RootFS. */
class RootfsLayout(val root: File) {
    /** Wird erst nach erfolgreicher Installation geschrieben (atomarer Abschluss). */
    val completionMarker: File get() = File(root, ".aether-installed")
    val isInstalled: Boolean get() = completionMarker.isFile
}

/** Download, Prüfung, Entpacken und Erstkonfiguration (Implementierung: Phase 3). */
interface RootfsManager {
    fun install(source: RootfsSource, target: RootfsLayout): Flow<RootfsInstallState>
    suspend fun delete(target: RootfsLayout)
}
