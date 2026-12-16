# Technische Risiken und Alternativen

Bewertung: Wahrscheinlichkeit (W) und Auswirkung (A) jeweils niedrig/mittel/hoch.
Belege siehe [FEASIBILITY.md](FEASIBILITY.md).

| ID | Risiko | W | A | Gegenmaßnahme / Alternative |
|---|---|---|---|---|
| R-01 | Android verbietet künftig `mmap(PROT_EXEC)` von Dateien im App-Datenverzeichnis (heute nur `auditallow`) → PRoot-Loader funktioniert nicht mehr | mittel (mehrjährig) | **hoch** | `RuntimeBackend`-Abstraktion; Probe als Frühwarnung je Android-Version; Rückfallebene QEMU-System-Emulation (A-1); Notfall-Variante targetSdk 28 (A-4) |
| R-02 | Phantom Process Killer beendet Plasma-Prozesse (Limit 32 systemweit, CPU-Kill); Amazon blendet ggf. den Entwickleroptionen-Schalter aus | **hoch** ohne Schalter | **hoch** | Nutzerführung zu „Kindprozess-Beschränkungen deaktivieren“; Prozesszähler + Warnung; Desktop schlank halten (Dienste minimieren). Falls Schalter fehlt: optionaler In-App-Weg über *Wireless Debugging* auf dem Gerät selbst (kein PC, aber ADB-Protokoll) – widerspricht teilweise „kein ADB“, daher nur optional (O-01) |
| R-03 | App-seccomp-Filter blockiert Syscalls (SIGSYS), die glibc/KDE benötigen | mittel | mittel | PRoot fängt sie vorher ab und liefert `ENOSYS`/emuliert (`--sysvipc`); Probe misst die Liste |
| R-04 | Plasma ≥ 6.8 Wayland-only; KWin braucht EGL – verschachtelter Betrieb mit llvmpipe zu langsam oder fehlerhaft | mittel | hoch | Alternative KWin-`--virtual` + KRdp/VNC; leichterer Wayland-Compositor (labwc/sway) + Plasma-Apps als Zwischenschritt; reduzierte Auflösung/Skalierung |
| R-05 | Keine GPU-Beschleunigung auf Mali (kein Turnip, kein Panfrost) | **hoch** | mittel | llvmpipe; virglrenderer mit Android-GLES; langfristig Venus/Vulkan |
| R-06 | PRoot-Overhead macht pacman/Builds/Dateimanager träge | hoch | mittel | seccomp-beschleunigter Pfad; I/O-lastige Aufgaben bündeln; Messung in Phase 2 |
| R-07 | Arch Linux ARM ist volunteer-getragen; Pakete hinken x86-Arch hinterher, Mirrors unzuverlässig | mittel | mittel | Mirror-Auswahl; Paket-Snapshots; alternative Distribution als Backup (Debian/Fedora aarch64) dank generischem RootfsManager |
| R-08 | 16-KB-Speicherseiten auf dem Gerät brechen einzelne Arch-Pakete (fester `PAGE_SIZE=4096`) | niedrig–mittel | mittel | Probe misst `page_size`; betroffene Pakete identifizieren/neu bauen |
| R-09 | Android 16+ erzwingt Local Network Permission → Guest-Netzwerk ins LAN bricht ohne Berechtigung | mittel | niedrig | Berechtigung deklarieren/abfragen, sobald verpflichtend |
| R-10 | Android fängt Tastenkürzel (Meta, Alt+Tab, Suche) ab → Desktop-Kürzel unbrauchbar | hoch | mittel | Pointer Capture/Key-Handling testen; konfigurierbare Ersatzkürzel (O-06) |
| R-11 | Store-Richtlinien (Google Play: Ausführen heruntergeladenen Codes, `specialUse`-FGS) | mittel | niedrig | Primärvertrieb GitHub/F-Droid |
| R-12 | Speicherverbrauch / Flash-Verschleiß durch große RootFS | niedrig | niedrig | Anzeige, Backups, Bereinigung des pacman-Caches |
| R-13 | Amazon-spezifische Anpassungen (aggressives Energiemanagement, angepasste Entwickleroptionen) | mittel | mittel | Gerätetests ab Phase 1; dokumentierte Gerätehinweise |
| R-14 | Kein systemd → Dienste/Pakete, die systemd zwingend voraussetzen | hoch | niedrig–mittel | Eigener Sitzungsstarter (dbus, pipewire); betroffene Dienste dokumentieren |

## Alternativen zum PRoot-Ansatz

| ID | Alternative | Vorteile | Nachteile | Status |
|---|---|---|---|---|
| A-1 | **QEMU-System-Emulation** (aarch64-Gast, TCG, ohne KVM) | Echter Linux-Kernel, systemd, kein ptrace, keine W^X-Abhängigkeit für Gastcode (JIT in anonymem Speicher) | Ohne `/dev/kvm` sehr langsam (Faktor 5–20), Desktop kaum nutzbar | Rückfallebene |
| A-2 | **Android Virtualization Framework / „Linux Terminal“** (Android 15+, pKVM) | Nativ schnelle VM | Permission `MANAGE_VIRTUAL_MACHINE` ist `signature\|privileged\|development` → für Drittanbieter-Apps nicht nutzbar; Gerätesupport unklar | Nicht möglich (Stand 2026) |
| A-3 | **Unprivilegierte User-Namespaces** (bubblewrap-artig) | Kein ptrace-Overhead | Unter Android-App-seccomp/SELinux sehr wahrscheinlich blockiert | Probe misst `userns_unprivileged` |
| A-4 | **targetSdk 28** (Termux-F-Droid-Weg) | `execve()` aus Datenverzeichnis erlaubt, einfachste Integration | Veraltetes Verhalten, Installationsgrenzen künftiger Android-Versionen, keine Stores | Notfall-Build-Variante |
| A-5 | **LD_PRELOAD-Pfadübersetzung** (fakechroot-artig) | Schneller als ptrace | Funktioniert nicht mit statischen Binaries und direktem Syscall-Code; `execve` von Datenverzeichnis bleibt verboten | Verworfen als Hauptweg |
| A-6 | **Debian/Ubuntu statt Arch** | Größere Paketbasis, LTS | Nicht Projektziel | Nur als Backup-Distribution |
| A-7 | **Termux + proot-distro + Termux:X11** | Erprobt | Abhängigkeit von Termux – ausdrücklich nicht gewünscht | Ausgeschlossen (Referenz für Erfahrungswerte) |
