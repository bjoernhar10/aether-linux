# Testübersicht – Aether Linux

Stand: 2026-12-17. Dieses Dokument trennt streng zwischen dem, was **tatsächlich ausgeführt**
wurde, und dem, was offen ist. Einzelne Läufe mit Ausgaben stehen in
[docs/TESTLOG.md](docs/TESTLOG.md), offene Punkte in [docs/OPEN-ISSUES.md](docs/OPEN-ISSUES.md).

> **Auf dem Zielgerät (Amazon Alexa Tablet 12 Pro, Android 16) wurde die App noch nie
> ausgeführt.** Alle Ergebnisse unten stammen vom Build-Host (x86_64, Linux). Ob PRoot unter
> SELinux, seccomp und W^X von Fire OS / Android 16 läuft, ist nicht nachgewiesen (Gate G1/G2).

## Testumgebung

| Ebene | Wo | Was sie beweist |
|---|---|---|
| Unit-Tests (JVM) | Host | Logik, Parser, Protokolle, Grenzwerte |
| Robolectric-UI-Tests | Host (JVM, Android-Framework simuliert) | Layouts, Bedienung, Zustände der Oberfläche |
| Host-E2E | Host: echtes PRoot (aus `third_party/` gebaut), echtes Arch Linux ARM, Gastprogramme über `qemu-aarch64-static` | Installer, Signaturprüfung, Entpacken, pacman, PRoot-Pfadübersetzung, Terminal-PTY, TigerVNC/KDE, Sicherung |
| Instrumentationstests | **nicht ausgeführt** (kein ARM64-Android-Gerät, kein KVM für einen Emulator; die APK enthält nur `arm64-v8a`) | – |

Host-E2E ersetzt keinen Gerätetest: Android-Sandbox, SELinux, Phantom-Prozess-Limit,
Fire-OS-Eigenheiten und echte Eingabegeräte fehlen.

## Erfolgreich durchgeführt (2026-12-17)

### Build

`./gradlew assembleDebug assembleRelease test lint assembleDebugAndroidTest --offline`
→ erfolgreich: 398 Tests, 9 übersprungen (E2E und VNC-Sonde ohne `-Paether.e2e.dir` bzw.
`-Paether.vnc.probe`), 0 Fehler. Lint: 27 Hinweise, alle schon vorher vorhanden (`ObsoleteSdkInt`
22, `UseKtx` 3, `DefaultLocale` 1, `UseRequiresApi` 1).

Debug-APK `app/build/outputs/apk/debug/app-debug.apk`: 51,5 MB, `org.aetherlinux` 0.2.0-phase2,
nur `arm64-v8a`, minSdk 29, targetSdk 36, `extractNativeLibs=true`, mit dem Android-Debug-Schlüssel
signiert (`apksigner verify` erfolgreich). Installiert wurde sie nirgends.

Nach den Build-Änderungen für die Veröffentlichung (ADR-042) erneut vollständig gebaut
(`clean assembleDebug assembleRelease test lint assembleDebugAndroidTest --offline`, 3 min 48 s):
398 Tests, 9 übersprungen, 0 Fehler; Lint unverändert 27 Hinweise. Host-PRoot aus
`runtime/prootnative` mit CMake/GCC gebaut und gestartet (`uname -m` → `x86_64`, wie in der CI).

### Alpha 0.1.0-alpha.1 (Abschluss-Audit)

Nach Entfernen ungenutzten Codes und dem neuen Diagnosebericht erneut vollständig gebaut
(`clean assembleDebug assembleRelease test lint assembleDebugAndroidTest --offline`, 3 min 24 s):
**404 Tests**, 9 übersprungen, 0 Fehler (neu: `DiagnosticsTest`, 6 Fälle: Schwärzung, Kürzung,
Absturzberichte, Begrenzung von `errors.log`, Verkettung mit dem vorherigen Absturz-Handler);
Lint unverändert 27 Hinweise. Alle fünf Host-E2E-Suiten mit einem aus dem aktuellen Stand gebauten
Host-PRoot (mit den neuen Compiler-Optionen aus ADR-042) erneut ausgeführt – Ergebnis in
[TESTLOG T-45](docs/TESTLOG.md). Debug-APK geprüft: siehe
[Release-Dokument](docs/releases/0.1.0-alpha.1.md). Der Diagnosebericht selbst (Sammeln auf dem
Gerät, `logcat`, Speichern über SAF) ist **nicht** ausgeführt worden – nur seine reinen Funktionen
sind getestet.

### Veröffentlichung: Reproduzierbarkeit, Workflows, Geheimnisse

| Prüfung | Ergebnis |
|---|---|
| Reproduzierbarkeit | Commit `307f359` zweimal gebaut: im Arbeitsverzeichnis (mit Gradle-Build-Cache) und als frischer `git clone` in einem anderen Pfad mit anderem SDK-Pfad (Symlink), ohne Build-Cache. Beide `app-release-unsigned.apk` **bytegleich**: SHA-256 `b35e3bf18eca91dbd8eea7399bac94b9bf3630a0a7f515d195b85766ec89027a`. Vorher unterschieden sich `libproot.so`, `libtermux.so` und `libaetherprobe.so` (absolute Pfade, Build-IDs) |
| Signatur-Skript | `tools/release/sign-apk.sh` mit einem Wegwerf-Schlüssel (RSA 3072, 1 Tag gültig, nur im Scratch-Verzeichnis, danach gelöscht): `apksigner verify` erfolgreich; `compare-apks.sh` meldet signierte und unsignierte APK als inhaltsgleich |
| ABI-Prüfung und Prüfsummen | `check-and-hash.sh` schreibt `SHA256SUMS` (`sha256sum -c` OK) und bricht bei einer APK mit zusätzlichem `lib/x86_64/` ab |
| Release-Notizen | `awk`-Auszug aus `CHANGELOG.md` mit Beispieldatei geprüft; fehlender Versionsabschnitt ergibt leere Notizen → Workflow bricht ab |
| Workflows | `actionlint` (aktuelle Version): keine Befunde für `android.yml` und `release.yml`. `android.yml` lief auf GitHub für PR #8 (Push- und Pull-Request-Lauf) erfolgreich; `release.yml` wurde nie ausgelöst |
| Reproduzierbarkeit lokal ↔ GitHub-Runner | Commit `6bdc478`: `app-release-unsigned.apk` aus dem CI-Push-Lauf (SHA-256 laut Job-Log `5cf1e77f53436740a8e47d008c4b4e5811974df1481e4bbedc89be3b70b5799f`) und lokaler frischer Klon ohne Build-Cache **bytegleich**. Der Pull-Request-Lauf baut den Merge-Commit und hat deshalb eine andere Revision in `version-control-info` (andere Prüfsumme, erwartet) |
| Gradle-Distribution | Der Wrapper hat im CI-Lauf `gradle-9.9.4-bin.zip` von services.gradle.org geladen und gegen `distributionSha256Sum` geprüft – Wert bestätigt (O-17 erledigt) |
| Geheimnisse | Arbeitsbaum und alle Commits der Historie: keine Keystore-/Schlüsseldateien und keine Treffer für private Schlüssel, GitHub-/AWS-/Google-/Slack-Tokens oder Passwort-Zuweisungen (Suchmuster mit Positivprobe geprüft) |
| Release-APK | `org.aetherlinux` 0.2.0-phase2, nur `arm64-v8a`, kein Abhängigkeitsblock, `version-control-info` mit Git-Commit, 5,7 MB |

### Host-E2E gegen echtes Arch Linux ARM

| Bereich | Test | Ergebnis |
|---|---|---|
| Erstinstallation | `ArchEndToEndTest` in leerem Verzeichnis: HTTPS-Download (829 MB), OpenPGP-Prüfung gegen den festen Build-Schlüssel, sicheres Entpacken, pacman-Konfiguration, Keyring, `pacman -Syu`, Benutzer `aether`, Selbsttest | bestanden: Download vom Spiegel de3, Signatur geprüft, 6 Einrichtungsschritte, 9/9 Selbsttest-Punkte (Architektur, Distribution, pacman, DNS, HTTPS, Prozesse, Paket, Persistenz, Benutzer); 4 min 26 s |
| RootFS, PRoot, pacman | `ArchEndToEndTest` (vorhandene Instanz): `uname -m` = aarch64, `/etc/os-release` = Arch Linux ARM, pacman 7.1.0, Prozesse/Pipes/Signale, Persistenz über neue PRoot-Prozesse | bestanden |
| Paketinstallation | Selbsttest installiert `tree`; `SetupPipelineEndToEndTest` (Profil Desktop) führt alle Stufen echt aus: pacman-Init, Größenmessung, Pakete, Benutzer, Überprüfung, Marker | bestanden (35 s) |
| Netzwerk und DNS | Selbsttest: `getent hosts archlinuxarm.org`, HTTPS mit curl (200), `pacman -Sy` über alle Repos; unter `--loopback-bind` | bestanden |
| Terminal | `GuestPtyEndToEndTest`: echtes PTY (`termux.c`) + Termux-Emulator; 256 Farben/True Color, UTF-8 und breite Zeichen, Resize (`stty size` = 40 132), htop (F10), tmux mit Teilung, Neovim mit Umlauten/CJK, zsh, fish | 4/4 bestanden |
| KDE-Desktop | `DesktopEndToEndTest`: Xvnc nur über Unix-Socket (0600), falsches/fehlendes Passwort abgelehnt, kein abstrakter X11-Socket, Bild gezeichnet, Größenänderung 1280×800 → 1024×640, `-FrameRate=30` | 5/5 bestanden |
| Desktop-Viewer und Tastatur | RFB-Client der App gegen echtes TigerVNC: deutsches Layout, `äöüÄÖÜß@€µ{}[]\|~` kommt im Gast korrekt an | bestanden |
| Zwischenablage | Android → Linux „Grüße aus Android – 😀 ok“, Linux → Android „Linux sagt: Größe ✓“ (Extended Clipboard, UTF-8) | bestanden |
| Audio | PulseAudio → FIFO → App: 4,7 MiB PCM in ≈25 s | bestanden |
| Prozessbeendigung | Desktop-Stopp: 0 Prozesse übrig. `InstanceBackupEndToEndTest`: 4 Prozesse inkl. per `setsid` gelöstem Daemon gefunden und in 33 ms beendet, 0 übrig | bestanden |
| Instanzverwaltung | Distribution/Architektur aus dem RootFS erkannt, Prozesse mit PSS | bestanden |
| Backup | 193 348 Einträge, 5 129 MiB → 2 321 MiB Archiv in 169 s, SHA-256, Prüfung in 18 s | bestanden |
| Wiederherstellung | In eine Kopie in 24 s, Baumvergleich vollständig, Befehle in der Kopie (`su aether …`) | bestanden |

### Unit- und Robolectric-Tests nach Bereich

| Bereich | Tests (Auswahl) |
|---|---|
| Erstinstallation / Setup | `SetupPipelineTest` (Fortsetzen, Abbruch, fehlgeschlagene Prüfung nie „erfolgreich“, Speichermangel), `SetupWizardUiTest`, `ProfileSizesTest` |
| RootFS | `RootfsExtractorTest`, `ArchiveEntryPolicyTest`, `SignatureVerifierTest`, `ArchConfiguratorTest` |
| PRoot | `ProotCommandBuilderTest`, `LinuxEnvironmentTest`, `LaunchSpecTest`, `ElfInspectorTest` |
| Terminal / Tastatur | `TerminalShortcutsTest`, `TerminalSizeTest`, `TerminalLogTest`, 18 Testklassen der Termux-Engine |
| Mehrere Sessions | `WorkspaceLayoutTest` (Tabs, Teilung, Layout überlebt Navigation) |
| Desktop / Maus / Touch | `RfbClientTest`, `KeyTranslatorTest`, `ViewportTest` (Zoom, Zeigerabbildung), `DisplayModeCalculatorTest`, `DesktopSessionConfigTest`, `DesktopSupportTest` |
| Instanzen, Backup | `FileInstanceRepositoryTest`, `InstanceConfigTest`, `BackupRoundTripTest`, `InstanceProcessesTest` |
| App-Neustart | `FileInstanceRepositoryTest` (Neuladen), `SetupPipelineTest` (Stand aus `setup.json` fortsetzen), `ActiveInstanceTest` |
| Oberfläche | `AppShellUiTest`, `ScreensUiTest`, `ComponentsUiTest`, `NavigationTest`, `ViewModelTest` |
| Lifecycle | `ForegroundTrackerTest` (neu, s. u.) |

## In dieser Prüfung gefundene und behobene Fehler

Jeder Fehler wurde zuerst mit einem Test reproduziert (Test rot ohne Korrektur, grün mit ihr).

| # | Fehler | Folge | Korrektur | Test |
|---|---|---|---|---|
| F-1 | `RfbClient` prüfte Rechtecke des Servers nicht gegen den Bildpuffer | Raw überschrieb still die nächste Zeile; CopyRect mit Quelle außerhalb → `ArrayIndexOutOfBoundsException` im VNC-Thread → **App-Absturz** (`VncConnection` fing nur `IOException`) | Grenzprüfung → `IOException`; `VncConnection` fängt zusätzlich `RuntimeException` | `RfbClientTest`: „Rechteck außerhalb des Bildpuffers …“ |
| F-2 | Längen vom Server (ZRLE-Daten, Zeiger, Zwischenablage, Strings, entpackte Zwischenablage) wurden ungeprüft alloziert | `OutOfMemoryError` bei fehlerhaften oder böswilligen Daten aus dem Gast | Obergrenzen vor der Allokation (Zwischenablage 10 MiB wie angekündigt, Zeiger 256×256, ZRLE ≤ Rechteckgröße + 1 MiB) | wie F-1 (ZRLE `Int.MAX_VALUE`, Zeiger 4000×4000) |
| F-3 | `DesktopSession.start`: Ausnahme aus der Vorbereitung (Instanz gerade für Sicherung gesperrt, `resolv.conf` nicht schreibbar) im App-Scope ungefangen | **App-Absturz**; Zustand blieb „Startet“ | Startfehler → `DesktopState.Failed`; zusätzlich protokolliert ein `CoroutineExceptionHandler` im App-Scope statt abzustürzen | `DesktopSessionFailureTest` |
| F-4 | Foreground Service: Freigabe vor `startForeground()` rief `stopService()` auf; `onStartCommand` stoppte ohne `startForeground()` | Android beendet die App, wenn ein per `startForegroundService()` gestarteter Dienst vor `startForeground()` endet (AOSP `ActiveServices`). Auslöser: Sitzung oder Desktop endet sofort | Dienst ruft immer zuerst `startForeground()` auf und stoppt sich dann selbst; der Tracker stoppt nur einen bereits laufenden Dienst | `ForegroundTrackerTest`; auf dem Gerät `ForegroundLifecycleInstrumentedTest` (neu, nicht ausgeführt) |

F-4 ist aus dem Android-Quelltext abgeleitet und mit Robolectric geprüft. Der Absturz selbst
wurde mangels Gerät nicht beobachtet.

## Suche nach Problemstellen

| Suche | Ergebnis |
|---|---|
| TODO, FIXME, XXX, HACK | keine im Quelltext der App-Module |
| Platzhalter | `applicationId = "org.aetherlinux"` ist vorläufig (O-09); sonst keine |
| Mock-Implementierungen | nur in Tests und klar beschrifteten Vorschauen (`PreviewDashboardState`, „Beispielwerte nur für Vorschauen und UI-Tests“) |
| Nicht verbundene UI-Elemente | keine; deaktivierte Schaltflächen nur zustandsabhängig (z. B. „Abbrechen“ während des Abbrechens) |
| Unbehandelte Exceptions | F-1, F-3 behoben; Threads `aether-vnc`, `aether-audio`, `aether-vnc-send` fangen ihre Fehler |
| Memory Leaks | `DesktopView` meldet Zwischenablage-Listener ab, trennt VNC und gibt die Bitmap frei; ViewModels halten keine Views. Kein Heap-Profiling durchgeführt |
| Race Conditions | F-4 behoben. Instanz-Lebenszyklus läuft je Instanz unter einem `Mutex`, die Desktop-Sitzung unter eigenem `Mutex` |
| Prozess-Leaks | PRoot mit `--kill-on-exit`; Stopp über `/proc`-Scan inkl. gelöster Daemons (E2E: 0 übrig) |

## Fehlgeschlagene Tests

Keine im abschließenden Lauf. Während der Prüfung schlug ein Desktop-E2E-Lauf beim Kompilieren
fehl, weil eine gerade angelegte Testdatei einen falschen Import hatte (Fehler beim Schreiben des
Tests, nicht der App). Nach der Korrektur bestanden 5/5.

## Nicht durchführbare Tests

| Test | Grund |
|---|---|
| Alle Instrumentationstests (`NativeProbeInstrumentedTest`, `ProotInstrumentedTest`, `ForegroundLifecycleInstrumentedTest`) | kein ARM64-Android-Gerät; ein Emulator bräuchte KVM und ein ARM64-Image. Die Tests werden nur kompiliert |
| PRoot unter Android-SELinux, W^X, seccomp | nur auf dem Gerät |
| Phantom-Prozess-Limit (32 Kindprozesse, O-01) | nur auf dem Gerät |
| Physische Tastatur, Touchpad, Maus, Touch am echten Gerät | Logik ist getestet (Tastenübersetzung, Viewport, Kürzel), echte Eingabegeräte fehlen |
| Android-Lifecycle (Prozess im Hintergrund beendet, Bildschirm aus, Split-Screen, Konfigurationswechsel) | Robolectric deckt Layouts ab, nicht das echte Verhalten von Fire OS |
| App-Neustart während einer Installation auf dem Gerät | Fortsetzen ist auf der JVM getestet (`SetupPipelineTest`), nicht der Prozesstod durch Android |
| SAF-Anbieter (Downloads, USB, Cloud) für Export/Import | nur auf dem Gerät |
| Leistung (CPU, RAM, Akku, Startzeiten, Latenzen) | nur auf dem Gerät; Zeiten unter qemu-user sind nicht aussagekräftig |
| Diagnosebericht auf dem Gerät (Sammeln, `logcat`, Export über SAF), Absturzbericht nach echtem Absturz | nur auf dem Gerät; Hardware-Testplan A7 und H10 |
| Release-Workflow (`release.yml`) | nie ausgelöst (kein Tag); lokal nur `actionlint` und die Skripte einzeln. Signatur mit echtem Schlüssel aus GitHub Secrets ungetestet |

## Bekannte Einschränkungen

- **KDE Plasma als vollständige Sitzung (Plasma-Shell, KWin) läuft nicht** (ADR-032): Plasma 6.8
  braucht einen GPU-Render-Node, den Android Apps nicht gibt. Der Desktop besteht aus Openbox,
  tint2 und KDE-Anwendungen (Dolphin, Konsole, Kate, Systemeinstellungen) über TigerVNC.
- Kein systemd, kein Docker/Podman/Flatpak, keine Kernelmodule, kein `sudo`, kein `strace`.
- Software-Rendering (llvmpipe), keine GPU-Beschleunigung.
- PRoot ist keine Sicherheits-Sandbox (ADR-040).
- Nur Arch Linux ARM installierbar; Debian/Ubuntu/Fedora/Alpine nur vorbereitet.
- Weitere offene Punkte: [docs/OPEN-ISSUES.md](docs/OPEN-ISSUES.md).

## Notwendige Tests auf echter Hardware (Amazon Alexa Tablet 12 Pro)

Ausführlicher, ohne ADB durchführbarer Ablauf: [docs/HARDWARE-TESTPLAN.md](docs/HARDWARE-TESTPLAN.md).
Die folgende Liste beschreibt die Gates mit ADB/Instrumentierung für Entwickler.

In dieser Reihenfolge; jeder Punkt ist ein Gate aus der [ROADMAP](ROADMAP.md):

1. **G1** – `./gradlew connectedDebugAndroidTest`: `NativeProbeInstrumentedTest`
   (W^X, `execve` aus `nativeLibraryDir`, ptrace, SELinux) und
   `ForegroundLifecycleInstrumentedTest`.
2. **G2** – `ProotInstrumentedTest`: PRoot verfolgt Programme, PTY-Shell läuft.
3. **Setup** – Assistent mit jedem Profil frisch; Abbruch und Fortsetzen während Download und
   Paketinstallation; App mitten in der Installation beenden (O-51).
4. **G3/G3T** – Terminal: QWERTZ, AltGr, Meta-Taste, Eingabelatenz, IME, mehrere Tabs und Teilung,
   32-Prozess-Grenze mit `make -j`.
5. **G4** – Instanzen starten/stoppen, Signale an PRoot, Sicherung über SAF (Downloads, USB),
   Wiederherstellung, Dauer großer Sicherungen.
6. **G5** – Desktop startet in < 60 s, Dolphin/Konsole/Kate nutzbar, Fenster flüssig bei
   1920×1200, Touch (direkt/Trackpad), Touchpad-Gesten, Maus, Zwischenablage, Stopp beendet alles.
7. **Lifecycle** – App in den Hintergrund, Bildschirm aus, Split-Screen und freie Fenster,
   „Alle beenden“ in der Benachrichtigung, Neustart der App bei laufender Sitzung.
8. **Leistung** – je Profil CPU-Wert der Übersicht, Akkustand vorher/nachher (O-57).
