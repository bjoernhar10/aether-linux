package org.aetherlinux.rootfs

import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.bouncycastle.bcpg.ArmoredInputStream
import org.bouncycastle.openpgp.PGPPublicKey
import org.bouncycastle.openpgp.PGPPublicKeyRingCollection
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureList
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.bc.BcPGPObjectFactory
import org.bouncycastle.openpgp.bc.BcPGPPublicKeyRingCollection
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider
import org.bouncycastle.util.encoders.Hex

class SignatureException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Prüft abgelöste OpenPGP-Signaturen (`.sig`) gegen genau einen gepinnten
 * Schlüssel. Es gibt kein Web-of-Trust und keinen Schlüsseldownload: der
 * Schlüssel ist Teil der App, sein Fingerabdruck wird beim Laden geprüft.
 */
class OpenPgpSignatureVerifier(armoredKey: InputStream, expectedFingerprint: String) {

    private val keys: PGPPublicKeyRingCollection
    private val fingerprint = expectedFingerprint.uppercase()

    init {
        keys = BcPGPPublicKeyRingCollection(PGPUtil.getDecoderStream(armoredKey))
        val primary = keys.keyRings.asSequence().map { it.publicKey }.firstOrNull()
            ?: throw SignatureException("no public key found")
        val actual = Hex.toHexString(primary.fingerprint).uppercase()
        if (actual != fingerprint) throw SignatureException("pinned key fingerprint mismatch: $actual")
    }

    /** Prüft [data] gegen [signature]; wirft [SignatureException] bei jeder Abweichung. */
    suspend fun verify(data: File, signature: File, onProgress: (Long) -> Unit = {}) {
        val sig = readSignature(signature)
        val key: PGPPublicKey = keys.getPublicKey(sig.keyID)
            ?: throw SignatureException("signature made by unknown key %016X".format(sig.keyID))
        if (key.hasRevocation()) throw SignatureException("signing key is revoked")
        if (sig.signatureType != PGPSignature.BINARY_DOCUMENT) {
            throw SignatureException("unexpected signature type ${sig.signatureType}")
        }
        if (sig.hashAlgorithm in WEAK_HASHES) throw SignatureException("weak hash algorithm ${sig.hashAlgorithm}")
        sig.init(BcPGPContentVerifierBuilderProvider(), key)
        var done = 0L
        var lastReport = 0L
        data.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                coroutineContext.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                sig.update(buffer, 0, n)
                done += n
                if (done - lastReport >= REPORT_STEP) {
                    lastReport = done
                    onProgress(done)
                }
            }
        }
        onProgress(done)
        if (!sig.verify()) throw SignatureException("signature does not match ${data.name}")
    }

    private fun readSignature(file: File): PGPSignature {
        // Eine abgelöste Signatur ist wenige hundert Byte groß; nie große Dateien in den Speicher lesen.
        if (file.length() > MAX_SIGNATURE_BYTES) throw SignatureException("signature file too large: ${file.length()} bytes")
        val raw = file.readBytes()
        val stream: InputStream = if (raw.startsWith("-----BEGIN".toByteArray())) {
            ArmoredInputStream(raw.inputStream())
        } else {
            raw.inputStream()
        }
        val factory = BcPGPObjectFactory(PGPUtil.getDecoderStream(stream))
        val obj = factory.nextObject()
        val list = obj as? PGPSignatureList ?: throw SignatureException("not a detached signature")
        if (list.size() != 1) throw SignatureException("expected exactly one signature, got ${list.size()}")
        return list[0]
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    companion object {
        private const val BUFFER = 64 * 1024
        private const val REPORT_STEP = 4L * 1024 * 1024
        internal const val MAX_SIGNATURE_BYTES = 64L * 1024
        // MD5 (1), SHA-1 (2), RIPEMD-160 (3) gelten als ungeeignet für neue Signaturen.
        private val WEAK_HASHES = setOf(1, 2, 3)

        fun forSource(source: RootfsSource): OpenPgpSignatureVerifier {
            val stream = RootfsSource::class.java.getResourceAsStream(source.signingKeyResource)
                ?: throw SignatureException("key resource missing: ${source.signingKeyResource}")
            return stream.use { OpenPgpSignatureVerifier(it, source.signingKeyFingerprint) }
        }
    }
}

