package org.aetherlinux.runtime.linux.setup

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Installationsprofile des Einrichtungsassistenten (ADR-038). Jedes Profil
 * enthält alle Pakete des vorherigen. Alle Pakete stammen aus den offiziellen
 * Arch-Linux-ARM-Quellen; die Paketlisten sind mit
 * `tools/profile-sizes/profiles.json` und `profile-sizes.json` abgeglichen
 * (Unit-Test).
 */
enum class InstallProfile(
    val id: String,
    val title: String,
    val summary: String,
    /** Was der Benutzer bekommt (Anzeige im Assistenten). */
    val components: List<String>,
    /** Pakete, die zusätzlich zum Basis-RootFS installiert werden (kumulativ). */
    val packages: List<String>,
    /** Ehrliche Einschränkungen, die vor der Auswahl angezeigt werden. */
    val limitations: List<String>,
) {
    MINIMAL(
        id = "minimal",
        title = "Minimal",
        summary = "Arch Linux ARM mit Bash, pacman und grundlegenden Werkzeugen.",
        components = MINIMAL_COMPONENTS,
        packages = MINIMAL_PACKAGES,
        limitations = emptyList(),
    ),
    DEVELOPER(
        id = "developer",
        title = "Developer",
        summary = "Minimal plus Compiler, Sprachen und Terminal-Werkzeuge.",
        components = DEVELOPER_COMPONENTS,
        packages = DEVELOPER_PACKAGES,
        limitations = listOf(
            "sshd nur auf Ports ab 1024 und ohne Rechtetrennung (PRoot).",
            "Kompilieren ist unter PRoot durch ptrace-Overhead langsamer als nativ.",
        ),
    ),
    DESKTOP(
        id = "desktop",
        title = "KDE Plasma Desktop",
        summary = "Developer plus KDE-Anwendungen in einer grafischen Sitzung mit integriertem Desktop-Viewer.",
        components = DEVELOPER_COMPONENTS + listOf(
            "KDE Plasma 6 (KWin, Plasma-Shell, KRunner) mit Breeze Dark", "Dolphin", "Konsole", "Kate", "Systemeinstellungen",
            "Openbox-Sitzung mit TigerVNC als einfache Alternative", "Integrierter Desktop-Viewer der App",
        ),
        packages = DEVELOPER_PACKAGES + listOf(
            "tigervnc", "xorg-xauth", "xorg-setxkbmap", "xorg-xrdb", "xorg-xsetroot", "dbus",
            "openbox", "tint2", "kded", "breeze", "breeze-icons", "ttf-dejavu",
            "dolphin", "konsole", "kate", "systemsettings",
            "plasma-desktop", "plasma-workspace", "kwin", "xorg-xwayland", "plasma-integration", "milou", "krunner", "libei",
        ),
        limitations = listOf(
            "KDE Plasma 6 läuft mit KWin im virtuellen Wayland-Modus und Software-Rendering; /dev/udmabuf wird dafür " +
                "nachgebildet (ADR-043). Auf echter Android-Hardware noch nicht getestet; Openbox bleibt als einfache Sitzung wählbar.",
            "Eine Plasma-Sitzung hat rund 30 Prozesse; Android beendet ab 32 Kindprozessen einer App Prozesse " +
                "(Phantom-Prozess-Grenze), sofern sie nicht in den Entwickleroptionen abgeschaltet ist.",
            "Keine Hardware-Grafikbeschleunigung: Darstellung per Software (llvmpipe).",
            "Discover/PackageKit und Flatpak sind nicht nutzbar – Pakete mit pacman verwalten.",
        ),
    ),
    ;

    /** Echte Prüfungen nach der Installation (Schritt „Linux-Umgebung überprüfen“). */
    val verificationChecks: List<VerificationCheck>
        get() = buildList {
            add(VerificationCheck("arch", "CPU-Architektur im Gast", "m=\$(uname -m); echo \"\$m\"; [ \"\$m\" = aarch64 ]"))
            add(VerificationCheck("os-release", "Distribution", "grep -E '^(ID|PRETTY_NAME)=' /etc/os-release && grep -qx 'ID=archarm' /etc/os-release"))
            add(VerificationCheck("pacman", "pacman und Datenbank", "pacman --version | sed -n 2p; pacman -Q bash pacman filesystem"))
            add(VerificationCheck("keyring", "Signaturschlüssel", "pacman-key --list-keys 2>/dev/null | grep -c '^uid' | { read n; echo \"\$n\"; [ \"\$n\" -gt 0 ]; }"))
            add(VerificationCheck("packages", "Profilpakete installiert (${packages.size})", "missing=\$(pacman -T ${packages.joinToString(" ")}); if [ -n \"\$missing\" ]; then echo \"fehlt: \$missing\"; exit 1; fi; echo ok", 2.minutes))
            add(VerificationCheck("tools", "Werkzeuge ausführbar", toolScript))
            add(VerificationCheck("write", "Schreibzugriff im RootFS", "f=/var/tmp/.aether-verify-\$\$; echo ok > \"\$f\" && cat \"\$f\" && rm -f \"\$f\""))
        }

    private val toolScript: String
        get() = when (this) {
            MINIMAL -> "set -e; bash --version | head -n1; nano --version | head -n1; htop --version | head -n1; wget --version | head -n1"
            DEVELOPER -> DEVELOPER_TOOLS
            DESKTOP -> "$DEVELOPER_TOOLS; for c in kwin_wayland_wrapper startplasma-wayland plasmashell Xwayland Xvnc openbox tint2 " +
                "dbus-daemon dolphin konsole kate systemsettings; do command -v \"\$c\"; done"
        }

    companion object {
        private const val DEVELOPER_TOOLS =
            "set -e; git --version; python3 --version; node --version; gcc --version | head -n1; rustc --version; " +
                "cargo --version; ssh -V 2>&1; nvim --version | head -n1; tmux -V"

        fun of(id: String): InstallProfile? = entries.firstOrNull { it.id == id }
    }
}

private val MINIMAL_COMPONENTS = listOf("Arch Linux ARM (aarch64)", "Bash", "pacman", "Grundlegende Linux-Werkzeuge")
private val MINIMAL_PACKAGES = listOf("nano", "less", "which", "tar", "gzip", "unzip", "wget", "htop")
private val DEVELOPER_COMPONENTS = MINIMAL_COMPONENTS + listOf("Git", "Python", "Node.js", "GCC", "Rust", "OpenSSH", "Neovim", "Tmux")
private val DEVELOPER_PACKAGES = MINIMAL_PACKAGES + listOf(
    "base-devel", "git", "python", "python-pip", "nodejs", "npm", "gcc", "make", "rust", "openssh", "neovim", "tmux",
)

/** Eine Prüfung im Gast; Exit-Code 0 = bestanden. */
data class VerificationCheck(val id: String, val title: String, val script: String, val timeout: Duration = 1.minutes)
