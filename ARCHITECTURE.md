# Architektur – Aether Linux

Stand: Phase 1 (technische Grundlage implementiert, §8). Grundlage: [docs/FEASIBILITY.md](docs/FEASIBILITY.md).
Entscheidungen mit Begründung: [docs/DECISIONS.md](docs/DECISIONS.md).

## 1. Überblick

```
┌──────────────────────────── Android-App „Aether Linux“ (targetSdk 36) ───────────────────────────┐
│                                                                                                  │
│  UI-Schicht (Kotlin)                                                                              │
│  ┌──────────────┐  ┌──────────────────┐  ┌────────────────────┐  ┌───────────────────────────┐   │
│  │ Setup-Assist.│  │ Terminal-Ansicht │  │ Desktop-Ansicht    │  │ Einstellungen / Diagnose  │   │
│  │ (RootFS,     │  │ (PTY, Tastatur)  │  │ (Display-Server-   │  │ (Probe, Logs, Speicher)   │   │
│  │  Prüfungen)  │  │                  │  │  Surface, Maus)    │  │                           │   │
│  └──────┬───────┘  └────────┬─────────┘  └─────────┬──────────┘  └─────────────┬─────────────┘   │
│         └──────────────┬────┴──────────────────────┴───────────────────────────┘                 │
│                        ▼                                                                         │
│  SessionService  (Foreground Service, Typ specialUse)                                            │
│  ┌────────────────────────────────────────────────────────────────────────────────────────────┐ │
│  │ SessionManager ─ RuntimeBackend (Interface) ─┬─ ProotBackend   (Phase 2+)                   │ │
│  │                                               └─ QemuBackend    (Rückfallebene, optional)   │ │
│  │ RootfsManager (Download, Signaturprüfung, Entpacken, Reparatur, Backup)                     │ │
│  │ ProcessSupervisor (Prozessbaum, Phantom-Prozess-Zähler, Neustart, Logs)                     │ │
│  │ Bridges: DNS/resolv.conf · Zwischenablage · Audio · Dateifreigabe · Display                 │ │
│  └────────────────────────────────────────────────────────────────────────────────────────────┘ │
│                        │ fork/exec aus nativeLibraryDir                                          │
│                        ▼                                                                         │
│  nativeLibraryDir (schreibgeschützt, ausführbar):                                                │
│    libproot.so  (PRoot)      libproot-loader.so (ELF-Loader)    libaetherprobe.so                │
│    libaether-x11.so (Display-Server-Kern, JNI)    libvirgl-server.so (später)                    │
└────────────────────────┬─────────────────────────────────────────────────────────────────────────┘
                         │ ptrace / PROOT_LOADER  (mmap PROT_EXEC aus app_data_file)
                         ▼
┌──────────────── Arch Linux ARM (aarch64), in filesDir/rootfs/<name>/ ─────────────────┐
│  bash · pacman · dbus-daemon · pipewire · kwin_wayland (verschachtelt) · Xwayland      │
│  plasmashell · KDE-Apps …           (alles unveränderte glibc-Binaries aus Arch)        │
└────────────────────────────────────────────────────────────────────────────────────────┘
```

## 2. Komponenten

| Komponente | Sprache | Aufgabe |
|---|---|---|
| **App-Shell / UI** | Kotlin, Jetpack Compose (Terminal als eingebettete View) | Assistent, Terminal, Desktop, Einstellungen. Vollständig resizable (Android 16, große Displays). |
| **SessionService** | Kotlin | Foreground Service `specialUse`; hält Linux-Sitzungen am Leben, zeigt Status-Benachrichtigung, beendet sauber. |
| **RuntimeBackend** | Kotlin-Interface | Abstraktion „starte Prozess X im RootFS Y mit Umgebung Z“. Erlaubt späteren Wechsel von PRoot auf eine Alternative (QEMU, Namespaces), falls Android den PRoot-Weg schließt. |
| **ProotBackend** | Kotlin + nativer PRoot | Baut die PRoot-Kommandozeile (`-r`, `-0`, `--link2symlink`, `--sysvipc`, `--kill-on-exit`, Bindings), setzt `PROOT_LOADER`, `PROOT_TMP_DIR`. |
| **RootfsManager** | Kotlin (+ nativer Extraktor) | Download nur auf Nutzeraktion, GPG-Signaturprüfung, Entpacken mit Hardlink-Behandlung, Erst-Einrichtung (Keyring, `pacman.conf`, Locale, Benutzer). |
| **ProcessSupervisor** | Kotlin/nativ | Überwacht Prozessbaum, zählt Prozesse (Phantom-Limit 32), warnt, sammelt Logs, Neustart von Sitzungsdiensten (dbus, pipewire). |
| **Display-Server** | C (JNI) + Kotlin | X11-Server, der in eine Android-`Surface` rendert (Basis: Termux:X11-Code, GPL-3.0). Darin läuft `kwin_wayland --x11-display`, siehe §5. |
| **Terminal** | Java (Termux) + Kotlin + JNI-PTY | Termux-Terminal-Engine aus Quelltext (`:engine:terminal-emulator`, `:engine:terminal-view`, ADR-027), PTY über `libtermux.so`; Aether-Anbindung in `:engine:terminal` und `app/ui/terminal` (ADR-028/029). |
| **Bridges** | gemischt | resolv.conf aus Android-Netzwerk, Zwischenablage (X11 ↔ Android), Audio (PulseAudio/PipeWire-Sink → AAudio), Dateifreigabe (SAF-Verzeichnisse als Bind-Mounts). |

## 3. Verzeichnislayout auf dem Gerät

```
/data/app/…/lib/arm64/          (nativeLibraryDir, read-only, exec erlaubt)
    libproot.so libproot-loader.so libaetherpty.so libaetherprobe.so

/data/data/org.aetherlinux/     (app_data_file)
├── files/
│   ├── instances.json          Instanz-Metadaten (atomar geschrieben)
│   ├── instances/<id>/
│   │   ├── rootfs/             Arch Linux ARM RootFS (+ .aether-installed-Marker)
│   │   ├── rootfs.partial/     nur während des Entpackens (Installation)
│   │   ├── rootfs.restore/     nur während einer Wiederherstellung/eines Imports (Staging)
│   │   ├── rootfs.old/         nur während des Austauschs nach einer Wiederherstellung
│   │   └── state/              /dev/shm, Ersatzdateien für /proc (wird neu erzeugt, nicht gesichert)
│   ├── backups/<id>/           interne Sicherungen *.aether-backup.tar.gz (ADR-035)
│   └── d/<hash>/               Display-Verzeichnis der Desktop-Sitzung (ADR-030)
├── cache/
│   ├── proot-tmp/              PROOT_TMP_DIR
│   └── downloads/              Tarball + .sig (nach erfolgreicher Installation gelöscht)
└── …
```

Der Signaturschlüssel ist Teil der APK (Ressource in `:rootfs`), nicht des Datenverzeichnisses.
Paketname `org.aetherlinux` ist weiterhin ein Platzhalter (O-09).

## 4. Start einer Sitzung (Sequenz)

Umgesetzt in Phase 2, Terminal in Phase 3 ersetzt (Desktop folgt in Phase 5):

1. Nutzer öffnet ein Terminal (`InstanceScreen`) → `SessionManager.open()` meldet die
   Sitzung beim `ForegroundTracker` an; der erste Eintrag startet `RuntimeService`
   (FGS `specialUse`) mit Benachrichtigung „Alle beenden“.
2. `LinuxEnvironment.launchSpec()` schreibt `resolv.conf` aus den DNS-Servern der aktiven
   Android-Verbindung und bereitet `GuestBindings` vor (`/dev/shm`, Ersatzdateien nur für
   unlesbare `/proc`-Dateien).
3. `ProotCommandBuilder` erzeugt:
   `nativeLibraryDir/libproot.so --rootfs=… --root-id|--change-id=uid:gid --link2symlink
   --sysvipc -L -p --kill-on-exit --bind=/dev --bind=/proc --bind=/sys … --cwd=$HOME
   /usr/bin/env -i PATH=… HOME=… USER=… TERM=xterm-256color LANG=C.UTF-8 COLORTERM=truecolor <Login-Shell> --login`
   (Login-Shell aus `/etc/passwd`: bash, zsh oder fish)
   mit `PROOT_LOADER=nativeLibraryDir/libproot-loader.so`, `PROOT_TMP_DIR=cache/proot-tmp`.
4. `GuestTerminalSession` startet das Kommando über Termux-`TerminalSession` (`libtermux.so`)
   in einem Pseudo-Terminal; der Termux-`TerminalEmulator` verarbeitet die Ausgabe, die
   Termux-`TerminalView` zeichnet und schickt Tastatureingaben (Hardware-Tastatur, IME,
   Sondertastenleiste) zurück (Phase 3, siehe „Terminal (Phase 3)“ in §8).
5. `SessionManager` zählt alle Host-Prozesse der Sitzungen über `/proc` (`ProcessTree`)
   und zeigt sie gegen das Phantom-Limit (32) an.
6. Beenden: SIGHUP an die Prozessgruppe → nach 2 s SIGKILL; `--kill-on-exit` beendet alle
   Tracees. Die letzte beendete Sitzung/Installation stoppt den Foreground Service.

### Installation einer Instanz

`SetupWizardScreen` → `SetupWizardViewModel` → `LinuxManager.startSetup(name, profile, user)`
(ADR-038). Der Manager legt `setup.json` an und startet `SetupPipeline` (`runtime/linux`):

1. `RootfsInstaller`: Spiegel der Reihe nach (HTTPS), `.sig`, dann Tarball mit Fortsetzung →
   OpenPGP-Prüfung (ADR-018) → Platzprüfung → `RootfsExtractor` in `rootfs.staging` (ADR-019) →
   `ArchConfigurator` (ADR-020) → Verschieben + Marker.
2. pacman-Einrichtung mit den Schritten von `ArchBootstrap`.
3. Messung im Gast und Speicherprüfung (ADR-039), Profilpakete, Benutzer.
4. Überprüfung im Gast.
5. Abschlussmarker.

Jede Zustandsänderung wird atomar in `setup.json` gespeichert, jede Ausgabezeile in `setup.log`.
`LinuxManager.setup` liefert den Live-Zustand für die UI: Stufe, Anteil, Übertragung und Protokoll.
Die Instanz wird nur bei `SetupRecord.isComplete` `READY`. `recoverInterrupted()` markiert beim Start
abgebrochene Läufe.

## 5. Grafik- und Eingabepfad (Desktop)

**Randbedingungen:** Plasma 6.8 hat keine X11-Sitzung mehr, und KWin braucht für jede
verschachtelte oder exportierbare Ausgabe einen DRM-Render-Node. Android gibt Apps weder
`/dev/dri` noch DRM/KMS oder logind. Eine vollständige Plasma-Shell ist deshalb nicht
lauffähig; die Untersuchung steht in ADR-032.

**Umsetzung (ADR-030/031):** KDE-Anwendungen laufen in einer X11-Sitzung von TigerVNC.

```
App-Prozess                                  PRoot-Prozessbaum (--loopback-bind, --kill-on-exit)
───────────                                  ──────────────────────────────────────────────────
DesktopManager ── start/stop/restart ──►  aether-desktop session
  │  schreibt session.conf, vnc.passwd       ├─ Xvnc :1 -rfbport -1 -rfbunixpath …/vnc.sock (0600)
  │  wartet auf ready, legt stop an          │         -SecurityTypes VncAuth -nolisten tcp/local
  │                                          └─ dbus-run-session ─ aether-desktop inner
DesktopView (RFB-Client)                          ├─ [pulseaudio → module-pipe-sink → audio.fifo]
  ◄── LocalSocket ──► files/d/<hash>/vnc.sock     ├─ kded6, tint2 (Taskleiste)
AudioBridge ◄── FIFO ── files/d/<hash>/audio.fifo └─ openbox ─ Dolphin, Konsole, Kate, systemsettings6 …
```

- Das Display-Verzeichnis `files/d/<hash>` (0700, kurzer Pfad wegen der 108-Byte-Grenze für
  Unix-Socket-Pfade) wird im Gast als `/run/aether-display` eingebunden. Es enthält Socket,
  Konfiguration, Passwortdatei, Xauthority, `XDG_RUNTIME_DIR` (`xdg/`) und Protokolle.
- Rendering: Mesa llvmpipe. Hardwarebeschleunigung wird nur bei nachgewiesen nutzbarem
  Render-Node erwogen (`aether-desktop check`); auf Android ist das derzeit nie der Fall.
- Eingabe: Zeichentasten als Unicode-/Latin-1-Keysyms gemäß Android-Belegung (deutsches
  QWERTZ, AltGr, Tottasten), Steuer- und Modifikatortasten als Keysyms; Maus absolut mit allen
  Tasten und Rad; Touch direkt oder als Trackpad; Zoom per Spreizen (ADR-031).
- Auflösung folgt der Fenstergröße über RFB `SetDesktopSize` (Xvnc `-AcceptSetDesktopSize`),
  begrenzt auf eine einstellbare Pixelfläche. DPI-Skalierung über `-dpi` und `Xft.dpi` beim Start.
- Zwischenablage: Xvnc-Selektion `CLIPBOARD` ⇄ Android `ClipboardManager` (UTF-8 über
  Extended Clipboard).
- Beenden: Die App legt `stop` an; das Skript beendet Sitzung und Xvnc. Danach beendet PRoot
  jeden verbliebenen Prozess, und die App löscht Passwort und Xauthority.

**Geprüfte, nicht gewählte Wege (ADR-032):** verschachteltes KWin (braucht DRI3 bzw. GBM),
`kwin_wayland --virtual` mit krfb oder KRdp (Screencast braucht einen Render-Node),
labwc + wayvnc (lauffähig, aber ohne Mehrwert gegenüber Xvnc).

## 6. Sicherheit und Datenschutz

- Keine Telemetrie, keine Analytics-SDKs, keine Werbe-SDKs. Netzwerkzugriffe nur auf
  Nutzeraktion (RootFS-Download, pacman im Guest).
- Downloads ausschließlich über HTTPS **und** OpenPGP-Signaturprüfung gegen gepinnten
  Schlüssel (ADR-018); Pakete prüft danach pacman selbst mit dem Arch-ARM-Keyring.
- Alle Linux-„Benutzer“ laufen unter derselben Android-UID; `--change-id` ändert nur, was
  der Gast sieht. Es gibt keine Rechtetrennung im Gast.
- PRoot ist **keine Sicherheitsgrenze**: Linux-Prozesse haben die vollen Rechte der App-UID.
  Die Android-Sandbox der App ist die Sicherheitsgrenze.
- Desktop-Sitzung: kein Netzwerk-Port. VNC nur über einen Unix-Socket (0600) im privaten
  App-Verzeichnis plus zufälliges VNC-Passwort pro Start; X11 ohne TCP und ohne abstrakten Socket
  (MIT-Cookie); jeder `bind()` des Sitzungs-Prozessbaums wird von PRoot auf Loopback gezwungen
  (`--loopback-bind`, ADR-030). Die Audio-Brücke ist eine FIFO im selben Verzeichnis.
- Alle übrigen Gast-Prozesse (Terminal, Autostart, Einrichtung) laufen ebenfalls mit
  `--loopback-bind`, solange die Instanz keine LAN-Freigabe hat (`InstanceConfig.lanServers`,
  Opt-in, ADR-040). Bedrohungsmodell, Befunde und verbleibende Risiken: [SECURITY.md](SECURITY.md).
- Externer Speicher nur über Storage Access Framework, nie pauschal `MANAGE_EXTERNAL_STORAGE`
  (ggf. später optional).

## 7. Build und Lieferung (ADR-042)

- Gradle (AGP) + Kotlin, NDK für native Teile; native Programme als `lib*.so` in
  `jniLibs/arm64-v8a`, mit `useLegacyPackaging = true` (Extraktion nach `nativeLibraryDir`)
  und 16-KB-ELF-Ausrichtung.
- Nur `arm64-v8a`; `tools/release/check-and-hash.sh` bricht ab, wenn eine APK andere ABIs enthält.
- **Reproduzierbar:** Die unsignierte Release-APK ist bei gleichem Commit und gleicher
  Werkzeugkette bytegleich, unabhängig von Checkout- und SDK-Pfad (`-ffile-prefix-map`,
  `-ffile-compilation-dir=.`, kein verschlüsselter Abhängigkeitsblock, Gradle-Distribution per
  SHA-256 festgelegt). Prüfung: `tools/release/compare-apks.sh`, Ergebnis in TESTING.md.
- **CI** (`.github/workflows/android.yml`, jeder Push und Pull Request): Unit-Tests, Lint,
  Debug-APK, unsignierte Release-APK, Instrumentierungstest-APK, natives Prüfprogramm,
  PRoot-Rauchtest auf dem Host; APKs mit `SHA256SUMS` als Artefakte (14 Tage).
- **Release** (`.github/workflows/release.yml`, nur Tags `v*`): Tag = `v` + `versionName`,
  Build ohne Cache, optionale Signatur mit `apksigner` aus GitHub Secrets, `SHA256SUMS`,
  **Release-Entwurf** – veröffentlicht wird nur von Hand.
- Vertrieb: GitHub Releases, später F-Droid; Google Play/Amazon Appstore optional
  (Policy für `specialUse`-FGS und Codeausführung prüfen, OPEN-ISSUES O-08).

## 8. Modulstruktur (Phase 1, erweitert in Phase 2)

Umgesetzt als Gradle-Multimodulprojekt. Reine Kotlin/JVM-Module enthalten die
Logik und sind ohne Android-Gerät testbar; Android-Bibliotheken kapseln nur die
Plattformzugriffe.

| Verantwortung | Modul | Typ | Inhalt (Phase 1) |
|---|---|---|---|
| Android UI | `:app` | Android-App | Compose/Material 3, NavigationRail (≥ 600 dp) bzw. NavigationBar, ViewModels (StateFlow), `AppContainer` (DI), `LinuxManager`, `InstanceManager` (Lebenszyklus, Sicherungen, SAF), `SessionManager`, `DesktopManager`, `RuntimeService` (FGS), `TerminalView` |
| Gemeinsame Basis | `:core:common` | JVM | `DispatcherProvider`, `Logger`, `ByteSize` |
| Linux Runtime | `:runtime:api` | JVM | `LaunchSpec`, `ProcessRunner`, `LinuxRuntime`, `GuestCommand`, `RuntimeAvailability` |
| Process Management | `:runtime:process` | JVM | `JvmProcessRunner` (nebenläufiges Lesen, Timeout, Abbruch), `ProcessSupervisor` (Zählung für Phantom-Limit), `ProcessTree`, `InstanceProcesses` (Prozesse einer Instanz finden, Speicher messen, kontrolliert beenden, ADR-034) |
| PRoot Integration | `:runtime:proot` | JVM | `ProotConfig`, `ProotCommandBuilder`, `ProotRuntime`, `GuestBindings` |
| PRoot (nativ) | `:runtime:prootnative` | Android + NDK | CMake-Build von `third_party/proot` + `talloc` → `libproot.so`, `libproot-loader.so` (ADR-017) |
| Linux-Umgebung | `:runtime:linux` | JVM | `LinuxEnvironment`, `ArchBootstrap`, `GuestUsers`, `PackageProfiles`/`PackageCompatibility`, `RuntimeSelfTest`, E2E-Test |
| Natives Testprogramm | `:runtime:nativeprobe` | Android + NDK | CMake-Build von `tools/probe/aether-probe.c` → `libaetherprobe.so`; `ElfInspector`, `ProbeReport`, `NativeProbeRunner` |
| Terminal Engine | `:engine:terminal-emulator` | Android + NDK | Termux `TerminalEmulator`, `TerminalSession`, `KeyHandler`, `termux.c` → `libtermux.so` (Quelltext in `third_party/termux-terminal`, ADR-027) |
| Terminal-Ansicht | `:engine:terminal-view` | Android | Termux `TerminalView`, `TerminalRenderer`, Textauswahl |
| Terminal-Anbindung | `:engine:terminal` | Android | `GuestTerminalSession` (Sitzung im Gast, Lebenszyklus), `TerminalShortcuts`, `TerminalSettings`, Terminal-E2E-Test |
| Desktop Engine | `:engine:desktop` | JVM | `DesktopSession` (Start/Stopp der Gast-Sitzung), RFB-Client (`vnc/`), `KeyTranslator`, `Viewport`, `DisplayModeCalculator`, `DesktopCheck` |
| RootFS Management | `:rootfs` | JVM | `RootfsSource`, `HttpsDownloader`, `OpenPgpSignatureVerifier`, `RootfsExtractor`, `ArchConfigurator`, `AurSupport`, `RootfsInstaller`, `GuestFiles`, `FileTrees`, `Distribution`/`Distributions`, `OsRelease`, `ElfArchitecture`, `InstalledSystem` (ADR-033) |
| Storage Management | `:storage` | Android | `AppPaths` (einzige Pfadquelle, `lib*.so`-Regel), `StorageInfo` (StatFs) |
| Instance Management | `:instance` | JVM | `Instance`, `InstanceConfig` (Hostname, Locale, Zeitzone, DNS, Umgebung, Autostart; Validierung), `FileInstanceRepository` (JSON, atomares Schreiben, Umbenennen, StateFlow) |
| Backup Management | `:backup` | JVM | `BackupWriter`, `BackupReader` (Prüfen/Wiederherstellen), `BackupManifest`, `BackupIntegrity`, `RootfsSwap` (atomarer Austausch mit Rücksicherung), `BackupNaming` (ADR-035) |
| Device Compatibility | `:compat` | Android | `AndroidDeviceFactsCollector` (nur öffentliche APIs), `CompatibilityEvaluator` (reine Bewertung), `CompatibilityChecker` |

Abhängigkeiten (vereinfacht, Pfeil = „hängt ab von“):

```
app ──► compat ──► runtime:nativeprobe ──► runtime:api ──► core:common
 │        └──────► storage ──────────────────────────────► core:common
 ├──► runtime:process ──► runtime:api
 ├──► runtime:proot ────► runtime:api
 ├──► instance, rootfs, backup, engine:terminal, engine:desktop ──► core:common
```

Phase 2 ergänzt: `app ──► runtime:linux ──► rootfs, runtime:proot`,
`app ──► runtime:prootnative` (nur native Programme, kein Kotlin).
Phase 3 ersetzt `runtime:pty` und den eigenen Emulator: `app ──► engine:terminal ──►
engine:terminal-view ──► engine:terminal-emulator`.

### Terminal (Phase 3)

```
Tastatur ─► Window.Callback (MainActivity) ─► TerminalKeyRouter ─► TerminalView (Termux)
                                                   │ App-Kürzel? ─► TerminalShortcuts ─► Tabs/Teilung/Schrift
                                                   ▼
            KeyHandler (xterm-Sequenzen) ─► TerminalSession ─► PTY-Master (libtermux.so)
                                                                   │
                         PRoot (Sitzungsleiter, --kill-on-exit) ◄──┘ PTY-Slave: bash/zsh/fish, tmux, nvim …
Ausgabe: PTY-Master ─► Lese-Thread ─► Main-Handler ─► TerminalEmulator ─► TerminalView.onScreenUpdated()
```

- **Sitzung** (`GuestTerminalSession`): `LaunchSpec` aus `LinuxEnvironment.launchSpec()`
  (PRoot-Aufruf mit Bindings, `TERM=xterm-256color`, `COLORTERM=truecolor`), Start sofort
  beim Öffnen (auch in Hintergrund-Tabs), Größe folgt der Ansicht (`TIOCSWINSZ` → SIGWINCH).
  Beenden: SIGHUP an die Prozessgruppe, nach 2 s SIGKILL an PRoot; PRoot beendet mit
  `--kill-on-exit` alle Gast-Prozesse. Prozessende → Foreground-Service-Anforderung frei.
- **Besitz**: `SessionManager` (Sitzungen) und `TerminalWorkspace` (Tabs, Teilung, Fokus)
  liegen im `AppContainer`, nicht im Bildschirm. Eine `TerminalView` hängt sich nur an;
  Navigation, Tab-Wechsel und Konfigurationsänderungen (Tastatur, Drehung, Größe:
  `configChanges`) beenden nichts.
- **Tastatur** (ADR-028): Der `Window.Callback` der Activity reicht Tasten an die fokussierte
  Terminal-Ansicht, bevor das Compose-Fokussystem Tab/Pfeile/Esc für Fokuswechsel nutzt.
  Die Termux-Engine kodiert Tasten (F1–F12, Modifikator-Pfeile, Application-Cursor-Modus),
  AltGr/Tottasten über die Android-Tastaturbelegung. Bildschirmtastatur nur ohne
  Hardware-Tastatur und nur nach Antippen (`stateAlwaysHidden`).

Zuordnung zu den Begriffen aus §1/§2: `RuntimeBackend` = `LinuxRuntime`,
`ProotBackend` = `ProotRuntime`, `SessionService` = `RuntimeService` + `SessionManager`,
DNS-Bridge = `AndroidHostEnvironment`. Display-Server und weitere Bridges folgen ab Phase 5.

### Instanzverwaltung und Sicherung

```
InstanceScreen ─► InstanceViewModel ─► InstanceManager ─┬─► LinuxManager (Umgebung mit InstanceConfig, Sperre, Installation, Löschen)
InstancesScreen (Import)                                 ├─► SessionManager / DesktopManager (Sitzungen der Instanz beenden)
                                                         ├─► InstanceProcesses (/proc: finden, PSS, SIGTERM → SIGKILL)
                                                         ├─► BackupWriter / BackupReader / RootfsSwap (:backup)
                                                         └─► ContentResolver (Storage Access Framework: Export/Import)
```

- **Status** je Instanz (`InstanceActivity`): gestoppt, startet, läuft, wird gestoppt,
  beschäftigt (Sicherung). Abgeleitet aus Start-Markierung, gefundenen Prozessen (Abfrage alle 3 s,
  nur solange eine Ansicht zusieht), Terminal-Sitzungen und Desktop-Sitzung.
- **Konfiguration** wirkt über `LinuxManager.environment(id)`: `LinuxEnvironment` erhält
  Umgebung, Hostname und DNS-Server der Instanz und schreibt `/etc/hostname`, `/etc/hosts`
  (nur die `127.0.1.1`-Zeile) und `/etc/resolv.conf` vor jedem Start.
- **Sperre:** Während Sicherung, Wiederherstellung und Löschen wirft `launchSpec` für diese
  Instanz – kein Terminal, Desktop oder Autostart kann dazwischen starten.
- **Sicherung/Wiederherstellung** laufen im Anwendungs-Scope mit Foreground Service
  (`backup-<id>`); Fortschritt als `StateFlow`, Abbruch jederzeit außer während des Austauschs.
- Details und Begründungen: ADR-033 (Distributionen), ADR-034 (Lebenszyklus, Prozesse),
  ADR-035 (Sicherungsformat).

### Oberfläche (ADR-036, ADR-037)

```
MainActivity ─► NavigationShortcuts (Strg+Alt+1…6) ─► DesktopKeyRouter ─► TerminalKeyRouter ─► Compose
AetherApp ─► navLayoutFor(Fenstergröße) ─► SideNavigation | RailNavigation | BottomNavigation
          ├─► Übersicht      DashboardViewModel (Instanzen, InstanceManager.activity, HostStats, Sitzungen, Desktop, Runtime)
          ├─► Terminal       TerminalScreen (SessionManager, TerminalWorkspace)
          ├─► Desktop        DesktopScreen (DesktopManager)
          ├─► Instanzen      InstancesScreen + InstanceScreen (Liste/Detail)
          ├─► Dateien        FilesViewModel ─► GuestFileSystem (:rootfs), SAF für Import/Export
          └─► Einstellungen  Terminal, Desktop, Tastatur, Kompatibilität, Runtime-Diagnose, Über
```

- Die aktive Instanz ist eine UI-Einstellung (`UiPreferences`, SharedPreferences); fehlt sie,
  gilt die laufende, sonst die erste einsatzbereite Instanz (`resolveActiveInstance`).
- `HostStats` liefert Gerätespeicher (`ActivityManager.MemoryInfo`), freien Speicher (`StatFs`)
  und Geräteangaben; die Übersicht tastet sie alle 5 s ab, Sitzungen alle 2 s, und nur solange
  sie sichtbar ist (`WhileSubscribed`).
- UI-Tests laufen als Robolectric-Tests auf der JVM (`app/src/test`) in mehreren Fenstergrößen,
  auch mit dem echten `DefaultAppContainer`; `-Paether.screenshots=<dir>` speichert Bilder.

### Runtime-Prototyp (Ablauf)

1. `NativeProbeRunner.verifyPackaging()` prüft `nativeLibraryDir/libaetherprobe.so`:
   vorhanden, ausführbar, ELF64 Little Endian, `e_machine = 183` (AArch64), `e_type = DYN` (PIE).
2. Start mit `--noop` über `JvmProcessRunner` (leere Umgebung, Timeout) – beweist,
   dass `execve()` aus `nativeLibraryDir` funktioniert.
3. Messlauf mit Arbeitsverzeichnis `filesDir/probe-work` (wird danach gelöscht);
   `ProbeReport` wertet die Ausgabe aus, `CompatibilityEvaluator` bewertet sie.

### Build-Konfiguration

- `build-logic/`: Convention-Plugins `aether.jvm.library`, `aether.android.library`,
  `aether.android.compose`, `aether.android.application`.
- `gradle/libs.versions.toml`: alle Versionen, inkl. `compileSdk`/`targetSdk`/`minSdk`/NDK.
- AGP 9.5.3 mit eingebautem Kotlin, Kotlin 2.5.0, Gradle 9.9.4, Compose-BOM 2026.12.00.
