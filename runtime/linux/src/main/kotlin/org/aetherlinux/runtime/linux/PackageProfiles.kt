package org.aetherlinux.runtime.linux

/** Vordefinierte Paketgruppen aus den offiziellen Arch-Linux-ARM-Quellen. */
data class PackageProfile(val id: String, val title: String, val packages: List<String>) {
    /** `-Syu`: Arch unterstützt keine Teilaktualisierungen (`-Sy` + `-S`). */
    fun installScript(): String = "pacman -Syu --needed --noconfirm " + packages.joinToString(" ")
}

object PackageProfiles {
    val DEVELOPMENT = PackageProfile(
        "development", "Entwicklungswerkzeuge",
        listOf(
            "base-devel", "git", "python", "python-pip", "nodejs", "npm", "gcc", "make", "cmake",
            "rust", "openssh", "vim", "nano", "curl", "wget", "htop", "less", "man-db",
        ),
    )
    val ESSENTIALS = PackageProfile("essentials", "Grundwerkzeuge", listOf("nano", "less", "which", "tar", "gzip", "unzip"))

    /** Interaktive Terminal-Programme (Phase 3, im Host-E2E-Test geprüft). */
    val TERMINAL = PackageProfile("terminal", "Terminal-Werkzeuge", listOf("tmux", "neovim", "htop", "zsh", "fish"))

    /**
     * Grafische Sitzungen: KDE Plasma 6 (ADR-043; gcc/pkgconf bauen die beiden
     * Hilfsprogramme im Gast) und die einfache Openbox-Sitzung mit TigerVNC
     * (ADR-030..032). Discover ist nicht enthalten (PackageKit/Flatpak sind unter
     * PRoot nicht nutzbar).
     */
    val DESKTOP = PackageProfile(
        "desktop", "KDE Plasma 6 und Openbox-Sitzung",
        listOf(
            "tigervnc", "xorg-xauth", "xorg-setxkbmap", "xorg-xrdb", "xorg-xsetroot", "dbus",
            "openbox", "tint2", "kded", "breeze", "breeze-icons", "ttf-dejavu",
            "dolphin", "konsole", "kate", "systemsettings",
            "plasma-desktop", "plasma-workspace", "kwin", "xorg-xwayland", "plasma-integration", "milou", "krunner", "libei", "gcc", "pkgconf",
        ),
    )

    /** Optionale lokale Audio-Brücke der Desktop-Sitzung (PulseAudio → FIFO → Android, ADR-047). */
    val DESKTOP_AUDIO = PackageProfile(
        "desktop-audio", "Desktop-Audio",
        listOf("pulseaudio", "libpulse"),
    )

    val ALL = listOf(ESSENTIALS, TERMINAL, DEVELOPMENT, DESKTOP, DESKTOP_AUDIO)

    private val PACKAGE = Regex("[a-z0-9@_+][a-z0-9@._+-]{0,99}")

    fun installScript(packages: List<String>): String {
        require(packages.isNotEmpty() && packages.all { PACKAGE.matches(it) }) { "invalid package list" }
        return "pacman -Syu --needed --noconfirm " + packages.joinToString(" ")
    }
}

/**
 * Was unter PRoot auf Android funktioniert und was nicht (ADR-023). Die
 * Angaben beruhen auf der Funktionsweise von PRoot (ptrace, keine Namespaces,
 * keine Kernelmodule, keine echten Rechte) – nicht auf Gerätetests.
 */
object PackageCompatibility {
    enum class Level { WORKS, LIMITED, UNSUPPORTED }

    data class Note(val level: Level, val text: String)

    private val notes = mapOf(
        "systemd" to Note(Level.UNSUPPORTED, "Kein Init-System: PRoot startet keinen PID 1; systemctl-Dienste laufen nicht."),
        "docker" to Note(Level.UNSUPPORTED, "Benötigt Namespaces, cgroups und Overlay-Mounts – unter PRoot und ohne Root nicht verfügbar."),
        "podman" to Note(Level.UNSUPPORTED, "Wie Docker: Namespaces/cgroups fehlen."),
        "flatpak" to Note(Level.UNSUPPORTED, "Benötigt Namespaces (bubblewrap)."),
        "discover" to Note(Level.UNSUPPORTED, "Braucht PackageKit (System-D-Bus + Root-Dienst) oder Flatpak – beides unter PRoot nicht nutzbar; Pakete mit pacman verwalten."),
        "packagekit" to Note(Level.UNSUPPORTED, "Benötigt den System-D-Bus und einen als root laufenden Dienst."),
        "plasma-desktop" to Note(Level.LIMITED, "Nur über die Plasma-Sitzung der App (aether-desktop, ADR-043): KWin virtuell mit Software-Rendering; auf dem Gerät ungetestet."),
        "plasma-meta" to Note(Level.LIMITED, "Installiert auch Dienste, die ohne systemd/Hardware nicht laufen (Netzwerk, Bluetooth, Drucker). Das Desktop-Profil installiert nur die nötigen Pakete."),
        "kwin" to Note(Level.LIMITED, "Nur virtuelles Backend mit nachgebildetem /dev/udmabuf (ADR-043); verschachtelte Backends und Screencast brauchen einen DRM-Render-Node (ADR-032)."),
        "tigervnc" to Note(Level.WORKS, "Xvnc als Display-Server der Desktop-Sitzung (nur Unix-Socket)."),
        "linux-aarch64" to Note(Level.UNSUPPORTED, "Kernel und Kernelmodule werden nie geladen; der Android-Kernel läuft weiter."),
        "dkms" to Note(Level.UNSUPPORTED, "Kernelmodule können nicht geladen werden."),
        "strace" to Note(Level.UNSUPPORTED, "ptrace ist bereits durch PRoot belegt."),
        "gdb" to Note(Level.LIMITED, "Debuggen über ptrace ist unter PRoot nur eingeschränkt möglich."),
        "sudo" to Note(Level.UNSUPPORTED, "setuid wird nicht ausgewertet; Root-Befehle in einer Root-Sitzung ausführen."),
        "openssh" to Note(Level.LIMITED, "ssh/scp/git über SSH funktionieren; sshd nur auf Ports ≥ 1024 (PRoot -p lenkt um), ohne Rechtetrennung."),
        "nodejs" to Note(Level.WORKS, "JIT benötigt anonymen ausführbaren Speicher – für Apps erlaubt."),
        "rust" to Note(Level.WORKS, "Funktioniert; Kompilieren unter PRoot ist durch ptrace-Overhead langsamer."),
        "gcc" to Note(Level.WORKS, "Funktioniert."),
        "python" to Note(Level.WORKS, "Funktioniert."),
        "git" to Note(Level.WORKS, "Funktioniert."),
        "base-devel" to Note(Level.LIMITED, "makepkg nur als normaler Benutzer; Installation des Ergebnisses als root (kein sudo)."),
        "fakeroot" to Note(Level.LIMITED, "Funktioniert meist; SysV-IPC wird von PRoot emuliert."),
    )

    fun noteFor(pkg: String): Note? = notes[pkg]
}
