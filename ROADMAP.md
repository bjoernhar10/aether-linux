# Roadmap – Aether Linux

Jede Phase endet mit einem **Gate**: messbaren Kriterien, die auf dem Zielgerät
(Alexa Tablet 12 Pro, Android 16) erfüllt sein müssen, bevor die nächste Phase beginnt.
Scheitert ein Gate, greifen die Alternativen aus [docs/RISKS.md](docs/RISKS.md).

## Phase 0 – Machbarkeit & Grundlagen ✅ (abgeschlossen)

- [x] Repository analysiert (leer bis auf LICENSE GPLv3) und initialisiert
- [x] Recherche: Sandbox, SELinux, W^X, ptrace, Prozesse, Android 16, ARM64, RootFS
- [x] README, ARCHITECTURE, ROADMAP, FEASIBILITY, RISKS, DECISIONS, OPEN-ISSUES, TESTLOG
- [x] `tools/probe`: Machbarkeits-Sonde, getestet auf x86_64 und aarch64 (qemu-user)

## Phase 1 – Android-Grundgerüst & Messung auf dem Gerät 🔶 (Code fertig, Gate G1 offen)

- [x] Gradle-/Kotlin-Projekt (minSdk 29, targetSdk 36, compileSdk 37.2, nur arm64-v8a),
      Kotlin DSL, Version Catalog, Convention-Plugins
- [x] Modulare Architektur (13 Module, siehe ARCHITECTURE.md §8)
- [x] Jetpack Compose + Material 3, MVVM mit StateFlow, manuelle DI
- [x] `aether-probe` per NDK/CMake als `libaetherprobe.so` gebaut und in die APK gepackt
      (PIE, AArch64, 16-KB-Ausrichtung, `extractNativeLibs=true`)
- [x] Runtime-Prototyp: Paketierungsprüfung (ELF-Kopf), Start aus `nativeLibraryDir`,
      Messlauf, Ergebnis anzeigen/teilen (kein automatischer Upload)
- [x] Gerätekompatibilitätsprüfung inkl. Hinweis auf Kindprozess-Beschränkung
- [x] CI-Workflow (GitHub Actions): Build, Unit-Tests, Lint, Probe
- [ ] Instrumentierungstest `NativeProbeInstrumentedTest` auf dem Tablet ausführen
- [ ] Ergebnisse vom Tablet in TESTLOG eintragen

**Gate G1:** Auf dem Tablet gilt `wx_execve_writable=denied`, `wx_mmap_exec_writable=ok`,
Start aus `nativeLibraryDir` ok, `ptrace_syscall_trace=ok`. Seitengröße und
seccomp-Ergebnisse sind dokumentiert (TESTLOG).

## Phase 2 – PRoot-Integration

- PRoot (Termux-Fork) + talloc mit NDK bauen → `libproot.so`, `libproot-loader.so`
- `ProotBackend` + `RuntimeBackend`-Interface
- Test mit minimalem statischem aarch64-RootFS (z. B. busybox) aus App-Assets
- Messung: Syscall-Overhead, Verhalten bei blockierten Syscalls (`clone3`, `rseq`, `shmget`)

**Gate G2:** Interaktive Shell in Minimal-RootFS, `fork`/`exec`/Pipes/Signale funktionieren,
App-Neustart und Sitzungsende ohne Zombie-Prozesse.

## Phase 3 – Arch Linux ARM Bootstrap + Terminal

- `RootfsManager`: Download (Nutzeraktion), Signaturprüfung, Entpacken (Hardlinks,
  Eigentümer-Metadaten), Erst-Einrichtung (`pacman-key`, `pacman.conf`, Locale, Nutzer)
- Ersatzdateien für `/proc`, `resolv.conf`-Bridge
- Terminal-Ansicht (terminal-view), Hardware-Tastatur, Mehrfach-Sitzungen

**Gate G3:** `pacman -Syu` und `pacman -S base-devel` laufen fehlerfrei; `makepkg` baut
ein kleines Paket; Sitzung überlebt 1 h im Hintergrund (Foreground Service).

## Phase 4 – Sitzungs- und Prozessmanagement

- `SessionService` (FGS `specialUse`), Benachrichtigung, sauberes Beenden
- `ProcessSupervisor`: Prozesszählung, Phantom-Limit-Warnung, Logs
- Speicher: Backup/Restore des RootFS, Reparatur, Löschen
- Dateifreigabe über Storage Access Framework

**Gate G4:** 50+ Linux-Prozesse laufen 1 h stabil (mit deaktivierter
Kindprozess-Beschränkung); ohne Deaktivierung erscheint eine verständliche Warnung.

## Phase 5 – Grafischer Desktop (KDE Plasma)

- X11-Display-Server in der App (Basis Termux:X11-Code), Rendering in `Surface`
- Eingabe: Tastatur (Scancodes, Layouts), Maus mit Pointer Capture, Scrollen, Touch
- `kwin_wayland --x11-display` verschachtelt, Xwayland, `plasmashell`, dbus-Sitzungsbus
- llvmpipe-Rendering, dynamische Auflösung bei Fenstergrößenänderung

**Gate G5:** Plasma-Desktop startet in < 60 s, Dolphin/Konsole/Kate nutzbar,
Fenster verschieben ≥ 20 fps bei 1920×1260 (Skalierung), Tastatur/Maus vollständig.

## Phase 6 – Integration & Leistung

- Audio (PipeWire/Pulse → AAudio), Zwischenablage, Benachrichtigungen
- GPU-Beschleunigung über virglrenderer (Android-GLES-Backend)
- Leistungsprofiling (PRoot-seccomp-Pfad, I/O)

**Gate G6:** Ton in Firefox/VLC, Copy-&-Paste in beide Richtungen, messbarer
Grafikgewinn gegenüber llvmpipe.

## Phase 7 – Härtung & Veröffentlichung

- Reproduzierbare Builds, Signatur, F-Droid-Metadaten
- Fehlerberichte nur lokal/teilbar (keine Telemetrie)
- Dokumentation für Endnutzer, Übersetzungen (DE/EN)
- Prüfung der Store-Richtlinien (Google Play/Amazon Appstore) – optional

**Gate G7:** Release 1.0 auf GitHub + F-Droid.

## Querschnitt / Daueraufgaben

- Jede neue Android-Version gegen `tools/probe` testen (Frühwarnsystem für W^X/SELinux-Änderungen)
- `QemuBackend`-Prototyp als Rückfallebene, falls R-01 eintritt
