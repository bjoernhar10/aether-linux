# Technischer Abschluss-Audit für 0.1.0-alpha.1

Stand: 2026-12-17. Ziel: eine erste tatsächlich nutzbare Alpha für das Amazon Alexa Tablet 12 Pro
(Android 16, ARM64). Grundlage: Code-Durchsicht aller Module, vollständiger Build mit Tests und
Lint, Host-E2E-Suiten gegen echtes Arch Linux ARM, Prüfung der Android-16-Vorgaben.

**Bewertungsskala:** *bereit* = Code vollständig, auf dem Host nachgewiesen, keine bekannten
kritischen Fehler · *bereit mit Einschränkung* = nutzbar, aber mit dokumentierter Grenze ·
*unbestätigt* = hängt von Gerätetests ab, die noch nie stattfanden.

> Gesamturteil: **Die Software ist auf dem Host vollständig nachgewiesen; ob sie auf dem Tablet
> läuft, ist unbestätigt.** Der wichtigste offene Punkt ist nicht ein Codefehler, sondern die
> Frage, ob Android 16 / Fire OS PRoot (ptrace + Ausführen aus `nativeLibraryDir`) zulässt. Der
> [Hardware-Testplan](HARDWARE-TESTPLAN.md) klärt das in Block A.

## Ergebnis nach Bereich

| Bereich | Bewertung | Befund |
|---|---|---|
| Architektur | bereit | 17 Gradle-Module mit klaren Grenzen (UI, Runtime-API, PRoot, Prozesse, RootFS, Instanzen, Backup, Desktop, Terminal), manuelle DI (ADR-012), 42 ADRs. Ungenutzter Code entfernt (siehe unten) |
| Android-16-Kompatibilität | unbestätigt | targetSdk 36, compileSdk 37: Edge-to-Edge mit `safeDrawing`-Insets, Zurück-Geste über Compose-`BackHandler` (Predictive Back ohne `onBackPressed`/`KEYCODE_BACK`-Abhängigkeit), Activity frei skalierbar (Android 16 ignoriert Ausrichtungssperren auf Tablets), Foreground Service `specialUse` mit Begründung, `POST_NOTIFICATIONS` wird erfragt, `PendingIntent` immutable, 16-KB-Seitenausrichtung der `.so`. Ausführung selbst nie auf Android 16 erprobt |
| ARM64-Kompatibilität | bereit | Nur `arm64-v8a`, in CI geprüft; Gastprogramme aarch64 (unter qemu nachgewiesen); `libproot.so` mit NDK r30 für arm64 gebaut, 16-KB-ELF-Ausrichtung |
| PRoot | bereit mit Einschränkung | Aus Quelltext gebaut (Termux-Fork + Patches 0001/0002), `--kill-on-exit`, `--loopback-bind`, `--link2symlink`; reproduzierbar. E2E mit neu gebautem PRoot bestanden. Grenzen: keine Sandbox, Geschwindigkeit, kein setuid. Unter Android-SELinux/seccomp unbestätigt |
| Arch Linux ARM | bereit | Offizielles RootFS, OpenPGP-Prüfung gegen festen Schlüssel, sicheres Entpacken, frische Installation in 4 min 26 s (Host). Schlüsselrotation erfordert App-Update (O-13) |
| pacman | bereit | pacman 7.1.0 mit `DisableSandbox*`, ohne `CheckSpace`/`DownloadUser`; `-Syu`, Paketinstallation, AUR ohne sudo nachgewiesen |
| Terminal | bereit | Termux-Engine, echtes PTY, Farben/UTF-8/Resize, Tabs/Split, htop/tmux/Neovim/zsh/fish nachgewiesen |
| Physische Tastatur | unbestätigt | Tastenübersetzung, QWERTZ/AltGr/Tote Tasten, Kürzel getestet (JVM + gegen echtes TigerVNC). Welche Kürzel Fire OS abfängt, ist offen (O-06) |
| KDE Plasma | bereit mit Einschränkung | **Plasma-Shell und KWin laufen unter PRoot nicht** (GPU-Render-Node nötig, ADR-032). Geliefert: Openbox + tint2 + Dolphin/Konsole/Kate/Systemeinstellungen, E2E bestanden |
| Integrierter Desktop-Viewer | bereit | Eigener RFB-Client (RFC 6143), Grenzprüfungen gegen fehlerhafte Serverdaten, Unix-Socket mit Zufallspasswort, Zwischenablage, Audio; E2E 5/5 |
| Instanzverwaltung | bereit | Anlegen, Umbenennen, Starten/Stoppen inkl. gelöster Daemons, Löschen mit Bestätigung, Konfiguration, Autostart |
| Dateiverwaltung | bereit mit Einschränkung | Gast-Dateisystem, Vorschau, Umbenennen, Löschen mit Bestätigung, Import/Export über SAF (JVM-Tests). Android-Dateianbieter unbestätigt |
| Einrichtungsassistent | bereit | 15 Schritte, drei Profile, Speicherbedarf, Fortsetzen nach Abbruch, Reset mit Bestätigung; Pipeline auf dem Host echt ausgeführt |
| Sicherheit | bereit mit Einschränkung | Keine Root-/ADB-Abhängigkeit, keine offenen Ports, Loopback-Standard, sichere Archive, keine Geheimnisse im Repository (Historie geprüft), keine Telemetrie. PRoot ist keine Sandbox (ADR-040) |
| Performance | unbestätigt | Profile (ADR-041) und sparsame Defaults vorhanden; keine Messung auf dem Gerät. Software-Rendering |
| Backup-System | bereit | Format mit Manifest-Obergrenzen und SHA-256, Wiederherstellung erst nach Prüfung, E2E mit 5,1 GiB bestanden |
| UI und UX | bereit mit Einschränkung | OLED-Designsystem, adaptive Navigation, Tastaturbedienung; nur Deutsch (O-19); auf echtem Bildschirm unbestätigt |
| Build-System | bereit | Reproduzierbar (lokal ↔ GitHub-Runner bytegleich), CI grün, Release nur als Entwurf, optionale Signatur über Secrets |
| Dokumentation | bereit | README, Benutzeranleitung, CONTRIBUTING, CHANGELOG, ARCHITECTURE, SECURITY, TESTING, Release-Dokument, Hardware-Testplan |
| Open-Source-Lizenzen | bereit | GPL-3.0 für die APK (Termux GPL-3.0-only), PRoot GPL-2.0+ als eigenes Programm, VNC-Client eigener Code; Lizenztexte in der APK, `LicenseAssetsTest` |

## In diesem Audit behoben bzw. ergänzt

| Nr. | Art | Änderung |
|---|---|---|
| A-1 | kritisch für die Alpha | **Keine Fehlerdiagnose ohne ADB möglich:** Abstürze und Fehler aus Hintergrundaufgaben landeten nur im Android-Log, das ohne ADB nicht lesbar ist. Neu: `CrashLog` (Absturzberichte, `errors.log`) und *Einstellungen → Diagnosebericht* (Export über den Dateidialog), mit Schwärzung und ohne Instanz-Konfiguration. Unit-Tests: `DiagnosticsTest` (6 Fälle) |
| A-2 | Versionierung | `0.1.0-alpha.1`, versionCode 3 (höher als frühere Test-Builds mit 2, damit ein Update möglich bleibt) |
| A-3 | ungenutzter Code | entfernt: `Logger`/`NoOpLogger` (nirgends verwendet), `DesktopIcon`, `LinuxManager.createAndInstall`, `SessionManager.runningCount`, `GuestUsers.deleteUserScript`, `AurSupport.REQUIRED_PACKAGES`, `GuestFileSystem.Entry.isHidden`, `HomeUiState.runtimeAvailability` (inkl. unnötiger Verfügbarkeitsprüfung beim Start) |

Keine weiteren kritischen Fehler gefunden. Geprüft wurden u. a.: `!!`-Stellen (zwei, beide
abgesichert), Foreground-Service-Start aus dem Hintergrund (abgefangen), Insets, Zurück-Navigation,
PendingIntent-Flags, Berechtigungen, Lint (27 Hinweise, alle bekannt, überwiegend im Termux-Code).

## Bewusst nicht geändert

- **Abhängigkeiten:** Alle Maven-Bibliotheken werden verwendet (geprüft je Modul). `material-icons-core`
  wird in acht Dateien genutzt; im Release-Build entfernt R8 ungenutzte Symbole. `core:common`
  ist ein kleines Modul (Dispatcher, Byte-Formatierung), das mehrere Module per `api` weiterreichen;
  ein Umbau brächte keinen messbaren Nutzen.
- **Ressourcen:** Alle Strings, Drawables, Farben und die Schrift sind referenziert (geprüft).
- **Compose-Vorschauen** (`@Preview`) bleiben: Entwicklungshilfe, im Release-Build durch R8 entfernt.
- **Runtime-Diagnose** (`aether-probe`) bleibt: sie ist der schnellste Gerätetest für die
  PRoot-Voraussetzungen (Testplan A6).

## Nachweise

- Vollständiger Build: `clean assembleDebug assembleRelease test lint assembleDebugAndroidTest`
  erfolgreich, 404 Tests, 9 übersprungen (Host-E2E ohne Parameter), 0 Fehler; Lint 27 bekannte
  Hinweise.
- Host-E2E mit PRoot aus dem aktuellen Stand: siehe [TESTLOG T-45](TESTLOG.md).
- APK-Prüfung: siehe [Release-Dokument](releases/0.1.0-alpha.1.md).
