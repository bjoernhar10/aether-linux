package org.aetherlinux.rootfs

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * Installiert ein RootFS: HTTPS-Download (mit Fortsetzen und Spiegel-Fallback)
 * → OpenPGP-Prüfung → sicheres Entpacken in ein Staging-Verzeichnis →
 * Konfiguration → atomares Umbenennen → Abschlussmarker.
 *
 * Nichts wird entpackt, bevor die Signatur geprüft ist.
 */
class RootfsInstaller(
    private val downloadsDir: File,
    private val downloader: Downloader = HttpsDownloader(),
    private val extractor: RootfsExtractor = RootfsExtractor(),
    private val configurator: ArchConfigurator = ArchConfigurator(),
    private val verifierFactory: (RootfsSource) -> OpenPgpSignatureVerifier = OpenPgpSignatureVerifier::forSource,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Archiv nach erfolgreicher Installation löschen (spart ~800 MB). */
    private val deleteArchiveAfterInstall: Boolean = true,
    /** Mindestens freier Speicher vor dem Entpacken. */
    private val requiredFreeBytes: Long = 3L * 1024 * 1024 * 1024,
) : RootfsManager {

    override fun install(source: RootfsSource, target: RootfsLayout, nameservers: List<String>): Flow<RootfsInstallState> =
        channelFlow {
            try {
                if (target.isInstalled) {
                    send(RootfsInstallState.Completed(ExtractStats()))
                    return@channelFlow
                }
                val archive = File(downloadsDir, "${source.id}-${source.archiveFileName}")
                val signature = File(downloadsDir, "${source.id}-${source.archiveFileName}.sig")
                val verifier = verifierFactory(source)

                var verified = false
                val errors = ArrayList<String>()
                for (mirror in source.mirrors) {
                    try {
                        signature.delete()
                        downloader.download(source.signatureUrl(mirror), signature) { }
                        downloader.download(source.archiveUrl(mirror), archive) { p ->
                            trySend(RootfsInstallState.Downloading(source.archiveFileName, p.done, p.total, mirror))
                        }
                        val size = archive.length()
                        send(RootfsInstallState.VerifyingSignature(0, size))
                        verifier.verify(archive, signature) { done ->
                            trySend(RootfsInstallState.VerifyingSignature(done, size))
                        }
                        verified = true
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SignatureException) {
                        // Archiv und Signatur passen nicht zusammen (z. B. Spiegel mitten in
                        // der Aktualisierung oder manipuliert): verwerfen, nächsten Spiegel.
                        errors += "$mirror: ${e.message}"
                        archive.delete()
                    } catch (e: IOException) {
                        errors += "$mirror: ${e.message}"
                    }
                }
                if (!verified) {
                    send(RootfsInstallState.Failed("Download oder Signaturprüfung fehlgeschlagen:\n" + errors.joinToString("\n")))
                    return@channelFlow
                }

                val parent = target.root.absoluteFile.parentFile
                Files.createDirectories(parent.toPath())
                if (parent.usableSpace in 1 until requiredFreeBytes) {
                    send(RootfsInstallState.Failed("Zu wenig freier Speicher: ${parent.usableSpace / MIB} MiB, benötigt ${requiredFreeBytes / MIB} MiB"))
                    return@channelFlow
                }
                val staging = target.staging
                deleteRecursively(staging.toPath())
                val stats = extractor.extract(archive, staging) { p ->
                    trySend(RootfsInstallState.Extracting(p.compressedBytesRead, p.compressedBytesTotal, p.entries))
                }
                if (stats.rejected.isNotEmpty()) {
                    deleteRecursively(staging.toPath())
                    send(RootfsInstallState.Failed("Archiv enthält unzulässige Einträge: " + stats.rejected.take(5).joinToString()))
                    return@channelFlow
                }
                send(RootfsInstallState.Configuring)
                configurator.configure(staging, nameservers)
                deleteRecursively(target.root.toPath())
                Files.move(staging.toPath(), target.root.toPath())
                target.completionMarker.writeText("${source.id}\n")
                if (deleteArchiveAfterInstall) {
                    archive.delete()
                    signature.delete()
                }
                send(RootfsInstallState.Completed(stats))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                send(RootfsInstallState.Failed(e.message ?: e.javaClass.simpleName, e))
            }
        }.flowOn(ioDispatcher)

    override suspend fun delete(target: RootfsLayout) = withContext(ioDispatcher) {
        deleteRecursively(target.staging.toPath())
        deleteRecursively(target.root.toPath())
    }

    companion object {
        private const val MIB = 1024L * 1024

        /**
         * Löscht rekursiv, ohne Symlinks zu folgen, und macht schreibgeschützte
         * Verzeichnisse vorher beschreibbar (im RootFS gibt es 0555-Verzeichnisse).
         */
        fun deleteRecursively(path: Path) {
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                path.toFile().setWritable(true, true)
                path.toFile().setExecutable(true, true)
                path.toFile().setReadable(true, true)
                Files.newDirectoryStream(path).use { children -> children.forEach { deleteRecursively(it) } }
            }
            Files.delete(path)
        }
    }
}
