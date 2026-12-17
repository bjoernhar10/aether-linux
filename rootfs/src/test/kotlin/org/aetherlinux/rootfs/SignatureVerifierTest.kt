package org.aetherlinux.rootfs

import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Nutzt eine echte, vom Arch-Linux-ARM-Build-Schlüssel signierte Datei
 * (archlinuxarm-keyring-20240419-2, 5 KiB) als Testvektor.
 */
class SignatureVerifierTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun fixture(name: String): File =
        File(tmp.root, name).also { f ->
            javaClass.getResourceAsStream("/fixtures/$name")!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        }

    private val data get() = fixture("archlinuxarm-keyring-20240419-2-any.pkg.tar.xz")
    private val sig get() = fixture("archlinuxarm-keyring-20240419-2-any.pkg.tar.xz.sig")

    @Test
    fun `valid signature from pinned key is accepted`() = runTest {
        OpenPgpSignatureVerifier.forSource(RootfsSource.ARCH_LINUX_ARM_AARCH64).verify(data, sig)
    }

    @Test
    fun `tampered data is rejected`() = runTest {
        val file = data
        val bytes = file.readBytes()
        bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 1).toByte()
        file.writeBytes(bytes)
        val verifier = OpenPgpSignatureVerifier.forSource(RootfsSource.ARCH_LINUX_ARM_AARCH64)
        assertThrows(SignatureException::class.java) { kotlinx.coroutines.runBlocking { verifier.verify(file, sig) } }
    }

    @Test
    fun `oversized signature file is rejected before reading`() = runTest {
        val huge = File(tmp.root, "huge.sig")
        java.io.RandomAccessFile(huge, "rw").use { it.setLength(OpenPgpSignatureVerifier.MAX_SIGNATURE_BYTES + 1) }
        val verifier = OpenPgpSignatureVerifier.forSource(RootfsSource.ARCH_LINUX_ARM_AARCH64)
        assertThrows(SignatureException::class.java) { kotlinx.coroutines.runBlocking { verifier.verify(data, huge) } }
    }

    @Test
    fun `garbage signature is rejected`() = runTest {
        val bad = File(tmp.root, "bad.sig").apply { writeText("not a signature") }
        val verifier = OpenPgpSignatureVerifier.forSource(RootfsSource.ARCH_LINUX_ARM_AARCH64)
        assertThrows(Exception::class.java) { kotlinx.coroutines.runBlocking { verifier.verify(data, bad) } }
    }

    @Test
    fun `key with unexpected fingerprint is refused`() {
        val key = javaClass.getResourceAsStream(RootfsSource.ARCH_LINUX_ARM_AARCH64.signingKeyResource)!!
        assertThrows(SignatureException::class.java) {
            OpenPgpSignatureVerifier(key, "0".repeat(40))
        }
    }
}
