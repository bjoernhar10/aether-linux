package org.aetherlinux.core

import java.util.Locale

/** Formatiert Byte-Angaben menschenlesbar (Binärpräfixe). */
object ByteSize {
    const val KIB: Long = 1024
    const val MIB: Long = KIB * 1024
    const val GIB: Long = MIB * 1024

    fun format(bytes: Long, locale: Locale = Locale.ROOT): String {
        require(bytes >= 0) { "bytes must not be negative: $bytes" }
        return when {
            bytes >= GIB -> String.format(locale, "%.1f GiB", bytes.toDouble() / GIB)
            bytes >= MIB -> String.format(locale, "%.1f MiB", bytes.toDouble() / MIB)
            bytes >= KIB -> String.format(locale, "%.1f KiB", bytes.toDouble() / KIB)
            else -> "$bytes B"
        }
    }
}
