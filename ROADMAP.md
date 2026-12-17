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

## Phase 2 – Linux-Runtime: PRoot + Arch Linux ARM + Terminal 🔶 (Code fertig, auf Host geprüft, Gates G2/G3 auf dem Gerät offen)

Umfasst die ursprünglichen Phasen 2 und 3 sowie Teile von Phase 4.

- [x] PRoot (Termux-Fork) + talloc aus Quelltext mit NDK → `libproot.so`, `libproot-loader.so` (ADR-017)
- [x] `ProotRuntime` mit Bindings, root/`--change-id`, `--kill-on-exit` (ADR-022)
- [x] RootFS: HTTPS-Download mit Fortsetzung, OpenPGP-Prüfung (ADR-018), sichere Extraktion (ADR-019)
- [x] Konfiguration: pacman ohne Sandbox, HTTPS-Spiegel, DNS aus Android, nsswitch (ADR-020)
- [x] Ersteinrichtung: Keyring, Kernel-Pakete entfernen, `pacman -Syu`, Benutzer
- [x] Terminal: eigener Emulator, PTY über JNI, Tabs, Hardware-Tastatur (ADR-024/025; in Phase 3 ersetzt durch ADR-027)
- [x] Foreground Service `specialUse` für Installation und Sitzungen (ADR-026)
- [x] Selbsttest in der App, Entwicklerwerkzeug-Profil, AUR-Vorbereitung (ADR-021)
- [x] Host-E2E-Test mit echtem RootFS (qemu-user), CI-Rauchtest von PRoot
- [ ] Alles auf dem Tablet ausführen; Blocker dokumentieren (O-16, O-21)
- [ ] Messung: Syscall-Overhead, Verhalten bei blockierten Syscalls (`clone3`, `rseq`)

**Gate G2:** Interaktive Shell im Arch-RootFS auf dem Tablet, `fork`/`exec`/Pipes/Signale
funktionieren, App-Neustart und Sitzungsende ohne Zombie-Prozesse.

**Gate G3:** `pacman -Syu` und `pacman -S base-devel` laufen fehlerfrei; `makepkg` baut
ein kleines Paket; Sitzung überlebt 1 h im Hintergrund (Foreground Service).

## Phase 3 – Vollständiger Terminal-Emulator 🔶 (Code fertig, auf Host geprüft, Gate G3T auf dem Gerät offen)

- [x] Termux-Terminal-Engine (terminal-emulator + terminal-view) aus Quelltext eingebunden (ADR-027)
- [x] Echtes PTY (`termux.c`), Sitzungen an der Arch-Runtime (PRoot), Lebenszyklus SIGHUP → SIGKILL
- [x] xterm-256color, 256 Farben, True Color, UTF-8/breite Zeichen, Scrollback, Resize (SIGWINCH)
- [x] Textauswahl, Kopieren/Einfügen, Maus (Rad, Kontextmenü, Reporting)
- [x] Tabs, parallele Sitzungen, Teilung nebeneinander/untereinander, Layout überlebt Navigation
- [x] Physische Tastatur inkl. QWERTZ, Tastenkürzel, keine automatische Bildschirmtastatur (ADR-028)
- [x] Schriftgröße, Nerd Font mitgeliefert, eigene Schrift importierbar (ADR-029)
- [x] Login-Shell bash/zsh/fish wählbar, Profil „Terminal-Werkzeuge“ (tmux, neovim, htop, zsh, fish)
- [x] Host-E2E: echtes PTY + Emulator mit bash, zsh, fish, htop, tmux, Neovim im Arch-Gast (T-30)
- [ ] Auf dem Tablet: Tastatur (QWERTZ, Meta-Taste, AltGr), Eingabelatenz, IME-Verhalten (O-30, O-31)

**Gate G3T:** Auf dem Tablet mit Tastatur: htop, tmux (Teilung, Maus) und Neovim bedienbar,
Eingabe ohne spürbare Verzögerung, keine Bildschirmtastatur bei angeschlossener Tastatur,
Sitzungen überleben App-Wechsel und Bildschirmdrehung.

## Phase 4 – Sitzungs-, Prozess- und Instanzverwaltung 🔶 (Instanzverwaltung fertig, auf Host geprüft; Gate G4 offen)

- [x] Foreground Service, Benachrichtigung, sauberes Beenden (in Phase 2 vorgezogen)
- [x] Prozesszählung über `/proc` (in Phase 2 vorgezogen); Warnung bei Annäherung ans Limit offen
- [x] Instanzen anlegen, umbenennen, starten, stoppen, neu starten, löschen (ADR-034)
- [x] Prozesse je Instanz finden (auch gelöste Daemons), Speicher (PSS) anzeigen, kontrolliert beenden
- [x] Laufende Sitzungen je Instanz (Terminals, Desktop, Autostart); Terminal und KDE Plasma aus der Instanz starten/stoppen
- [x] Distribution und Architektur aus dem RootFS; Speicherbelegung; Instanzkonfiguration (Hostname, Locale, Zeitzone, DNS, Umgebung, Autostart)
- [x] Sicherung erstellen, prüfen, exportieren, importieren, wiederherstellen (Storage Access Framework),
      Fortschritt, Integritätsprüfung (SHA-256), Rücksicherung bei Fehlern (ADR-035)
- [x] Weitere Distributionen vorbereitet (Debian, Ubuntu, Fedora, Alpine – noch nicht installierbar, ADR-033)
- [ ] Auf dem Gerät: Signale an PRoot-Prozesse, SAF-Anbieter (Downloads, USB, Cloud), Dauer großer Sicherungen (O-41, O-42)
- [ ] Reparatur einer Instanz (z. B. `pacman -Dk`/Keyring neu), Paket-Cache leeren (O-24)
- [ ] Dateifreigabe (SAF-Verzeichnisse als Bind-Mounts in den Gast)
- [ ] Debian/Ubuntu/Fedora/Alpine installierbar machen (Quelle, Prüfkette, Ersteinrichtung)

**Gate G4:** 50+ Linux-Prozesse laufen 1 h stabil (mit deaktivierter
Kindprozess-Beschränkung); ohne Deaktivierung erscheint eine verständliche Warnung.

## Phase 5 – Grafischer Desktop (KDE) 🔶 (vorgezogen; Code fertig, auf Host geprüft, Gate G5 auf dem Gerät offen)

- [x] Display-Backend untersucht (ADR-032): Plasma 6.8 ohne X11-Sitzung; KWin verschachtelt und
      `--virtual` mit Screencast brauchen einen DRM-Render-Node → keine Plasma-Shell unter Android
- [x] TigerVNC (Xvnc) nur über Unix-Socket, zufälliges Passwort, X11 ohne TCP/abstrakten Socket,
      PRoot `--loopback-bind` (ADR-030)
- [x] Integrierter RFB-Client: Raw/CopyRect/ZRLE, dynamische Auflösung, Cursor, Zwischenablage UTF-8
- [x] Sitzung: D-Bus ohne systemd, Openbox, tint2, kded6, Dolphin, Konsole, Kate, Systemeinstellungen;
      Start, Stopp (alle Prozesse enden), Neustart; automatische Paketinstallation
- [x] Viewer: Vollbild, DPI-Skalierung, Touch (direkt/Trackpad), Maus, Touchpad-Gesten,
      physische Tastatur mit deutschem QWERTZ (ADR-031)
- [x] Optionale Audio-Brücke (PulseAudio → FIFO → AudioTrack)
- [ ] Gerätetest (Tablet), Leistung messen; KDE Discover bleibt inkompatibel

**Gate G5:** Desktop startet auf dem Tablet in < 60 s, Dolphin/Konsole/Kate nutzbar,
Fenster verschieben flüssig bei 1920×1200, Tastatur/Maus/Touch vollständig, Stopp beendet alle Prozesse.

## Oberfläche 🔶 (Code fertig, auf der JVM in mehreren Fenstergrößen geprüft; Gerät offen)

- Monochromes OLED-Designsystem, sechs Bereiche, adaptive Navigation (ADR-036)
- Übersicht mit echten Werten, Dateiverwaltung im Gast-Dateisystem (ADR-037)
- Tastatur (Strg+Alt+1…6, Tab-Fokus), Maus/Trackpad (Zeiger, Rechtsklick), Split-Screen

**Gate GUI:** Auf dem Tablet in Hoch- und Querformat, im Split-Screen und mit Tastatur-Hülle
und Touchpad bedienbar; alle Bereiche ohne abgeschnittene Inhalte; Strg+Alt+1…6 funktioniert
auch im Terminal und im Desktop.

## Einrichtungsassistent 🔶 (Code fertig, Pipeline auf dem Host mit echtem Arch Linux ARM geprüft; Gerät offen)

- 15 Schritte, drei Profile, Speicherbedarf aus den Paketdatenbanken mit Nachmessung im Gast
  (ADR-038/039)
- Persistenter Stand (`setup.json`, `setup.log`): Abbrechen, Wiederholen, Fortsetzen, Zurücksetzen;
  eine unvollständige Installation wird nie als bereit angezeigt

**Gate Setup:** Auf dem Tablet jedes Profil frisch installiert; Abbruch und Fortsetzen während
Download und Paketinstallation; Neustart der App mitten in der Installation (O-51).

## Phase 6 – Integration & Leistung

- ~~Audio, Zwischenablage~~ (Desktop: erledigt in Phase 5), Benachrichtigungen
- GPU-Beschleunigung über virglrenderer (Android-GLES-Backend)
- Leistungsprofiling (PRoot-seccomp-Pfad, I/O)

**Gate G6:** Ton in Firefox/VLC, Copy-&-Paste in beide Richtungen, messbarer
Grafikgewinn gegenüber llvmpipe.

## Phase 7 – Härtung & Veröffentlichung 🔶 (Build- und Release-System fertig, 0.1.0-alpha.1 gebaut, nicht veröffentlicht)

- ~~Erste Alpha 0.1.0-alpha.1~~ (Debug-APK, Release-Dokument, Hardware-Testplan ohne ADB,
  Diagnosebericht in der App, Abschluss-Audit `docs/AUDIT-ALPHA.md`)

- ~~Reproduzierbare Builds~~ (erledigt, ADR-042), ~~Signatur über GitHub Secrets~~ (erledigt,
  optional; Schlüssel muss der Maintainer erzeugen), ~~CI und Release-Entwürfe~~ (erledigt),
  F-Droid-Metadaten (offen)
- ~~Benutzeranleitung (Englisch)~~ (erledigt: `docs/USER-GUIDE.md`), `CONTRIBUTING.md`, `CHANGELOG.md`
- ~~Fehlerberichte nur lokal/teilbar (keine Telemetrie)~~ (erledigt: Diagnosebericht)
- Übersetzung der App-Oberfläche (DE/EN, O-19)
- Prüfung der Store-Richtlinien (Google Play/Amazon Appstore) – optional

**Gate G7:** Release 1.0 auf GitHub + F-Droid.

## Querschnitt / Daueraufgaben

- Jede neue Android-Version gegen `tools/probe` testen (Frühwarnsystem für W^X/SELinux-Änderungen)
- `QemuBackend`-Prototyp als Rückfallebene, falls R-01 eintritt
