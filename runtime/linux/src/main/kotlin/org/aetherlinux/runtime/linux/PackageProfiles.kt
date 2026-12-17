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
     * Grafische Sitzung (Phase 4, ADR-030..032): TigerVNC als Display-Server,
     * Openbox + tint2, die geforderten KDE-Anwendungen mit Breeze. Bewusst ohne
     * plasma-desktop/plasma-workspace/kwin: Plasma 6.8 läuft ohne GPU-Render-Node
     * nicht (ADR-032) und würde nur Speicher belegen. Discover ist nicht enthalten
     * (PackageKit/Flatpak sind unter PRoot nicht nutzbar).
     */
    val DESKTOP = PackageProfile(
        "desktop", "KDE-Desktop (TigerVNC)",
        listOf(
            "tigervnc", "xorg-xauth", "xorg-setxkbmap", "xorg-xrdb", "xorg-xsetroot", "dbus",
            "openbox", "tint2", "kded", "breeze", "breeze-icons", "ttf-dejavu",
            "dolphin", "konsole", "kate", "systemsettings",
        ),
    )

    /** Optionale lokale Audio-Brücke der Desktop-Sitzung (PipeWire → FIFO → Android). */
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
        "plasma-desktop" to Note(Level.UNSUPPORTED, "Plasma 6.8 benötigt KWin, und KWin braucht ohne GPU-Render-Node unlösbar DRI3/GBM (ADR-032). Die Desktop-Sitzung nutzt Openbox + KDE-Anwendungen."),
        "plasma-meta" to Note(Level.UNSUPPORTED, "Siehe plasma-desktop."),
        "kwin" to Note(Level.UNSUPPORTED, "Verschachtelte Backends und Screencast benötigen einen DRM-Render-Node (ADR-032)."),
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
