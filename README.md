# Aether Linux

**Arch Linux ARM mit KDE Plasma als normale Android-App – ohne Root, ohne ADB, ohne Termux.**

Aether Linux ist eine eigenständige Open-Source-Android-App (GPLv3) und soll eine
Alternative zu UserLAnd und Termux werden. Ziel ist ein vollwertiger
Arch-Linux-ARM-Desktop (KDE Plasma) auf Tablets mit physischer Tastatur und Maus.

> **Projektstatus: Linux-Runtime, Terminal, Desktop (KDE-Anwendungen) und Instanzverwaltung mit Sicherungen – auf einem Linux-Host geprüft, nicht auf dem Gerät.**
> Die App installiert das offizielle Arch-Linux-ARM-RootFS (HTTPS, OpenPGP-geprüft),
> richtet pacman ein und öffnet Bash-Terminals unter PRoot – als root oder als
> Linux-Benutzer. PRoot und talloc werden aus Quelltext mit dem NDK gebaut.
> **Geprüft** ist die komplette Kette auf einem Linux-Host mit qemu-user
> (Installation, `pacman -Syu`, Paketinstallation, git/Python/Node.js/GCC/Rust/OpenSSH,
> AUR-Build, Persistenz – siehe [docs/TESTLOG.md](docs/TESTLOG.md)).
> **Nicht geprüft** ist sie auf dem Tablet bzw. unter Android 16: Es stand kein Gerät
> und kein ARM-Emulator zur Verfügung (O-16). Ob Android die PRoot-Ausführung auf dem
> Gerät zulässt, ist deshalb noch offen – siehe [Grenzen](#grenzen).

## Ziele

| Ziel | Festlegung |
|---|---|
| Zielgerät (Referenz) | Amazon Alexa Tablet 12 Pro (2026), MediaTek Dimensity 8400, Mali-G720, Android 16 (API 36) |
| Architektur | ARM64 / AArch64 ausschließlich (der Dimensity 8400 hat keine AArch32-Unterstützung) |
| Rechte | Kein Root, kein entsperrter Bootloader, kein ADB für den Betrieb |
| Abhängigkeiten | Keine Abhängigkeit von Termux oder dessen Paketen |
| Distribution | Offizielles Arch-Linux-ARM-RootFS (`aarch64`) |
| Desktop | KDE Plasma (ab 6.8 nur noch Wayland – siehe [ARCHITECTURE.md](ARCHITECTURE.md)) |
| Eingabe | Physische Tastatur und Maus/Touchpad als Primäreingabe |
| Ethik | Keine Werbung, keine Abonnements, keine Telemetrie, keine Netzwerkzugriffe ohne Nutzeraktion |

## Kernidee in einem Absatz

Android verbietet Apps (targetSdk ≥ 29), Programme aus ihrem beschreibbaren
Datenverzeichnis per `execve()` zu starten (W^X). Erlaubt bleiben aber
(a) das Starten von Programmen aus dem schreibgeschützten Bibliotheksverzeichnis
der APK und (b) das Einblenden (`mmap PROT_EXEC`) von Dateien aus dem
Datenverzeichnis sowie (c) `ptrace` auf eigene Kindprozesse. Aether Linux liefert
deshalb PRoot und dessen ELF-Loader als `lib*.so` in der APK aus. PRoot fängt jeden
`execve()` der Linux-Programme ab und lässt sie über den Loader starten – so laufen
die unveränderten Arch-Binaries, ohne dass Android einen direkten `execve()` auf
eine beschreibbare Datei sieht. Details und Belege: [docs/FEASIBILITY.md](docs/FEASIBILITY.md).

## Was funktioniert (Phase 2, 3, Desktop und Instanzverwaltung)

- Einrichtungsassistent ohne Terminal-Befehle (ADR-038): 15 Schritte von der Geräteprüfung
  (Android, CPU, PRoot, Speicher) über die Profilwahl – Minimal, Developer oder
  KDE-Desktop (KDE-Anwendungen mit Openbox; ohne Plasma-Shell, ADR-032) – bis zur Überprüfung der
  Linux-Umgebung im Gast. Er zeigt den Speicherbedarf aus den Paketdatenbanken (ADR-039),
  Fortschritt, Download-Geschwindigkeit und das Protokoll und speichert den Stand dauerhaft. Eine
  Installation lässt sich abbrechen, wiederholen, fortsetzen und nach Bestätigung zurücksetzen.
- Installation: Download (Fortsetzung, Spiegel-Ausweichen), OpenPGP-Signaturprüfung,
  sicheres Entpacken, Konfiguration, pacman-Einrichtung (Keyring, `pacman -Syu`), Benutzer
- Terminal (Phase 3, Termux-Engine): echtes PTY, xterm-256color mit 256 Farben und
  True Color, UTF-8/Unicode inkl. breiter Zeichen, Scrollback (bis 50 000 Zeilen),
  Maus (Rad, Rechtsklick-Menü, Mittelklick-Einfügen, Maus-Reporting für tmux/htop/Neovim),
  Textauswahl, Kopieren/Einfügen (Bracketed Paste), Tabs, zwei Bereiche nebeneinander
  oder untereinander, Schriftgröße per Tastatur/Pinch, mitgelieferte Nerd Font
  (JetBrains Mono, OFL) oder eigene TTF/OTF; bash, zsh, fish als Login-Shell wählbar.
  Sitzungen laufen bei Navigation und im Hintergrund (Foreground Service) weiter
- Physische Tastatur (auch deutsches QWERTZ, AltGr, Akzent-Tottasten): Strg, Alt, Umschalt,
  Esc, Tab, F1–F12, Pfeile, Pos1/Ende, Bild↑/↓ gehen unverändert an das Programm; mit
  angeschlossener Tastatur erscheint keine Bildschirmtastatur
- root- und Benutzer-Sitzungen (`useradd` im Gast), Prozessanzahl gegen das Phantom-Limit
- Selbsttest in der App: `uname -m`, `os-release`, pacman, DNS, HTTPS, Prozesse/Signale,
  Paketinstallation, Persistenz, Benutzer – Ergebnis teilbar
- „Entwicklerwerkzeuge installieren“ (base-devel, git, python, nodejs, gcc, rust, openssh …)
- AUR vorbereitet: `aether-aur-build fetch|install-deps|build|install` (ohne sudo, ADR-021)

### Oberfläche

Monochromes OLED-Design (Schwarz, Weiß, Grautöne, keine Akzentfarben; Zustände über Form und
Text, ADR-036) mit sechs Bereichen: **Übersicht** (aktive Instanz, Distribution laut os-release,
Runtime-Status, Arbeitsspeicher von Gerät und Instanz, Speicherplatz, laufende Terminal-Sitzungen,
Desktop-Status, Schnellaktionen – alles echte Werte), **Terminal**, **Desktop**,
**Linux-Instanzen**, **Dateien** (Gast-Dateisystem: durchsuchen, Vorschau, Ordner anlegen,
umbenennen, löschen mit Bestätigung, Rechte, Import/Export über die Android-Dateiauswahl,
Terminal im Ordner öffnen – ADR-037) und **Einstellungen**. Die Navigation passt sich der
Fenstergröße an (Seitenleiste, Symbolleiste, untere Leiste – auch im Split-Screen);
Strg + linke Alt + 1…6 wechselt den Bereich, Tab bewegt den Fokus, Rechtsklick öffnet
Kontextmenüs.

### Instanzverwaltung und Sicherungen

- Mehrere Linux-Instanzen, jede mit eigenem RootFS, eigener Konfiguration und eigenen Prozessen:
  anlegen, umbenennen, starten, stoppen, neu starten, löschen (mit Bestätigung)
- Status je Instanz (gestoppt/läuft/…), laufende Terminals, Desktop und Autostart,
  Prozessliste mit Speicherverbrauch (PSS), installierte Distribution und Architektur
  (aus `/etc/os-release` und dem ELF-Kopf gelesen), Speicherbelegung
- Konfiguration: Hostname, Locale, Zeitzone, eigene DNS-Server, Umgebungsvariablen,
  Autostart-Skript. „Starten“ heißt: Konfiguration anwenden und Autostart ausführen –
  **es gibt kein Init-System**, Dienste laufen nur, wenn man sie startet (ADR-034)
- Stoppen beendet Desktop, Autostart und Terminals der Instanz und danach alle übrigen
  Prozesse ihres RootFS (SIGTERM, 5 s, SIGKILL) – auch gelöste Daemons
- Terminal und KDE-Desktop direkt aus der Instanz öffnen bzw. stoppen
- Sicherungen (`.aether-backup.tar.gz`): erstellen, prüfen, exportieren, importieren
  (als neue Instanz), wiederherstellen – über das Storage Access Framework, mit Fortschritt,
  SHA-256-Integritätsprüfung, Dateirechten, Symlinks und Zeitstempeln. Laufende Prozesse
  werden vorher kontrolliert beendet; eine Wiederherstellung ersetzt das RootFS erst nach
  erfolgreicher Prüfung, bei Fehlern bleibt der alte Stand erhalten (ADR-035)
- Distributionen: Arch Linux ARM ist installierbar. Debian, Ubuntu, Fedora und Alpine Linux
  sind in der Architektur vorbereitet (Erkennung, Paketverwaltung), aber **noch nicht
  installierbar** (ADR-033)

### Desktop (KDE-Anwendungen)

- Reiter **Desktop**: Pakete prüfen und installieren (sichtbar im Terminal),
  Sitzung starten, stoppen, neu starten; beim Stoppen enden alle Desktop-Prozesse
- TigerVNC (Xvnc) mit integriertem Viewer; Openbox als Fenstermanager, tint2 als Taskleiste;
  Dolphin, Konsole, Kate und KDE-Systemeinstellungen im Breeze-Stil; D-Bus-Sitzungsbus ohne
  systemd; Software-Rendering (llvmpipe)
- Vollbild, Auflösung folgt dem Fenster, DPI-Skalierung, Touch (direkt oder als Trackpad,
  Rechtsklick per langem Drücken oder Zwei-Finger-Tippen, Scrollen mit zwei Fingern, Zoom),
  Maus und Touchpad, physische Tastatur mit deutschem QWERTZ, gemeinsame Zwischenablage,
  optionale Audio-Brücke (PulseAudio → App)
- Nur lokal erreichbar: kein TCP-Port, Unix-Socket mit zufälligem Passwort pro Start
- **Keine Plasma-Shell** (Plasma-Panel, KWin) und kein Discover: Plasma 6.8 braucht dafür
  einen GPU-Render-Node, den Android Apps nicht gibt – Details in ADR-032

### Tastenkürzel im Terminal

| Kürzel | Aktion |
|---|---|
| Strg+Umschalt+T / Strg+Umschalt+W | Neuer Tab / Tab schließen |
| Strg+Tab / Strg+Umschalt+Tab | Nächster / vorheriger Tab |
| Strg+Umschalt+C | Auswahl kopieren |
| Strg+Umschalt+V, Umschalt+Einfg | Einfügen |
| Strg+Umschalt+D / Strg+Umschalt+E | Nebeneinander / untereinander teilen (ein/aus) |
| Strg+Umschalt+O | Anderen Bereich fokussieren |
| Strg+Plus / Strg+Minus / Strg+0 | Schrift größer / kleiner / Standard |

Kürzel werden über das Zeichen der aktiven Tastaturbelegung erkannt (auf QWERTZ also die
echte Plus-/Minus-Taste). Alle anderen Kombinationen – Strg+C, Strg+D, Strg+R, Alt+B,
Strg+Pfeile … – erreichen das Programm im Gast. Enter in einer beendeten Sitzung schließt den Tab.

## Grenzen

PRoot ist **keine** virtuelle Maschine. Es gibt kein systemd (kein PID 1, keine Dienste
über `systemctl`), kein Docker/Podman/Flatpak (keine Namespaces/cgroups), keine
Kernelmodule und kein `sudo` (setuid wird nicht ausgewertet; root-Sitzung benutzen).
`strace` geht nicht (ptrace ist durch PRoot belegt). Alle Linux-Benutzer laufen unter
derselben Android-UID. Die App täuscht nichts davon vor; `PackageCompatibility` nennt
die Grenzen pro Paket. Android kann Hintergrundprozesse beenden, wenn mehr als 32
Kindprozesse laufen (Phantom-Prozess-Limit, O-01).

## Dokumentation

| Dokument | Inhalt |
|---|---|
| [ARCHITECTURE.md](ARCHITECTURE.md) | Komponenten, Prozessmodell, Grafik-/Eingabe-Pfad, Verzeichnislayout |
| [ROADMAP.md](ROADMAP.md) | Phasen mit Abnahmekriterien („Gates“) |
| [docs/FEASIBILITY.md](docs/FEASIBILITY.md) | Recherche: Sandbox, SELinux, W^X, ptrace, Prozesse, Android 16, ARM64, RootFS – mit Quellen |
| [docs/RISKS.md](docs/RISKS.md) | Technische Risiken, Gegenmaßnahmen und Alternativen |
| [docs/DECISIONS.md](docs/DECISIONS.md) | Architekturentscheidungen (ADR-Log) |
| [docs/OPEN-ISSUES.md](docs/OPEN-ISSUES.md) | Offene Probleme und Fragen |
| [docs/TESTLOG.md](docs/TESTLOG.md) | Tatsächlich durchgeführte Tests mit Ergebnissen |
| [tools/probe/README.md](tools/probe/README.md) | Machbarkeits-Sonde für das Zielgerät |
| [tools/runtime-e2e/README.md](tools/runtime-e2e/README.md) | Ende-zu-Ende-Test der Runtime auf einem Linux-Host |
| [SECURITY.md](SECURITY.md) | Sicherheitsmodell, Befunde der Sicherheitsüberprüfung, verbleibende Risiken, Meldeweg |
| [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) | Alle Fremdkomponenten der APK mit Lizenz und Verträglichkeit |
| [third_party/README.md](third_party/README.md) | PRoot, talloc, Termux-Terminal, Nerd Font: Herkunft, Lizenzen, eigene Patches |

## Repository-Struktur

```
.
├── app/                    Android-UI (Compose, Material 3, MVVM), DI-Container
├── core/common/            Dispatcher, Logging, Hilfsfunktionen
├── runtime/api/            Linux-Runtime-Schnittstellen (LaunchSpec, ProcessRunner, LinuxRuntime)
├── runtime/process/        Prozessverwaltung (ProcessBuilder, Timeouts, Supervisor)
├── runtime/proot/          PRoot-Integration (Kommandozeile, Bindings, Verfügbarkeit)
├── runtime/prootnative/    NDK/CMake-Build von PRoot + Loader aus third_party/
├── runtime/linux/          Gast-Umgebung: Ersteinrichtung, Benutzer, Pakete, Selbsttest
├── runtime/nativeprobe/    NDK-Build von libaetherprobe.so + Runtime-Prototyp
├── engine/terminal-emulator/  Termux-Terminal-Emulator + PTY (termux.c), Build aus third_party/
├── engine/terminal-view/   Termux-TerminalView (Darstellung, Eingabe, Auswahl), Build aus third_party/
├── engine/terminal/        Aether-Anbindung: Gast-Sitzung, Tastenkürzel, Einstellungen
├── engine/desktop/         Desktop-Engine (Schnittstellen, Auflösung/Skalierung)
├── rootfs/                 RootFS: Download, Signaturprüfung, Extraktion, Konfiguration, AUR
├── storage/                Speicherverwaltung (Pfade, freier Speicher)
├── instance/               Instanz-Metadaten und -Konfiguration (atomare Persistenz)
├── backup/                 Sicherungsformat: Schreiben, Prüfen, Wiederherstellen, Austausch
├── compat/                 Gerätekompatibilität (Fakten sammeln, bewerten)
├── build-logic/            Gradle-Convention-Plugins
├── gradle/libs.versions.toml  zentrale Versionen
├── third_party/            PRoot (GPL-2.0+), talloc (LGPL-3.0+), Termux-Terminal (GPLv3/Apache-2.0), Nerd Font (OFL)
├── tools/probe/            aether-probe (C): misst Android-Grenzen auf dem Gerät
├── tools/runtime-e2e/      Host-Ende-zu-Ende-Test (echtes Arch-RootFS, qemu-user)
└── docs/                   Machbarkeit, Risiken, Entscheidungen, offene Punkte, Tests
```

Details zu Modulen und Abhängigkeiten: [ARCHITECTURE.md](ARCHITECTURE.md#8-modulstruktur-phase-1).

## Bauen

Voraussetzungen: JDK 21, Android SDK mit `platforms;android-37.2`,
`ndk;30.0.16248370`, `cmake;4.1.2` (Pfad in `local.properties` als `sdk.dir`
oder über `ANDROID_HOME`).

```sh
./gradlew assembleDebug          # APK: app/build/outputs/apk/debug/
./gradlew test                   # alle Unit-Tests (JVM)
./gradlew lint                   # Android-Lint (inkl. abhängiger Module)
./gradlew assembleDebugAndroidTest   # Gerätetests bauen
./gradlew connectedDebugAndroidTest  # Gerätetests auf angeschlossenem ARM64-Gerät
make -C tools/probe test-host        # Prüfprogramm auf dem Host
tools/runtime-e2e/run-host-e2e.sh /pfad/arbeitsverzeichnis [--devtools] [--terminal]  # echte Runtime (~6 GB, lange Laufzeit)
```

Berechtigungen (ADR-026): `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`,
`FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`. Netzwerkzugriffe gibt es nur
auf Nutzeraktion (Installation) bzw. durch Programme im Gast (pacman, git …). Die App
enthält keine Analyse-, Werbe- oder Crash-Reporting-Bibliotheken. Server im Gast sind
standardmäßig nur über `127.0.0.1` erreichbar; der Desktop hat gar keinen Netzwerk-Port.

**Sicherheit:** PRoot ist **keine** Sandbox – Linux-Programme haben die Rechte der App.
Bedrohungsmodell, Schutzmaßnahmen, Befunde der Sicherheitsüberprüfung und verbleibende Risiken:
[SECURITY.md](SECURITY.md). Schwachstellen bitte vertraulich über GitHub („Report a
vulnerability“) melden.

## Lizenz

GNU General Public License v3.0 oder später – siehe [LICENSE](LICENSE).
Enthaltene Fremdkomponenten: PRoot (GPL-2.0-or-later), talloc (LGPL-3.0-or-later),
Termux terminal-emulator/-view (GPL-3.0-only, Teile Apache-2.0), JetBrains Mono Nerd Font
(OFL-1.1), AndroidX/Compose/Kotlin und Apache Commons (Apache-2.0), Bouncy Castle (MIT) –
vollständige Liste in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md), Herkunft und Patches in
[third_party/README.md](third_party/README.md), siehe auch ADR-001. Wegen der GPL-3.0-only-Teile
wird die App als Ganzes unter GPL-3.0 verbreitet.
