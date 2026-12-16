package org.aetherlinux.runtime.nativeprobe

import java.io.File
import java.io.IOException

/** Kopfdaten einer ELF-Datei, soweit für die Paketierungsprüfung nötig. */
data class ElfHeader(
    val is64Bit: Boolean,
    val isLittleEndian: Boolean,
    /** e_type: 2 = EXEC, 3 = DYN (PIE oder Bibliothek). */
    val type: Int,
    /** e_machine: 183 = AArch64, 62 = x86-64. */
    val machine: Int,
) {
    val isAarch64: Boolean get() = machine == EM_AARCH64
    val isPositionIndependent: Boolean get() = type == ET_DYN

    companion object {
        const val ET_EXEC = 2
        const val ET_DYN = 3
        const val EM_X86_64 = 62
        const val EM_AARCH64 = 183
    }
}

/** Liest ELF-Köpfe ohne native Hilfe (reines Kotlin, auf dem Host testbar). */
object ElfInspector {
    private const val HEADER_BYTES = 20

    fun parse(bytes: ByteArray): ElfHeader? {
        if (bytes.size < HEADER_BYTES) return null
        if (bytes[0] != 0x7f.toByte() || bytes[1] != 'E'.code.toByte() ||
            bytes[2] != 'L'.code.toByte() || bytes[3] != 'F'.code.toByte()
        ) return null
        val is64 = when (bytes[4].toInt()) { 1 -> false; 2 -> true; else -> return null }
        val little = when (bytes[5].toInt()) { 1 -> true; 2 -> false; else -> return null }
        fun u16(offset: Int): Int {
            val a = bytes[offset].toInt() and 0xff
            val b = bytes[offset + 1].toInt() and 0xff
            return if (little) a or (b shl 8) else (a shl 8) or b
        }
        return ElfHeader(is64, little, type = u16(16), machine = u16(18))
    }

    fun read(file: File): ElfHeader? = try {
        file.inputStream().use { input ->
            val buf = ByteArray(HEADER_BYTES)
            var read = 0
            while (read < HEADER_BYTES) {
                val n = input.read(buf, read, HEADER_BYTES - read)
                if (n < 0) break
                read += n
            }
            if (read < HEADER_BYTES) null else parse(buf)
        }
    } catch (e: IOException) {
        null
    }
}
