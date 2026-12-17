package org.aetherlinux.rootfs

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/** Fortschritt eines Downloads; [total] ist `null`, wenn der Server keine Länge nennt. */
data class DownloadProgress(val done: Long, val total: Long?)

/** Lädt eine URL in eine Datei. */
fun interface Downloader {
    /**
     * Lädt [url] nach [target]. Existiert [target] bereits teilweise, wird –
     * sofern der Server Range-Anfragen unterstützt – fortgesetzt.
     */
    suspend fun download(url: String, target: File, onProgress: (DownloadProgress) -> Unit)
}

class DownloadException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * HTTPS-Downloader auf Basis von [HttpURLConnection] (TLS-Prüfung durch die
 * Plattform, keine eigenen TrustManager). Erzwingt HTTPS auch nach
 * Weiterleitungen und setzt abgebrochene Downloads per `Range` fort.
 */
class HttpsDownloader(
    private val connectTimeoutMillis: Int = 20_000,
    private val readTimeoutMillis: Int = 60_000,
    private val userAgent: String = "AetherLinux",
    private val maxRedirects: Int = 5,
    /**
     * Obergrenze je Datei. Schützt vor einem (kompromittierten) Spiegelserver,
     * der endlos Daten liefert und den Speicher füllt, bevor die Signatur
     * geprüft werden kann. Arch-Linux-ARM-RootFS: ca. 0,6 GB.
     */
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) : Downloader {

    override suspend fun download(url: String, target: File, onProgress: (DownloadProgress) -> Unit) {
        target.parentFile?.mkdirs()
        var current = url
        repeat(maxRedirects + 1) {
            requireHttps(current)
            val existing = if (target.isFile) target.length() else 0L
            val connection = (URI(current).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false // selbst folgen, um HTTPS zu erzwingen
                connectTimeout = connectTimeoutMillis
                readTimeout = readTimeoutMillis
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept-Encoding", "identity")
                if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
            }
            try {
                when (val code = connection.responseCode) {
                    in 300..399 -> {
                        val location = connection.getHeaderField("Location")
                            ?: throw DownloadException("redirect without Location from $current")
                        current = URI(current).resolve(location).toString()
                        return@repeat
                    }
                    HttpURLConnection.HTTP_OK -> {
                        // Server ignoriert Range (oder Neustart) → von vorn.
                        writeBody(connection, target, append = false, offset = 0, onProgress)
                        return
                    }
                    HttpURLConnection.HTTP_PARTIAL -> {
                        val range = connection.getHeaderField("Content-Range")
                        if (range == null || !range.startsWith("bytes $existing-")) {
                            throw DownloadException("unexpected Content-Range '$range' for offset $existing")
                        }
                        writeBody(connection, target, append = true, offset = existing, onProgress)
                        return
                    }
                    416 -> {
                        // "bytes */<Länge>": Datei ist schon vollständig, wenn die Länge passt.
                        val total = connection.getHeaderField("Content-Range")
                            ?.substringAfter("*/", "")?.toLongOrNull()
                        if (total != null && total == existing) {
                            onProgress(DownloadProgress(existing, total))
                            return
                        }
                        target.delete() // länger als die Quelle oder unbekannt: neu laden
                        return@repeat
                    }
                    else -> throw DownloadException("HTTP $code for $current")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw DownloadException("too many redirects for $url")
    }

    private suspend fun writeBody(
        connection: HttpURLConnection,
        target: File,
        append: Boolean,
        offset: Long,
        onProgress: (DownloadProgress) -> Unit,
    ) {
        val length = connection.getHeaderFieldLong("Content-Length", -1L)
        val total = if (length >= 0) offset + length else null
        if (total != null && total > maxBytes) throw DownloadException("download too large: $total bytes (limit $maxBytes)")
        var done = offset
        RandomAccessFile(target, "rw").use { out ->
            if (!append) out.setLength(0)
            out.seek(offset)
            connection.inputStream.use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                var lastReport = 0L
                onProgress(DownloadProgress(done, total))
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (done + n > maxBytes) throw DownloadException("download exceeds limit of $maxBytes bytes")
                    out.write(buffer, 0, n)
                    done += n
                    if (done - lastReport >= REPORT_STEP) {
                        lastReport = done
                        onProgress(DownloadProgress(done, total))
                    }
                }
            }
        }
        if (total != null && done != total) throw DownloadException("incomplete download: $done of $total bytes")
        onProgress(DownloadProgress(done, total))
    }

    private fun requireHttps(url: String) {
        if (!url.startsWith("https://")) throw DownloadException("refusing non-HTTPS URL: $url")
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 4L * 1024 * 1024 * 1024
        private const val BUFFER_SIZE = 64 * 1024
        private const val REPORT_STEP = 512L * 1024
    }
}
