package org.aetherlinux.rootfs

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** Paketverwaltung einer Distribution (für Installationsbefehle in der App). */
enum class PackageManagerKind(val command: String) {
    PACMAN("pacman"),
    APT("apt-get"),
    DNF("dnf"),
    APK("apk"),
    ;

    /** Nicht-interaktiver Installationsbefehl; Paketnamen werden streng geprüft. */
    fun installCommand(packages: List<String>): String {
        require(packages.isNotEmpty() && packages.all { PACKAGE_NAME.matches(it) }) { "invalid package list" }
        val list = packages.joinToString(" ")
        return when (this) {
            PACMAN -> "pacman -Syu --needed --noconfirm $list"
            APT -> "apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y $list"
            DNF -> "dnf install -y $list"
            APK -> "apk update && apk add $list"
        }
    }

    private companion object {
        val PACKAGE_NAME = Regex("[a-z0-9@._+-]+")
    }
}

/** Unterstützungsstand einer Distribution in Aether Linux. */
enum class SupportLevel {
    /** Installierbar, eingerichtet und getestet. */
    SUPPORTED,
    /** Architektur vorbereitet (Erkennung, Paketverwaltung), Installation noch nicht implementiert. */
    PLANNED,
}

/**
 * Eine Linux-Distribution (ADR-033). Arch Linux ARM ist die primäre und
 * derzeit einzige installierbare Distribution. Die übrigen Einträge
 * bereiten die Architektur vor: Erkennung über `/etc/os-release`,
 * Paketverwaltung und ein Hinweis auf die vorgesehene RootFS-Quelle.
 * Erst wenn eine Distribution eine geprüfte [RootfsSource] samt
 * Signatur-/Prüfsummenkette und eine eigene Ersteinrichtung besitzt, wird
 * sie [SupportLevel.SUPPORTED].
 */
data class Distribution(
    val id: String,
    val displayName: String,
    val support: SupportLevel,
    val packageManager: PackageManagerKind,
    /** `ID`/`ID_LIKE`-Werte aus os-release, an denen eine Installation erkannt wird. */
    val osReleaseIds: Set<String>,
    /** Installationsquelle (nur bei [SupportLevel.SUPPORTED]). */
    val source: RootfsSource? = null,
    /** Vorgesehene Herkunft des RootFS und offene Punkte (Anzeige/Dokumentation). */
    val notes: String = "",
) {
    val installable: Boolean get() = support == SupportLevel.SUPPORTED && source != null

    init {
        require(support != SupportLevel.SUPPORTED || source != null) { "supported distribution needs a source" }
    }
}

object Distributions {
    val ARCH_LINUX_ARM = Distribution(
        id = "archlinuxarm",
        displayName = "Arch Linux ARM",
        support = SupportLevel.SUPPORTED,
        packageManager = PackageManagerKind.PACMAN,
        osReleaseIds = setOf("archarm", "arch"),
        source = RootfsSource.ARCH_LINUX_ARM_AARCH64,
        notes = "Offizielles AArch64-Archiv, OpenPGP-signiert (ADR-018).",
    )

    val DEBIAN = Distribution(
        id = "debian",
        displayName = "Debian",
        support = SupportLevel.PLANNED,
        packageManager = PackageManagerKind.APT,
        osReleaseIds = setOf("debian"),
        notes = "Kein offizielles RootFS-Tarball; vorgesehen: offizielles Container-Image (arm64v8) mit " +
            "überprüfbarer Prüfsummenkette. Offen: Quelle und Signaturprüfung, apt unter PRoot.",
    )

    val UBUNTU = Distribution(
        id = "ubuntu",
        displayName = "Ubuntu",
        support = SupportLevel.PLANNED,
        packageManager = PackageManagerKind.APT,
        osReleaseIds = setOf("ubuntu"),
        notes = "Vorgesehen: „Ubuntu Base“ arm64 (cdimage.ubuntu.com) mit SHA256SUMS + GPG-Signatur. " +
            "Offen: Implementierung der Prüfkette und Ersteinrichtung.",
    )

    val FEDORA = Distribution(
        id = "fedora",
        displayName = "Fedora",
        support = SupportLevel.PLANNED,
        packageManager = PackageManagerKind.DNF,
        osReleaseIds = setOf("fedora"),
        notes = "Vorgesehen: offizielles Fedora-Container-Base-Image aarch64 mit CHECKSUM-Datei und " +
            "Fedora-GPG-Schlüssel. Offen: Entpacken des Image-Formats, dnf unter PRoot.",
    )

    val ALPINE = Distribution(
        id = "alpine",
        displayName = "Alpine Linux",
        support = SupportLevel.PLANNED,
        packageManager = PackageManagerKind.APK,
        osReleaseIds = setOf("alpine"),
        notes = "Vorgesehen: „minirootfs“ aarch64 von dl-cdn.alpinelinux.org mit .asc-Signatur. " +
            "Offen: Schlüssel pinnen, musl-spezifische Einrichtung.",
    )

    val ALL = listOf(ARCH_LINUX_ARM, DEBIAN, UBUNTU, FEDORA, ALPINE)

    fun byId(id: String): Distribution? = ALL.firstOrNull { it.id == id }

    /** Distribution einer Installationsquelle (Instanz-Metadaten speichern die Quell-Id). */
    fun bySourceId(sourceId: String): Distribution? = ALL.firstOrNull { it.source?.id == sourceId }

    /** Erkennt die Distribution aus os-release (`ID`, dann `ID_LIKE`). */
    fun detect(osRelease: OsRelease): Distribution? {
        ALL.firstOrNull { osRelease.id in it.osReleaseIds }?.let { return it }
        return osRelease.idLike.firstNotNullOfOrNull { like -> ALL.firstOrNull { like in it.osReleaseIds } }
    }
}

/** Inhalt von `/etc/os-release` (freedesktop.org-Format). */
data class OsRelease(val values: Map<String, String>) {
    val id: String get() = values["ID"].orEmpty()
    val idLike: List<String> get() = values["ID_LIKE"].orEmpty().split(' ').filter(String::isNotBlank)
    val prettyName: String get() = values["PRETTY_NAME"] ?: values["NAME"] ?: id.ifEmpty { "unbekannt" }
    val versionId: String? get() = values["VERSION_ID"]

    companion object {
        /** Zeilen `KEY=wert` mit optionalen einfachen/doppelten Anführungszeichen; Kommentare werden ignoriert. */
        fun parse(text: String): OsRelease {
            val map = LinkedHashMap<String, String>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val i = line.indexOf('=')
                if (i <= 0) continue
                val key = line.substring(0, i)
                if (!KEY.matches(key)) continue
                var value = line.substring(i + 1)
                if (value.length >= 2 && (value[0] == '"' || value[0] == '\'') && value.last() == value[0]) {
                    value = value.substring(1, value.length - 1)
                    if (line[i + 1] == '"') value = value.replace(Regex("\\\\([\"\\\\`$])"), "$1")
                }
                map[key] = value
            }
            return OsRelease(map)
        }

        private val KEY = Regex("[A-Z][A-Z0-9_]*")
    }
}

/** Architektur aus dem ELF-Kopf eines Programms (ohne es auszuführen). */
object ElfArchitecture {
    /** `uname -m`-Name aus `e_machine`, oder null, wenn keine ELF-Datei. */
    fun of(file: Path): String? {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return null
        val header = ByteArray(20)
        val read = try {
            Files.newInputStream(file).use { it.readNBytes(header, 0, header.size) }
        } catch (_: IOException) {
            return null
        }
        if (read < 20 || header[0] != 0x7f.toByte() || header[1] != 'E'.code.toByte() ||
            header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte()
        ) return null
        val bits64 = header[4].toInt() == 2
        val littleEndian = header[5].toInt() == 1
        val lo = header[18].toInt() and 0xFF
        val hi = header[19].toInt() and 0xFF
        val machine = if (littleEndian) lo or (hi shl 8) else (lo shl 8) or hi
        return when (machine) {
            0xB7 -> "aarch64"
            0x28 -> "armv7l"
            0x3E -> "x86_64"
            0x03 -> "i686"
            0xF3 -> if (bits64) "riscv64" else "riscv32"
            else -> "unbekannt (e_machine 0x${machine.toString(16)})"
        }
    }
}

/** Installierte Distribution und Architektur eines RootFS (gelesen vom Host). */
data class InstalledSystem(
    val osRelease: OsRelease?,
    val distribution: Distribution?,
    val architecture: String?,
) {
    val title: String get() = osRelease?.prettyName ?: distribution?.displayName ?: "unbekannt"

    companion object {
        fun inspect(files: GuestFiles): InstalledSystem {
            val text = runCatching { files.readTextFollowingLinks("/etc/os-release") ?: files.readTextFollowingLinks("/usr/lib/os-release") }.getOrNull()
            val release = text?.let(OsRelease::parse)
            val arch = listOf("/bin/sh", "/usr/bin/env", "/bin/busybox")
                .firstNotNullOfOrNull { p -> runCatching { files.resolveFollowingLinks(p)?.let(ElfArchitecture::of) }.getOrNull() }
            return InstalledSystem(release, release?.let(Distributions::detect), arch)
        }
    }
}
