# Architekturentscheidungen (ADR-Log)

Format: Kontext → Entscheidung → Konsequenzen. Status: *angenommen*, *vorläufig* (bis Gerätemessung), *ersetzt*.

## ADR-001 – Lizenz GPL-3.0-or-later
**Status:** angenommen · Das Repository enthielt bereits eine GPLv3-`LICENSE`.
Geplante Fremdkomponenten sind kompatibel: PRoot (GPL-2.0-or-later), talloc (LGPL-3.0),
Termux:X11-Servercode (GPL-3.0), Termux terminal-view/terminal-emulator (Apache-2.0, mit
GPLv3 kompatibel). Proprietäre SDKs sind ausgeschlossen.

## ADR-002 – targetSdk 36, Binaries als `lib*.so` in der APK
**Status:** vorläufig (Gate G1)
**Kontext:** targetSdk ≥ 29 verbietet `execve()` aus dem Datenverzeichnis; `mmap(PROT_EXEC)`
und `execve()` aus `nativeLibraryDir` bleiben erlaubt.
**Entscheidung:** targetSdk 36 (Android 16), minSdk 29. PRoot, Loader und Hilfsprogramme
werden als `lib*.so` in `jniLibs/arm64-v8a` ausgeliefert und nach `nativeLibraryDir` extrahiert.
**Konsequenzen:** Modernes Plattformverhalten, store-fähig. Abhängigkeit von R-01.
Notfall-Variante targetSdk 28 (A-4) bleibt dokumentiert, wird aber nicht gebaut.

## ADR-003 – PRoot als erstes Backend hinter `RuntimeBackend`-Interface
**Status:** angenommen
**Entscheidung:** PRoot (Termux-Fork, wegen Android-Anpassungen: `--link2symlink`,
`--sysvipc`, Loader-Handling) wird selbst mit dem NDK gebaut – **ohne** Laufzeitabhängigkeit
von Termux. Der Zugriff erfolgt nur über ein Interface, damit ein QEMU- oder
Namespace-Backend nachgerüstet werden kann.

## ADR-004 – Offizielles Arch-Linux-ARM-aarch64-Tarball, signaturgeprüft
**Status:** angenommen
**Entscheidung:** Quelle ist `ArchLinuxARM-aarch64-latest.tar.gz` von archlinuxarm.org.
Prüfung über GPG-Signatur gegen einen in der App gepinnten Schlüssel (nicht nur MD5).
Download nur auf ausdrückliche Nutzeraktion. Keine eigenen vorgefertigten Images im ersten Schritt.

## ADR-005 – Desktop: verschachteltes `kwin_wayland` in App-eigenem X11-Server, llvmpipe zuerst
**Status:** ersetzt durch ADR-030/032 (Nested-KWin braucht DRI3/GBM, siehe ADR-032)
**Kontext:** Plasma ≥ 6.8 ist Wayland-only; kein DRM/KMS, kein `/dev/dri`, kein logind;
Mali-GPU ohne freien Treiberzugang.
**Entscheidung:** Ein X11-Server in der App rendert in eine Android-`Surface`; darin läuft
`kwin_wayland --x11-display` als Fenster; Plasma und Apps sind Wayland-Clients, X11-Apps
laufen über Xwayland. Rendering zunächst mit Mesa llvmpipe.
**Alternativen:** KWin `--virtual` + KRdp/VNC; eigener Wayland-Host (langfristig).

## ADR-006 – Hintergrundbetrieb über Foreground Service `specialUse`
**Status:** angenommen
`dataSync`/`mediaProcessing` haben seit Android 15 Zeitlimits. `specialUse` mit Begründung
(„Ausführung einer vom Nutzer gestarteten Linux-Sitzung“) passt. Kein Autostart beim Booten.

## ADR-007 – Keine Telemetrie, keine Netzwerkzugriffe ohne Nutzeraktion
**Status:** angenommen
Keine Analytics-, Crash-Reporting- oder Werbe-SDKs. Diagnosedaten (Probe, Logs) werden nur
lokal angezeigt und können vom Nutzer aktiv geteilt werden.

## ADR-008 – Projektinitialisierung „Docs + Probe zuerst“, Gradle-Projekt in Phase 1
**Status:** umgesetzt (Phase 1: Gradle-Projekt mit CI angelegt)
**Kontext:** In der Phase-0-Umgebung sind Android SDK/NDK nicht verfügbar (Download-Hosts
nicht erreichbar); ein ungetestetes Gradle-Gerüst einzuchecken wäre unseriös.
**Entscheidung:** Phase 0 liefert Dokumentation und das nativ testbare Prüfprogramm.
Das Android-Projekt wird in Phase 1 mit CI (GitHub Actions, dort SDK/NDK verfügbar) angelegt,
sodass es ab dem ersten Commit gebaut und geprüft wird.

## ADR-009 – Nur arm64-v8a
**Status:** angenommen
Zielhardware ist AArch64-only; Arch ARM `aarch64`. Keine x86- oder armeabi-v7a-Builds.

## ADR-010 – Kein systemd als Init; eigener Sitzungsstarter
**Status:** angenommen
systemd kann unter PRoot nicht als PID 1 laufen. Aether startet `dbus-daemon --session`,
PipeWire/WirePlumber und die Desktop-Sitzung direkt.

## ADR-011 – targetSdk 36, compileSdk 37.2, minSdk 29
**Status:** angenommen (Phase 1)
**Kontext:** Die aktuellen AndroidX-/Compose-Bibliotheken (BOM 2026.12.00, Compose 1.13)
verlangen beim Bauen compileSdk ≥ 37.1 (Build-Fehler `checkDebugAarMetadata`).
**Entscheidung:** `targetSdk = 36` (Android 16, bestimmt das Laufzeitverhalten),
`compileSdk = 37` mit Minor-Level 2 (stabile Plattform `android-37.2`, nur Compile-Zeit-API),
`minSdk = 29` (ab Android 10 gilt dieselbe W^X-Politik; kleinere Werte bringen nichts).
Lint-Hinweis `OldTargetApi` ist in `lint.xml` bewusst unterdrückt.

## ADR-012 – Manuelle Dependency Injection statt Hilt/Koin
**Status:** angenommen (Phase 1)
**Kontext:** Wenige, langlebige Abhängigkeiten; AGP 9 mit eingebautem Kotlin; Hilt benötigt
KSP/Annotation Processing und ein zusätzliches Gradle-Plugin.
**Entscheidung:** Ein expliziter `AppContainer` (Interface + `DefaultAppContainer`) in
`:app`, ViewModels über `viewModel { … }`-Initializer. Konstruktorinjektion überall, damit
Klassen ohne Container testbar sind.
**Konsequenzen:** Kein Codegenerator, schneller Build. Bei deutlich wachsendem Graph
(Phase 4+) wird Hilt erneut bewertet.

## ADR-013 – Kein JNI in Phase 1
**Status:** abgelöst durch ADR-024 (Phase 2)
Prozessstart (`ProcessBuilder`), Seitengröße (`Os.sysconf`), ELF-Prüfung (Kotlin) und
Speicherabfragen (`StatFs`, `ActivityManager`) brauchen kein JNI. JNI kommt erst, wo es
unvermeidbar ist: PTY für das Terminal (Phase 3) und Display-Server (Phase 5).

## ADR-014 – Native Programme als CMake-Executables mit Dateinamen `lib*.so`
**Status:** angenommen (Phase 1)
**Kontext:** Nur `lib*.so` aus `jniLibs` werden nach `nativeLibraryDir` extrahiert, dem
einzigen Ort mit erlaubtem `execve()` (targetSdk ≥ 29).
**Entscheidung:** `add_executable` mit `OUTPUT_NAME libaetherprobe.so`, Ausgabe in
`CMAKE_LIBRARY_OUTPUT_DIRECTORY`; AGP paketiert und strippt die Datei wie eine Bibliothek.
`packaging.jniLibs.useLegacyPackaging = true` erzwingt `extractNativeLibs=true`. Gebaut als
PIE mit `-z max-page-size=16384` (16-KB-Seiten) und `-z noexecstack`. Dieselbe Methode wird
in Phase 2 für `libproot.so` und `libproot-loader.so` verwendet.
**Verifiziert:** APK-Inhalt mit `file`/`llvm-readelf`/`apkanalyzer` geprüft (TESTLOG T-12).

## ADR-015 – Modulschnitt: reine JVM-Logik, dünne Android-Schicht
**Status:** angenommen (Phase 1)
13 Gradle-Module nach Verantwortung (ARCHITECTURE.md §8). Logik liegt in reinen
Kotlin/JVM-Modulen (schnelle Unit-Tests ohne Emulator); Android-Bibliotheken
(`:storage`, `:compat`, `:runtime:nativeprobe`) kapseln nur Plattformzugriffe.
Gemeinsame Build-Konfiguration in `build-logic/` (Convention-Plugins), Versionen in
`gradle/libs.versions.toml`.

## ADR-016 – Keine Berechtigungen, keine Sicherung von App-Daten
**Status:** teilweise abgelöst durch ADR-026 (Berechtigungen); Backup-Ausschluss gilt weiter
Die App fordert in Phase 1 keine Berechtigung an (auch nicht `INTERNET`). Cloud-Backup und
Gerät-zu-Gerät-Übertragung sind über `dataExtractionRules`/`fullBackupContent` vollständig
ausgeschlossen (`allowBackup=false` allein wirkt ab Android 12 nicht mehr auf D2D-Transfers).
Versteckte Systemeinstellungen (z. B. der Phantom-Prozess-Schalter) werden nicht gelesen –
nur öffentliche APIs.

## ADR-017 – PRoot und talloc aus Quelltext in `third_party/`, Build mit CMake
**Status:** angenommen (Phase 2)
**Kontext:** Vorgebaute PRoot-Binaries (Termux-Pakete) würden eine Termux-Abhängigkeit und
ungeprüfte Binärdateien einführen.
**Entscheidung:** Quelltext des Termux-PRoot-Forks (Commit `3135229`, GPL-2.0+) und von
talloc 2.4.2 (LGPL-3.0+, per SHA-256 geprüftes Ubuntu-Orig-Tarball) liegen in `third_party/`.
`runtime/prootnative` baut daraus mit CMake/NDK zwei *Programme*:
`libproot.so` (PIE) und `libproot-loader.so` (statisch, `-nostdlib`, Text an
`LOADER_ADDRESS` aus `arch.h`, `--no-gc-sections`, damit `pokedata_workaround` erhalten bleibt).
`loader-info.c` (Offset des Workarounds) wird beim Build per `nm` erzeugt statt aus Termux
übernommen. Der eingebettete Loader ist deaktiviert (`PROOT_UNBUNDLE_LOADER`), PRoot findet
ihn über `PROOT_LOADER` in `nativeLibraryDir` (W^X, ADR-002). Dieselbe CMake-Datei baut auf
einem Linux-Host (CI-Rauchtest, E2E-Test). Eigene Patches: `third_party/README.md`.

## ADR-018 – RootFS nur über HTTPS-Spiegel, Integrität über gepinnte OpenPGP-Signatur
**Status:** angenommen (Phase 2)
Arch Linux ARM veröffentlicht zum Tarball eine `.sig` (OpenPGP, Schlüssel
`68B3537F39A313B3E574D06777193F152BDBE6A6`, „Arch Linux ARM Build System“, identisch im
Paket `archlinuxarm-keyring`) und eine `.md5`. MD5 ist keine Integritätsgarantie und wird
nicht verwendet. Der öffentliche Schlüssel liegt als Ressource in `:rootfs`, die Prüfung
(BouncyCastle-Lightweight-API, kein JCA-Provider) verlangt exakt diesen Fingerabdruck,
lehnt widerrufene Schlüssel, Textsignaturen sowie MD5/SHA-1/RIPEMD-Hashes ab.
Nur Spiegel mit gültigem TLS-Zertifikat (`de3`, `ca.us`, `fl.us`, `mi.us`; geprüft
2026-12-16) – `os.archlinuxarm.org` leitet auf Spiegel um, von denen mehrere ungültige
Zertifikate haben. Fortsetzen abgebrochener Downloads per HTTP-Range; Umleitungen werden
manuell verfolgt und dürfen HTTPS nicht verlassen.

## ADR-019 – Eigener, sicherer Tar-Extraktor in Kotlin
**Status:** angenommen (Phase 2)
Android-Apps können keine Eigentümer setzen, keine Gerätedateien anlegen und (unter
SELinux) keine Hardlinks im Datenverzeichnis. `RootfsExtractor` (commons-compress):
normalisiert Pfade, verweigert `..`/absolute Pfade, schreibt nie durch Symlinks
(Elternpfade werden ohne Folgen geprüft), lehnt Symlinks ab, die relativ aus dem RootFS
zeigen, **kopiert** Hardlinks, überspringt FIFOs/Geräte, entfernt setuid/setgid und setzt
Verzeichnisrechte erst am Ende. Entpackt wird in ein Staging-Verzeichnis und erst nach
Erfolg (0 abgelehnte Einträge) atomar verschoben. Gemessen: 49 104 Einträge, 2,1 GB, 0 abgelehnt.

## ADR-020 – Gast-Konfiguration: pacman ohne Sandbox, DNS aus Android, HTTPS-Spiegel
**Status:** angenommen (Phase 2)
`ArchConfigurator` schreibt beim Installieren:
`pacman.conf` mit `DisableSandboxFilesystem`/`DisableSandboxSyscalls` (Landlock/seccomp von
pacman ≥ 7 schlagen unter PRoot fehl), ohne `CheckSpace` (statfs unter PRoot unzuverlässig),
`DownloadUser` auskommentiert (kein setuid/`setgroups`); `mirrorlist` nur mit HTTPS-Spiegeln;
`nsswitch.conf` `hosts: files myhostname dns` (ohne `resolve`/`mymachines`, da kein
systemd-resolved); `hosts`, `hostname`, `locale.conf` (`C.UTF-8`), `machine-id`.
`resolv.conf` wird **bei jedem Start** aus den DNS-Servern der aktiven Android-Verbindung
(`LinkProperties`) erzeugt; nur wenn Android keine liefert, werden 9.9.9.9/1.1.1.1 benutzt
(OPEN-ISSUES O-25). Die Ersteinrichtung (`ArchBootstrap`) initialisiert den Keyring
(`pacman-key --init`, `--populate archlinuxarm`), entfernt Kernel/Firmware-Pakete (unter
PRoot nutzlos, ~500 MB) und führt `pacman -Syu` aus.

## ADR-021 – AUR: vorbereitet, in Schritten Benutzer ↔ root, kein AUR-Helper
**Status:** angenommen (Phase 2)
`makepkg` verweigert root, `sudo` funktioniert unter PRoot nicht (setuid wird nicht
ausgewertet). `/usr/local/bin/aether-aur-build` zerlegt einen Build in `fetch` (Benutzer),
`install-deps` (root, nur Paketquellen), `build` (Benutzer, `makepkg`), `install`
(root, `pacman -U`); die App startet jeden Schritt als eigenen PRoot-Prozess mit passender
Identität. Warnung, wenn `arch=()` weder `aarch64` noch `any` enthält. Keine rekursiven
AUR-Abhängigkeiten, kein yay/paru (bräuchten sudo).

## ADR-022 – Virtuelle Dateisysteme: echte Binds, Ersatzdateien nur bei Bedarf
**Status:** angenommen (Phase 2)
Gebunden werden `/dev`, `/proc`, `/sys`, ein App-eigenes Verzeichnis als `/dev/shm`,
`/dev/fd` und `/dev/std*`, ein leeres Verzeichnis über `/sys/fs/selinux` (sonst halten
Gast-Programme SELinux für aktiv). Ersatzdateien für `/proc/{loadavg,stat,uptime,version,
vmstat}`, `/proc/sys/kernel/cap_last_cap` und `inotify/max_user_watches` werden nur
gebunden, wenn die echte Datei für die App **nicht lesbar** ist (Android-SELinux) –
nicht pauschal, damit echte Werte erhalten bleiben. Keine Fake-Mounts für cgroups,
Kernelmodule oder systemd.

## ADR-023 – Paketkompatibilität wird angezeigt, nicht verschleiert
**Status:** angenommen (Phase 2)
`PackageCompatibility` kennzeichnet Pakete als unterstützt, eingeschränkt oder nicht
unterstützt (nicht unterstützt: systemd als Init/Dienste, docker/podman, flatpak, Kernel/dkms,
strace – ptrace ist durch PRoot belegt –, sudo; eingeschränkt: gdb, openssh-Server, base-devel). Es gibt keine Attrappen (`systemctl`-Ersatz o. ä.);
pacman-Hooks, die systemd brauchen, melden selbst „Skipped: Current root is not booted“.

## ADR-024 – PTY über eine kleine JNI-Bibliothek
**Status:** abgelöst durch ADR-027 (Phase 3); war angenommen in Phase 2, löste ADR-013 ab
Java kann kein Pseudo-Terminal öffnen. `libaetherpty.so` (≈ 10 KB, C, `-Werror`) stellt
`createSubprocess` (posix_openpt, fork, setsid, TIOCSCTTY, close_range, execve),
`setWindowSize`, `waitFor`, `sendSignal`, `close` bereit. Ein-/Ausgabe läuft über
`ParcelFileDescriptor`-Streams. Das Beenden schickt SIGHUP an die Prozessgruppe, nach 2 s
SIGKILL; PRoot läuft mit `--kill-on-exit`.

## ADR-025 – Eigener Terminal-Emulator statt Termux-Bibliothek
**Status:** abgelöst durch ADR-027 (Phase 3); war angenommen in Phase 2
Die Termux-`terminal-emulator`-Bibliothek gibt es nicht auf Maven Central (nur über
JitPack-Builds aus dem Termux-App-Repository); eine Kopie hätte eine große Fremdcodebasis
und eine Bindung an Termux-Code mitgebracht. `:engine:terminal`
enthält einen getesteten VT100/xterm-Teilumfang (UTF-8, CSI/OSC/DCS, alternativer Bildschirm,
Scrollbereiche, SGR 16/256/RGB, DEC-Linienzeichen, Bracketed Paste, Scrollback 2000 Zeilen),
der für Shell, `pacman`, `vim`, `nano`, `htop`, `less` genügt. Bekannte Lücken: breite
CJK-Zeichen/Emoji (O-27), Maus-Reporting.

## ADR-026 – Berechtigungen: INTERNET, Netzwerkstatus, Foreground Service `specialUse`, Benachrichtigungen
**Status:** angenommen (Phase 2)
`INTERNET` (RootFS-Download, pacman), `ACCESS_NETWORK_STATE` (DNS-Server der aktiven
Verbindung), `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE` (Installation und
Terminal-Sitzungen laufen weiter, wenn die App im Hintergrund ist – kein anderer FGS-Typ
passt), `POST_NOTIFICATIONS` (sichtbare Laufend-Benachrichtigung mit „Alle beenden“; ohne
Erlaubnis läuft der Dienst trotzdem). Der Dienst läuft nur, solange eine Sitzung oder
Installation aktiv ist (Referenzzählung), und startet nie von selbst.

## ADR-027 – Termux-Terminal-Engine aus Quelltext statt eigenem Emulator
**Status:** angenommen (Phase 3), löst ADR-024 und ADR-025 ab
Phase 3 verlangt einen vollständigen Emulator (tmux, Neovim, htop, breite Zeichen,
Maus-Reporting, Auswahl) und nach Möglichkeit eine etablierte Engine. Der eigene Emulator
(ADR-025) hätte dafür Jahre an Kompatibilitätsarbeit gebraucht. Gewählt: die
Terminal-Bibliotheken der Termux-App (`terminal-emulator`, `terminal-view`) – seit Jahren
mit genau diesen Programmen auf Android im Einsatz, mit Upstream-Tests.

- **Einbindung:** Quelltext von termux-app `master` @ `29e2f153` in `third_party/termux-terminal`,
  gebaut von `:engine:terminal-emulator` (inkl. `termux.c` → `libtermux.so`, 16-KB-Seiten) und
  `:engine:terminal-view`. Nicht JitPack (nicht reproduzierbar, fremde Build-Infrastruktur) und
  nicht v0.118.3: `master` enthält Korrekturen u. a. für verzögerte Ausgabe, die PgUp/PgDn-Termcap
  und einen 64-KB-Lesepuffer.
- **Lizenz:** Termux-App GPLv3 (Teile Apache-2.0 aus „Terminal Emulator for Android“), kompatibel
  mit Aether (GPL-3.0-or-later); die Gesamt-App ist damit GPLv3.
- **Änderung:** genau ein Patch (`third_party/termux-terminal/PATCHES.md`): PTY-Master über
  `ParcelFileDescriptor.adoptFd` statt Reflection auf `FileDescriptor.descriptor` (private API).
- **Keine Termux-Abhängigkeit zur Laufzeit:** nur die Bibliotheken; keine Termux-App, keine
  Termux-Pakete, kein `$PREFIX`. Gast-Programme kommen aus Arch Linux ARM über PRoot.
- **Anbindung:** `GuestTerminalSession` (Start sofort, SIGHUP→SIGKILL, Callbacks für
  Zwischenablage/Ende), `SessionManager` + `TerminalWorkspace` im Anwendungsscope.
- **Prüfung:** 147 Upstream-Tests; Host-E2E (T-30) mit demselben `termux.c` und Emulator gegen
  bash, zsh, fish, htop, tmux, Neovim im echten Arch-Gast.

## ADR-028 – Physische Tastatur, Bildschirmtastatur und Tastenkürzel
**Status:** angenommen (Phase 3)
- **Weiterleitung:** `MainActivity` umhüllt den `Window.Callback` und reicht Tasten an die
  fokussierte `TerminalView` (`TerminalKeyRouter`), bevor das Compose-Fokussystem Tab, Pfeile
  oder Esc als Fokusnavigation verbraucht. Der Callback läuft nach der IME-Stufe;
  Systemtasten (Zurück, Lautstärke, Home) behält Android. `ComponentActivity.dispatchKeyEvent`
  zu überschreiben verbietet Lint (RestrictedApi) – der Window.Callback ist öffentliche API.
- **Kodierung:** Termux-`KeyHandler` (xterm: F1–F12, Modifikator-Pfeile `CSI 1;5D`, Pos1/Ende,
  Bild↑/↓, Application-Cursor/-Keypad). Linkes Alt → ESC-Präfix (Meta), rechtes Alt (AltGr)
  komponiert Zeichen, Tottasten über `KeyCharacterMap` – deutsches QWERTZ funktioniert über
  die Android-Tastaturbelegung des Geräts.
- **App-Kürzel** nur mit Strg+Umschalt (plus Strg+Tab, Umschalt+Einfg, Strg+Plus/Minus/0), damit
  Strg+Buchstabe beim Programm bleibt. Erkennung über das Zeichen der Belegung
  (`getUnicodeChar`), nicht über Keycodes – auf QWERTZ liegt „+“ auf `KEYCODE_RIGHT_BRACKET`.
- **Bildschirmtastatur:** `stateAlwaysHidden`; eingeblendet nur nach Antippen und nur, wenn
  keine Hardware-Tastatur aktiv ist (`Configuration.keyboard`/`hardKeyboardHidden`). Beim
  Anschließen einer Tastatur wird sie ausgeblendet; `configChanges` verhindert Neuaufbau.
  Sondertastenleiste (Esc, Tab, einrastendes Strg/Alt/Umschalt, Pfeile, F1–F12) standardmäßig
  ebenfalls nur ohne Hardware-Tastatur.
- **Zurück-Taste** bleibt Android-Navigation (nicht Esc); Esc ist eine eigene Taste.

## ADR-029 – Schriften: Nerd Font mitgeliefert, eigene Schrift importierbar
**Status:** angenommen (Phase 3)
Mitgeliefert wird **JetBrains Mono Nerd Font Mono Regular** (nerd-fonts v3.5.1, SIL OFL 1.1,
2,5 MB): einheitliche Zeichenbreite (auch Powerline-/Nerd-Symbole einspaltig), deutsche
Umlaute, ß, €, Box- und Braille-Zeichen geprüft (fontTools). Alternativen: System-Monospace oder
eine per Storage Access Framework importierte TTF/OTF (geprüft mit `Typeface.Builder`, max.
32 MiB, nur im App-Speicher). Schriftgröße 6–40 sp über Strg+Plus/Minus, Pinch oder Einstellungen;
Größenänderung ändert Zeilen/Spalten und meldet sie per SIGWINCH.

## ADR-030 – Desktop: TigerVNC (Xvnc) über Unix-Socket, D-Bus ohne systemd, KDE-Anwendungen unter Openbox
**Status:** angenommen (Desktop-Phase)
**Kontext:** Gewünscht ist ein möglichst vollständiger KDE-Plasma-Desktop mit TigerVNC und
integriertem Viewer als bevorzugtem Backend. Plasma 6.8 läuft mit diesem Backend nicht (ADR-032).
**Entscheidung:**
- **Display:** TigerVNC `Xvnc` (X11-Server mit eingebautem VNC-Server) im Gast. Die Sitzung startet
  `aether-desktop session` (Ressource `aether-desktop.sh`, von der App nach `/usr/local/bin`
  geschrieben) als **ein** PRoot-Prozessbaum.
- **Fenster/Panel:** Openbox (kleiner X11-Fenstermanager, eigene Konfiguration mit deutschem Menü)
  und tint2 (Taskleiste mit Startern für Dolphin, Konsole, Kate, Systemeinstellungen, Uhr).
  KDE-Anwendungen laufen als X11-Clients (`QT_QPA_PLATFORM=xcb`) mit Breeze-Stil, Breeze-Icons
  und Breeze-Dark-Farben; `kded6` liefert KDE-Hintergrunddienste. Baloo-Indizierung ist aus.
- **D-Bus:** `dbus-run-session` – ein Sitzungsbus ohne systemd/logind, endet mit der Sitzung.
- **Rendering:** Mesa llvmpipe (`LIBGL_ALWAYS_SOFTWARE=1`). Hardwarebeschleunigung nur mit
  nachgewiesen nutzbarem DRM-Render-Node (`aether-desktop check` meldet `RENDER_NODE=`); Android
  gibt Apps keinen, daher derzeit nie.
- **Pakete:** `PackageProfiles.DESKTOP` (16 Pakete, keine Meta-Pakete wie `plasma`/`kde-applications`,
  kein Discover, kein Baloo-Index) + optional `DESKTOP_AUDIO` (`pulseaudio`, `libpulse`).
  Die Installation läuft sichtbar in einem Terminal (`pacman -Syu --needed`).
- **Sicherheit (nur lokal erreichbar):**
  - Xvnc ohne TCP-Port (`-rfbport -1`), nur Unix-Socket `vnc.sock` mit Modus 0600
    (`-rfbunixpath`, `-rfbunixmode 0600`) im privaten App-Verzeichnis `files/d/<hash>` (0700),
    im Gast als `/run/aether-display` eingebunden. Andere Apps erreichen das Verzeichnis nicht
    (Android-Sandbox, eigene UID, SELinux).
  - Zusätzlich `SecurityTypes VncAuth` mit **zufälligem Passwort pro Start** (nur im Speicher der App
    und als 0600-Datei während der Sitzung; wird beim Stopp gelöscht).
  - X11: `-nolisten tcp -nolisten local` (kein TCP, kein abstrakter Socket, den jede App erreichen
    könnte), MIT-Magic-Cookie über `xauth`.
  - PRoot-Erweiterung `--loopback-bind` (eigener Patch 0002) für den ganzen Sitzungs-Prozessbaum:
    jeder `bind()` auf eine Nicht-Loopback-Adresse wird auf 127.0.0.1/::1 umgeschrieben.
  - Sitzungskonfiguration wird geparst und validiert, nie per `source` ausgeführt; `umask 077`.
- **Steuerung:** Dateien im Display-Verzeichnis (`session.conf`, `vnc.passwd`, `ready`, `stop`).
  Stoppen: App legt `stop` an → Skript beendet Sitzung und Xvnc (TERM, nach 10 s KILL); danach
  beendet PRoot (`--kill-on-exit`) jeden Rest. Kein Desktop-Prozess bleibt zurück (E2E geprüft).
- **Audio (optional):** PulseAudio ohne Netzwerk-Module, `module-pipe-sink` mit
  `use_system_clock_for_timing` schreibt s16le/48 kHz/Stereo in die FIFO `audio.fifo`; die App spielt
  sie mit `AudioTrack` ab. PipeWire+WirePlumber wurde verworfen: WirePlumber lief ohne
  systemd/logind dauerhaft mit 100 % CPU, `pactl` bekam keine Verbindung.
**Alternativen:** Wayland mit labwc (headless, pixman) + wayvnc (`-u`, Unix-Socket) – geprüft und
lauffähig (Konsole wurde korrekt dargestellt), aber ohne Mehrwert gegenüber Xvnc (keine
Plasma-Shell möglich, zusätzlicher Compositor, Xwayland für X11-Programme nötig).

## ADR-031 – Desktop-Viewer: eigener RFB-Client, Eingabe als Zeichen-Keysyms
**Status:** angenommen (Desktop-Phase)
- **Client:** eigener RFB-3.8-Client (`engine/desktop/vnc`, ohne Android-Abhängigkeit, gegen echtes
  Xvnc getestet): VNC-Auth, Raw, CopyRect, ZRLE, DesktopSize/ExtendedDesktopSize
  (SetDesktopSize = dynamische Auflösung), LastRect, Cursor (Zeiger lokal gezeichnet),
  Zwischenablage klassisch und „Extended Clipboard“ (UTF-8). Keine Fremdbibliothek, kein JNI.
  Verbindung über `LocalSocket` (Dateisystem-Namespace) auf `vnc.sock`.
- **Tastatur:** Zeichentasten werden als das Zeichen gesendet, das die **Android**-Belegung erzeugt
  (deutsches QWERTZ inkl. AltGr und Tottasten, die lokal komponiert werden); Xvnc ordnet fehlende
  Keysyms selbst zu. Steuer-, Funktions- und Modifikatortasten als Keysyms; AltGr wird nicht
  weitergereicht (das Zeichen enthält ihn schon). Loslassen sendet genau den Keysym des Drückens.
  Im Gast wird zusätzlich `setxkbmap de` gesetzt (Anzeige in Anwendungen, eigene Kürzel).
- **Zeiger:** Maus absolut mit allen Tasten und Rad; Android-14+-Touchpad-Gesten (Zwei-Finger-Wischen
  = Scrollen, Spreizen = Zoom). Touch: „direkt“ (Tippen = Klick, langes Drücken bzw.
  Zwei-Finger-Tippen = Rechtsklick, Ziehen, zwei Finger = Scrollen, Spreizen = Zoom/Verschieben) oder
  „Trackpad“ (relativer Zeiger, langes Drücken hält die linke Taste).
- **DPI:** Skalierung (automatisch aus der Pixeldichte oder 100–300 %) setzt `-dpi` und `Xft.dpi`
  (96 × Skalierung) beim Start; Qt/KDE skaliert Schrift und Oberflächen danach.
- **Auflösung:** begrenzt (Standard 1920×1200 Pixel-Fläche) wegen Software-Rendering; folgt der
  Fenstergröße (Android 16 erzwingt frei skalierbare Fenster).

## ADR-032 – Warum keine Plasma-Shell (plasmashell/KWin) – Untersuchung mit Plasma 6.8.4
**Status:** teilweise abgelöst durch ADR-043 (Punkt 4: Bildausgabe ohne Render-Node ist jetzt gelöst);
die Befunde 1–3 und 5 gelten weiter
Geprüft im Arch-Linux-ARM-RootFS (Dezember 2026, Plasma 6.8.4, unter PRoot + qemu-user):
1. **X11-Sitzung:** existiert nicht mehr (`plasma-x11-session`, `kwin-x11` nicht im Repository).
2. **KWin verschachtelt in Xvnc (X11-Backend):** Abbruch „X11 server is missing support for DRI3 1.2+,
   which the nested X11 backend requires“ – auch mit `KWIN_COMPOSE=Q`/`O`.
3. **KWin verschachtelt in einem Wayland-Compositor:** in cage Abbruch (fehlendes
   `zwp_pointer_constraints_v1`); in sway (headless, pixman) „requires compositing … quit“ – das
   Wayland-Backend braucht GBM/dmabuf.
4. **`kwin_wayland --virtual`:** startet, die vollständige Plasma-Sitzung (plasmashell, kded6,
   Xwayland, Portal) läuft ohne systemd. **Aber** es gibt keinen Weg, das Bild auszugeben: der
   Screencast (PipeWire) braucht einen Render-Node-Allocator auch für MemFd-Puffer („Found no render
   device!“); `krfb-virtualmonitor` stürzt daraufhin ab (NULL-Framebuffer vor dem ersten Bild,
   Backtrace `rfbShowCursor`) und lauscht zudem fest auf 0.0.0.0. KRdp beruht ebenfalls auf dem KWin-Screencast (nicht separat getestet).
5. **plasmashell unter anderem Compositor/X11:** zeichnet nichts – `ScreenPool` erhält Bildschirme nur
   über das KWin-eigene Protokoll `kde_output_order_v1`.
**Folge:** Ein echter Plasma-Desktop braucht einen zugänglichen DRM-Render-Node; Android gibt Apps
keinen. Umgesetzt wird daher ADR-030: KDE-Anwendungen und -Dienste (Dolphin, Konsole, Kate,
Systemeinstellungen, kded6, Breeze) in einer X11-Sitzung mit Openbox/tint2. **KDE Discover** ist
nicht kompatibel (braucht PackageKit mit systemd-/polkit-Diensten bzw. Flatpak mit Namespaces) und
wird nicht installiert; Pakete installiert man mit pacman. Hardwarebeschleunigung: keine (kein
`/dev/dri`); virgl/Venus wären eine spätere Option.

## ADR-033 – Distributionen: Registry mit Unterstützungsstand, Arch Linux ARM bleibt primär
**Status:** angenommen (Instanzverwaltung)
`Distribution` (Modul `:rootfs`) beschreibt jede Distribution mit Id, Anzeigename,
Paketverwaltung (`PACMAN`/`APT`/`DNF`/`APK`, je mit nicht-interaktivem Installationsbefehl und
strenger Paketnamenprüfung), den `ID`/`ID_LIKE`-Werten aus `/etc/os-release` und einem
`SupportLevel`. **Nur Arch Linux ARM ist `SUPPORTED`** und hat eine `RootfsSource` mit
Signaturkette (ADR-018). Debian, Ubuntu, Fedora und Alpine Linux sind `PLANNED`: Erkennung und
Paketverwaltung sind vorbereitet, die vorgesehene RootFS-Quelle ist notiert (Debian: offizielles
Container-Image; Ubuntu: „Ubuntu Base“ mit SHA256SUMS + GPG; Fedora: Container-Base-Image mit
CHECKSUM + GPG; Alpine: „minirootfs“ mit `.asc`). Die App zeigt sie im Dialog „Neue Instanz“
deaktiviert an; `LinuxManager.createAndInstall` und `install` lehnen nicht installierbare
Distributionen ab. Eine Distribution wird erst `SUPPORTED`, wenn Quelle, Prüfkette und eine
eigene Ersteinrichtung (Gegenstück zu `ArchBootstrap`/`ArchConfigurator`) implementiert und getestet sind.

Die **installierte** Distribution und Architektur liest die App vom Host aus, ohne Gastprozess:
`/etc/os-release` (Symlinks werden wie im Gast aufgelöst, absolute Ziele relativ zum RootFS,
`GuestFiles.resolveFollowingLinks`) und `e_machine` aus dem ELF-Kopf von `/bin/sh`
(`ElfArchitecture`). So funktioniert die Anzeige auch bei gestoppter oder gesperrter Instanz und
für importierte Sicherungen fremder Distributionen.

## ADR-034 – Instanz-Lebenszyklus ohne Init-System; Prozesse über `/proc` zuordnen
**Status:** angenommen (Instanzverwaltung)
Unter PRoot gibt es kein Init-System (kein systemd, ADR-020). „Instanz starten“ bedeutet deshalb
ehrlich: Konfiguration anwenden (`/etc/resolv.conf`, `/etc/hostname`, `127.0.1.1` in `/etc/hosts`,
Umgebung), einen Probelauf (`true`) unter PRoot und – falls konfiguriert – ein **Autostart-Skript**
als überwachten Prozess ausführen (Ausgabe sichtbar). Ohne Autostart laufen nach dem Start keine
Prozesse, bis ein Terminal oder der Desktop geöffnet wird; die App zeigt „läuft“, solange die
Instanz gestartet ist oder Prozesse hat. Der Kernel-Hostname (`uname -n`) bleibt der von Android.

**Zuordnung von Prozessen** (`InstanceProcesses`, `:runtime:process`): ein Prozess gehört zur
Instanz, wenn er ein PRoot-Prozess mit `--rootfs=<RootFS>` ist, von einem solchen abstammt, oder
wenn sein Arbeitsverzeichnis bzw. eine eingeblendete Datei (`/proc/<pid>/maps`) im RootFS liegt.
Letzteres erfasst Daemons, die sich per `setsid`/Doppel-`fork` lösen und unter `init` hängen.
Android zeigt Apps in `/proc` nur Prozesse der eigenen UID, fremde Prozesse werden nie berührt.
Speicher: `Pss` aus `/proc/<pid>/smaps_rollup` (geteilte Seiten anteilig), sonst `VmRSS`.

**Stoppen** in fester Reihenfolge: Desktop-Sitzung (sauberes Abmelden, ADR-030), Autostart,
Terminal-Sitzungen (SIGHUP/SIGKILL), dann SIGTERM an alle übrigen Gastprogramme, 5 s Frist,
SIGKILL an Verbliebene und zuletzt an die PRoot-Tracer. Vor jedem Signal wird die Startzeit
(`stat` Feld 22) verglichen, damit eine wiederverwendete PID nicht getroffen wird. Signale
sendet `android.os.Process.sendSignal` (eigene UID). Neustart = Stoppen + Starten; scheitert das
Stoppen, wird nicht neu gestartet.

**Konfiguration** (`InstanceConfig`, Teil der Instanz-Metadaten, rückwärtskompatibel): Hostname,
`LANG`, `TZ`, eigene DNS-Server (sonst die des Android-Netzwerks), Umgebungsvariablen (validiert;
von der Laufzeit verwaltete wie `PATH`, `HOME`, `LD_PRELOAD`, `PROOT_*` sind gesperrt),
Autostart-Skript und -Benutzer. Wirksam ab dem nächsten Prozessstart.

Alle zerstörenden Aktionen (Stoppen mit laufenden Programmen, Neustart, Terminal beenden,
Desktop stoppen, Wiederherstellen, Sicherung löschen, Instanz löschen, Sichern bei laufender
Instanz) verlangen eine Bestätigung in der App, die nennt, was beendet bzw. gelöscht wird.

## ADR-035 – Sicherungsformat: tar (POSIX/pax) + gzip mit Manifest und SHA-256-Prüfeintrag
**Status:** angenommen (Instanzverwaltung)
**Format** (`.aether-backup.tar.gz`, Modul `:backup`): ein gzip-Strom (Stufe 3) mit POSIX-Tar
(pax-Erweiterungen für lange und Nicht-ASCII-Namen und große Dateien). Erster Eintrag
`aether-backup/manifest.json` (Format, Version, Zeitpunkt, App-Version, Instanz-Metadaten inkl.
Konfiguration, erkannte Distribution/Architektur, Anzahl der Einträge und Inhaltsbytes für
Fortschritt und Platzbedarf), dann `rootfs/…` in deterministischer Reihenfolge (Verzeichnis vor
Inhalt, Namen sortiert), zuletzt `aether-backup/integrity.json`: SHA-256 über das Manifest und eine
kanonische Darstellung jedes Eintrags (Typ, Pfad, Rechte inkl. Sonderbits, mtime in Sekunden,
Größe, Symlink-Ziel, Inhalt). zstd wurde verworfen: keine reine Java-Implementierung in den
Abhängigkeiten, eine native Bibliothek wäre zusätzlicher Wartungs- und Prüfaufwand.

**Metadaten:** Rechte (inkl. setuid/setgid/sticky, soweit lesbar), Änderungszeiten und
Symlinks (absolut, relativ, hängend) werden exakt gesichert. Eigentümer werden als 0/0
gespeichert: auf Android gehören alle Dateien der App-UID; Eigentümer im Gast emuliert PRoot pro
Sitzung (`--root-id`/`--change-id`), sie stehen nicht im Dateisystem. PRoot-eigene Metadaten
(`.l2s.*` für Hardlinks unter `--link2symlink`, `.proot-meta-file.*`) sind gewöhnliche Dateien
und Symlinks und werden mitgesichert. Hardlinks gibt es im App-Datenverzeichnis nicht (SELinux).
Sockets und FIFOs werden übersprungen und gezählt; erweiterte Attribute werden nicht gesichert
(PRoot nutzt keine). Für den Eigentümer unlesbare Dateien/Verzeichnisse (`0000`) werden
vorübergehend lesbar gemacht und danach zurückgesetzt.

**Wiederherstellen:** in ein neues Staging-Verzeichnis `rootfs.restore`, mit den Regeln der
Installation (ADR-019: kein Pfad außerhalb, keine Symlink-Elternverzeichnisse, keine
Gerätedateien, doppelte Einträge = Fehler). Relative Symlinks, die das RootFS verlassen würden,
werden verworfen und gemeldet; setuid/setgid/sticky können auf dem Android-Dateisystem nicht
gesetzt werden und werden gezählt. Verzeichnisrechte werden zuletzt gesetzt. Der Prüfeintrag ist
Pflicht, danach darf nichts folgen, der gzip-Trailer (CRC32, Länge) wird gelesen. Erst wenn
Prüfsumme, Eintragszahl und Datenmenge mit Manifest und Prüfeintrag übereinstimmen, tauscht
`RootfsSwap` atomar: `rootfs → rootfs.old`, `rootfs.restore → rootfs`, `rootfs.old` löschen. Jeder
Fehler und jeder Abbruch löscht das Staging; das bisherige RootFS bleibt unverändert. Ein Absturz
zwischen den Umbenennungen wird beim nächsten App-Start erkannt und zurückgerollt. Vorher wird
der freie Speicher geprüft (Inhalt + 4 KiB je Eintrag + 64 MiB).

**Vorgänge** (`InstanceManager`): *Sicherung erstellen* (intern unter `files/backups/<id>/`, als
`.partial` geschrieben, `fsync`, vollständig zurückgelesen und geprüft, dann umbenannt),
*Exportieren* (neue Sicherung direkt in eine per Storage Access Framework gewählte Datei, danach
Prüfung durch erneutes Lesen; bei Fehler wird das Dokument gelöscht), *Sicherung exportieren*
(Kopie einer internen Sicherung + Prüfung), *Prüfen*, *Wiederherstellen* (intern oder SAF-Datei;
ersetzt das RootFS und übernimmt Konfiguration und Standardbenutzer aus der Sicherung),
*Importieren* (SAF-Datei als **neue** Instanz; bei Fehler wird sie wieder entfernt). Vor Sicherung
und Wiederherstellung wird die Instanz gestoppt (ADR-034) und für Prozessstarts gesperrt
(`LinuxManager.lock`, geprüft in `LinuxEnvironment.launchSpec`). Fortschritt (Bytes und Einträge),
Abbruch und verständliche Fehlermeldungen (Speicher voll, kein Zugriff, beschädigt, neuere
Formatversion) zeigt die App; ein Foreground Service hält den Vorgang am Leben.

**Korrektur an ADR-019 (Entpackregeln):** Nur `/` trennt Pfadteile; `\` ist unter Linux ein
gewöhnliches Namenszeichen. Die frühere Umwandlung `\` → `/` hat bei der Installation drei
systemd-Units mit `\x2d` im Namen falsch entpackt (O-47) und wurde durch den Host-E2E-Test der
Sicherung gefunden (Prüfsumme wich ab, TESTLOG T-35).

**Grenze:** Die Prüfsumme liegt im Archiv selbst. Sie erkennt Beschädigung, Kürzung und
versehentliche Änderungen, aber keine absichtliche Manipulation (wer das Archiv ändert, kann die
Prüfsumme neu berechnen). Eine importierte Sicherung ist deshalb so vertrauenswürdig wie ihre
Herkunft; die Sicherheitsregeln beim Entpacken gelten unabhängig davon.

## ADR-036 – Oberfläche: monochromes OLED-Designsystem, sechs Bereiche, adaptive Navigation
**Status:** angenommen (Oberfläche)

**Designsystem** (`ui/theme`, `ui/components`): Hintergrund reines Schwarz (`#000000`, spart auf
OLED Strom und hat maximalen Kontrast), Flächen in vier Grautönen (`#0A0A0A` … `#242424`),
Haarlinien `#1F1F1F`, Text weiß / `#A6A6A6` / `#7A7A7A`. Es gibt **keine Akzentfarbe**, keine
dynamischen Farben (Material You) und kein helles Thema; auch Fehler sind weiß. Zustände werden
deshalb nie allein über Farbe unterschieden, sondern über Form, Symbol und Text (`Tone`): aktiv =
gefüllter Punkt, bereit/inaktiv = Ring, beschäftigt = halb gefüllt, Achtung = Warndreieck – das
hilft auch bei Farbfehlsichtigkeit. Abstände über feste Stufen (`Spacing`: 2–48 dp), Rundungen
6/10/14/20/28 dp, technische Werte (Pfade, Rechte, IDs, Versionen) in JetBrains Mono, Fließtext in
der Systemschrift. Eigene Linien-Symbole (`AetherIcons`, 24-dp-Raster, 1,8 dp Strich) statt
`material-icons-extended` (sehr groß). Animationen nur die Standard-Zustandswechsel von Material 3.

**Bereiche:** Übersicht, Terminal, Desktop, Linux-Instanzen, Dateien, Einstellungen. Die alten
Bereiche „Kompatibilität“, „Runtime“ und „Info“ sind Unterseiten der Einstellungen.

**Navigation** nach der tatsächlichen Fenstergröße (`navLayoutFor`), damit Split-Screen und freie
Fenster (Android 16) richtig behandelt werden: ≥ 840 dp breit und ≥ 480 dp hoch → Seitenleiste mit
Beschriftung, Tastenkürzel und Statusfeld der aktiven Instanz; ≥ 600 dp breit oder niedrige
Querformat-Fenster → Leiste mit Symbolen und Kurzbeschriftung; sonst untere Leiste (Beschriftung nur
am gewählten Eintrag). Im Desktop-Vollbild ist keine Navigation sichtbar. Listen/Detail-Ansichten
(Instanzen ≥ 960 dp, Dateien ≥ 900 dp, Einstellungen ≥ 760 dp) zeigen beides nebeneinander.

**Tastatur:** Strg + **linke** Alt + 1…6 wechselt den Bereich. Das Kürzel wird in
`MainActivity.window.callback` vor dem Terminal- und Desktop-Router ausgewertet, damit es überall
gilt; die rechte Alt-Taste (AltGr) und Meta sind ausgenommen (deutsche Tastatur: AltGr+Ziffer
erzeugt Zeichen). Alle interaktiven Elemente sind mit Tab erreichbar und zeigen beim Fokus einen
2-dp-Rahmen; Maus/Trackpad bekommen den Hand-Zeiger, Rechtsklick öffnet Kontextmenüs.

**Keine Beispielwerte:** Systeminformationen der Übersicht kommen aus den echten Quellen
(`ActivityManager.MemoryInfo`, `StatFs`, `Build`, `/proc`-Zuordnung der Instanzprozesse,
os-release/ELF der Instanz, `SessionManager`, `DesktopManager`, Verfügbarkeit der Runtime). Feste
Beispielzustände gibt es nur in Compose-Previews und UI-Tests und sind dort als solche benannt.

**Verworfen:** eine Akzentfarbe für „läuft“ (verletzt die Vorgabe und wäre ohne Form nicht
barrierefrei); `NavigationSuiteScaffold` (zusätzliche Abhängigkeit, keine Seitenleiste mit
Statusfeld und Kürzeln); Jetpack Navigation (sechs feste Bereiche mit Zustand im ViewModel brauchen
keinen Back-Stack-Graphen).

## ADR-037 – Dateiverwaltung im Gast-Dateisystem
**Status:** angenommen (Oberfläche)

`GuestFileSystem` (Modul `:rootfs`, reines JVM) arbeitet auf dem RootFS einer Instanz, aber mit
**Gast-Pfaden**: Symlinks werden wie im Gast aufgelöst – absolute Ziele relativ zum RootFS, `..`
endet an `/` –, sodass ein Link nie in das Android-Dateisystem außerhalb der Instanz führt. Für das
letzte Pfadelement folgt keine Operation einem Link: Löschen entfernt den Link, nicht das Ziel;
Umbenennen benennt den Link um.

- **Lesen:** Auflisten (Ordner zuerst, versteckte Dateien optional), Eigenschaften (Typ, Größe,
  Rechte, Änderungszeit, Link-Ziel), Textvorschau bis 128 KiB mit Binärerkennung.
- **Schreiben** (nur wenn die Instanz nicht gesperrt ist – während Sicherung/Wiederherstellung ist
  alles schreibgeschützt): Ordner anlegen, umbenennen (atomar, ohne Überschreiben), löschen
  (Bestätigungsdialog nennt Inhalt bzw. erklärt Link vs. Ziel; `/` ist ausgeschlossen), Rechte
  setzen (rwx für Besitzer/Gruppe/Andere).
- **Import/Export über das Storage Access Framework**, keine Speicherberechtigung: Import schreibt
  in eine versteckte Teil-Datei und verschiebt sie danach atomar; bestehende Dateien werden nie
  überschrieben (`name (2).ext`); Abbruch räumt die Teil-Datei auf.
- **Terminal hier öffnen** startet eine Sitzung mit diesem Ordner als Arbeitsverzeichnis.

Neue Dateien gehören wie alles im RootFS der App-UID; im Gast erscheinen sie über PRoot als dem
Sitzungsbenutzer gehörend. Ein Texteditor ist nicht enthalten – dafür gibt es `nano`/`vim` im
Terminal und Kate im Desktop.

## ADR-038 – Einrichtungsassistent mit drei Profilen und persistentem Installationsstand
**Status:** angenommen (Ersteinrichtung)

Neue Instanzen entstehen nur noch über den Assistenten (`ui/setup`). Der alte Dialog „Neue Instanz“
wurde entfernt. Der Assistent öffnet sich beim ersten Start einmalig, solange keine Instanz existiert.
Danach ist er über „Instanz anlegen“, „Neue Instanz“ und „Im Assistenten öffnen“ erreichbar.
Er hat 15 Schritte:

1. Willkommen
2. Gerät
3. Android
4. CPU
5. PRoot
6. Speicher – Schritte 2–6 nutzen die echten Prüfungen von `CompatibilityChecker` und
   `ProotRuntime.availability()`. Ein FAIL sperrt „Weiter“, eine Warnung nicht.
7. Profil
8. Benutzer
9. Download
10. Signatur
11. Entpacken
12. pacman-Einrichtung
13. Pakete
14. Überprüfung
15. Abschluss – Schritte 9–15 folgen der laufenden Installation und lassen sich nicht anwählen.

**Profile** (`InstallProfile`, kumulativ):
- **Minimal:** Basis-RootFS plus nano, less, which, tar, gzip, unzip, wget, htop.
- **Developer:** zusätzlich base-devel, git, python, python-pip, nodejs, npm, gcc, make, rust,
  openssh, neovim, tmux.
- **KDE Plasma Desktop:** zusätzlich das Desktop-Paketprofil aus Phase 4: TigerVNC als
  Display-Backend, Openbox, tint2, Breeze, Dolphin, Konsole, Kate und Systemeinstellungen, angezeigt
  im integrierten Viewer. Die Plasma-Shell und KWin werden **nicht** installiert, weil sie unter PRoot
  ohne Render-Node nicht laufen (ADR-032). Das steht vor der Auswahl, im Abschluss und in einem Test,
  der `plasma-desktop`, `plasma-workspace` und `kwin` im Profil verbietet.

**Ablauf** (`SetupPipeline`, Modul `runtime/linux`, reines JVM):
- `RootfsInstaller` übernimmt Download (HTTP-Range-Fortsetzung), OpenPGP-Prüfung und Entpacken.
  Die Geschwindigkeit wird über ein gleitendes 5-s-Fenster gemessen, daraus die Restzeit berechnet.
- Danach laufen die Schritte von `ArchBootstrap` ohne Benutzer und Marker:
  `pacman-key --init/--populate`, Kernelpakete entfernen, `pacman -Syu`.
- Vor der Paketinstallation misst die Pipeline den Bedarf im Gast und vergleicht ihn mit dem freien
  Speicher. Dann installiert sie die Profilpakete und legt den Benutzer an.
- Die Überprüfung läuft immer vollständig im Gast. Sie prüft:
  - `uname -m` = aarch64 und `ID=archarm`
  - pacman und Schlüsselbund
  - `pacman -T` über alle Profilpakete
  - Versionsaufrufe aller Werkzeuge
  - Schreibtest und Benutzer
- Erst danach wird der Marker `/var/lib/aether/bootstrap-done` geschrieben.
- Den Fortschritt der Paketinstallation leitet die Pipeline aus der echten pacman-Ausgabe ab
  (`Packages (N)`, `… downloading...`, `installing …`).

**Persistenz** (`SetupStore`):
- `<instanz>/setup.json` wird atomar geschrieben und enthält:
  - Profil, Benutzer, Status (`RUNNING`, `FAILED`, `CANCELLED`, `INTERRUPTED`, `COMPLETED`)
  - aktuelle und erledigte Stufen, erledigte Gast-Teilschritte
  - Fehlerstufe und -schritt, Versuche, gemessene Größen, Prüfergebnisse
- `setup.log` enthält das vollständige Protokoll (bis 4 MiB, danach gekürzt).

**Fortsetzen:**
- Erledigte Stufen und Teilschritte werden übersprungen.
- Muss das RootFS neu entpackt werden, gelten alle Gast-Schritte wieder als offen.
- Abbruch speichert `CANCELLED`.
- Beim App-Start werden `RUNNING`-Stände ohne laufenden Auftrag zu `INTERRUPTED`.

**Nie fälschlich „fertig“:**
- `SetupRecord.isComplete` verlangt den Status `COMPLETED` **und** die Stufe FINISH.
- `LinuxManager` setzt die Instanz nur dann auf `READY`.
- Eine Instanz, die `READY` meldet, deren Stand aber unvollständig ist, wird beim Start auf `BROKEN`
  zurückgesetzt.

**Zurücksetzen** geht nur nach einem Bestätigungsdialog. Es löscht RootFS, Staging, Stand, Protokoll
und Instanz. Teilweise geladene Archive werden mitgelöscht, sofern keine andere Installation läuft.

## ADR-039 – Speicherbedarf aus den Paketdatenbanken, Nachmessung im Gast
**Status:** angenommen (Ersteinrichtung)

Die Schätzung vor der Installation stammt aus `profile-sizes.json`, erzeugt mit
`tools/profile-sizes/compute.py`. Quellen:
- `%CSIZE%` und `%ISIZE%` aus core, extra und alarm
- die lokale pacman-Datenbank des RootFS-Archivs
- die Archivgröße

Eine echte Instanz belegt rund 15 % mehr als die Summe der „Installed Size“. Daraus ergibt sich:

```
benötigt frei = max(Archiv + 1,15 × RootFS, 1,15 × (RootFS − Kernel) + 1,15 × Profil + Download) + 512 MiB
```

Die Daten veralten. Deshalb misst der Assistent nach der pacman-Einrichtung im Gast mit
`pacman -Sp --needed` und `pacman -Si` genau nach und bricht bei zu wenig Speicher ab, bevor pacman
beginnt. Die UI nennt das Datum der Daten. Statische Zahlen für Geräteeigenschaften gibt es nicht.
Speicher, RAM und ABI kommen immer vom Gerät.

## ADR-040 – Sicherheitsmodell: PRoot ist keine Sandbox, offene Dienste nur per Opt-in
**Status:** angenommen (Sicherheitsüberprüfung Dezember 2026, Details in [SECURITY.md](../SECURITY.md))

**Kontext:** Eine Überprüfung aller Angriffsflächen ergab elf Befunde (S-01 bis S-11). Der
wichtigste: Server aus Terminal oder Autostart lauschten auf `0.0.0.0` und waren aus dem WLAN
erreichbar. Nur die Desktop-Sitzung lief mit `--loopback-bind`.

**Entscheidung:**
- **PRoot gilt ausdrücklich nicht als Sicherheitsgrenze.** Gast-Code hat die Rechte der App.
  Schutzmaßnahmen richten sich gegen *Daten*, die die App verarbeitet: Archive, Sicherungen,
  Downloads, AUR-Metadaten, Terminalausgaben. Gegen Programme im Gast schützen sie nicht. Die
  App behauptet nirgends eine Isolation.
- **Loopback als Standard für alle Gast-Prozesse.** `LinuxEnvironment` setzt `--loopback-bind`,
  solange die Instanz keine LAN-Freigabe hat (`InstanceConfig.lanServers`, Standard `false`,
  Opt-in mit Warnung im Konfigurationsdialog). Die Desktop-Sitzung bleibt immer Loopback-only.
  Ältere Konfigurationen ohne das Feld werden als „nur lokal“ gelesen.
  Preis: Programme, die ausgehende Sockets ausdrücklich an `0.0.0.0` binden, scheitern ohne
  Freigabe (selten).
- **Fremde Sicherungen sind nicht vertrauenswürdig.** Das Manifest ist beim Entpacken eine harte
  Obergrenze. Importe und Wiederherstellungen aus Dateien übernehmen weder Autostart noch
  LAN-Freigabe. Interne Sicherungen der App selbst bleiben vollständig.
- **AUR-Metadaten sind nicht vertrauenswürdig.** Gelesen wird `.SRCINFO` statt
  `makepkg --printsrcinfo` (das den PKGBUILD ausführt). Abhängigkeitsnamen werden geprüft und
  nach `--` übergeben.
- **Keine Terminalinhalte im Android-Log** (`TerminalLog`), Größengrenzen für Downloads und
  Signaturen, Lizenztexte in der APK.

**Verworfen:**
- Seccomp- oder Landlock-Filter als zusätzliche Grenze: Unter PRoot hängt der Tracer schon am
  Prozess, und Landlock ist auf dem Zielkernel nicht nachgewiesen. Eine Scheinsicherheit soll
  nicht entstehen.
- Verschlüsselung oder Signatur von Sicherungen: bräuchte Schlüsselverwaltung. Offen als O-55.

## ADR-041 – Leistungsprofile und Ressourcenübersicht nur aus Messwerten
**Status:** angenommen (Leistungsüberprüfung Dezember 2026)

**Kontext:** Die Leistung sollte für Tablets mit begrenzten Ressourcen optimiert werden. Die
Untersuchung ergab, dass die großen Hebel schon im Code lagen oder Grenzen der Plattform sind:

| Bereich | Befund |
|---|---|
| Ausführung | Nativ ARM64 aus `nativeLibraryDir` (W^X), keine CPU-Emulation in der App; qemu-user nur in Host-Tests |
| Prozesse | `InstanceProcesses` findet Tracer, Nachfahren und verwaiste Daemons über `/proc` und beendet sie gestuft (SIGTERM, Wartezeit, SIGKILL, Schutz vor PID-Wiederverwendung); PRoot läuft mit `--kill-on-exit` |
| Hintergrund | Foreground Service (`specialUse`) nur, solange ein Terminal oder der Desktop läuft (`ForegroundRequests`); im Leerlauf keine eigenen Dienste, die Übersicht misst nur, solange sie sichtbar ist |
| Desktop | Größter Verbraucher ist das Software-Rendering (llvmpipe): Kosten wachsen mit Fläche, Bildrate und Animationen. „Desktop stoppen“ beendet Xvnc, Openbox, tint2, kded6 und alle KDE-Programme der Sitzung |
| VNC | Unix-Socket, Raw-Kodierung (am wenigsten CPU, Bandbreite ist lokal kein Engpass), inkrementelle Updates, Zeiger lokal gezeichnet |
| Terminal | Termux-Engine, Neuzeichnen nur bei Änderungen, Scrollback begrenzt (100–50 000 Zeilen) |
| Zwischenablage | Nur bei Änderung, Extended Clipboard überträgt Inhalte erst auf Anfrage |
| Dateisystem | PRoot übersetzt jeden Pfad-Systemaufruf im Tracer; das ist der Grundpreis ohne root und nicht abschaltbar |

**Entscheidung:**
- **Drei Leistungsprofile** (`PerformanceProfile`): *Akku sparen*, *Ausgewogen* (Standard) und
  *Leistung*. Sie setzen Desktop-Auflösungsgrenze (1280×800 / 1920×1200 / Bildschirm),
  VNC-Bildrate (15 / 30 / 60 fps), KDE-Animationen (aus / aus / an) und Terminal-Scrollback
  (1 000 / 5 000 / 20 000 Zeilen). Gespeichert wird kein Profilname: Ein Profil gilt als aktiv,
  wenn alle seine Werte eingestellt sind, sonst „individuell angepasst“. Die Standardwerte
  entsprechen *Ausgewogen*.
- **Bildrate serverseitig** über Xvnc `-FrameRate` (neuer `session.conf`-Schlüssel `FPS`,
  5–60, im Skript geprüft). So sucht der Server seltener nach Änderungen, statt dass nur der
  Client Bilder verwirft.
- **KDE ohne Funktionsverlust schlanker:** Nur `AnimationDurationFactor` in `kdeglobals` folgt
  dem Profil (`ANIMATIONS`, über `kwriteconfig6`). Dateiindizierung (Baloo) bleibt aus. Plasma-
  Shell und KWin laufen ohnehin nicht (ADR-032).
- **Ressourcenübersicht nur aus Messwerten:** RAM des Geräts (`ActivityManager.MemoryInfo`),
  Speicher der Gastprozesse (PSS, sonst RSS), Datenträger, CPU-Last der Gastprozesse der aktiven
  Instanz (Differenz von `utime+stime` aus `/proc/<pid>/stat`, in Prozent eines Kerns) und
  Akkustand (`BatteryManager`). Nicht angezeigt wird, was Android Apps nicht zuverlässig
  liefert: die Gesamt-CPU-Last des Geräts (`/proc/stat` ist seit Android 8 gesperrt) und der
  Akkuverbrauch je App. Beides erscheint auch nicht als Schätzung.

**Verworfen:**
- Verlustbehaftete VNC-Kodierungen (Tight/JPEG) als „Qualitätsstufe“: Über den lokalen Socket
  kostet das Kodieren und Dekodieren mehr CPU, als die kleinere Datenmenge spart. Die
  VNC-Qualität wird über Auflösung und Bildrate eingestellt.
- `QT_QUICK_BACKEND=software`: spart GL-Aufwand, aber Kirigami-Effekte (ShaderEffect) fehlen
  dann. Das wäre ein Funktionsverlust.
- Clientseitige Drosselung zusätzlich zu `-FrameRate`: doppelt, ohne zusätzlichen Nutzen.
- Leistungsangaben in Prozent oder Akkulaufzeit pro Profil: wurden nicht auf dem Zielgerät
  gemessen (O-57).

## ADR-042 – Reproduzierbarer Build, CI und Release nur als Entwurf
**Status:** angenommen (Veröffentlichungsvorbereitung Dezember 2026)

**Kontext:** Für die Veröffentlichung auf GitHub braucht das Projekt automatische Builds und
Prüfungen, Release-APKs mit Prüfsummen und eine Signatur, ohne dass Schlüssel im Repository
liegen. Nutzer sollen eine veröffentlichte APK aus dem Quelltext nachbauen können (GPL,
F-Droid). Zwei Builds desselben Stands in verschiedenen Verzeichnissen ergaben anfangs
unterschiedliche APKs: Die drei nativen Bibliotheken enthielten absolute Pfade (`__FILE__`,
Debug-Infos, den pfadabhängigen Hash-Ordner von CMake) und damit unterschiedliche Build-IDs.

**Entscheidung:**
- Native Builds (Convention-Plugin `aether.android.library`): `-ffile-prefix-map` für
  Projektwurzel und SDK, `-ffile-compilation-dir=.`; PRoot bildet zusätzlich sein
  CMake-Build-Verzeichnis ab (dort liegen erzeugte Header).
- `dependenciesInfo { includeInApk = false; includeInBundle = false }`: Der mit einem
  Google-Schlüssel verschlüsselte Abhängigkeitsblock ist nicht nachprüfbar.
- `distributionSha256Sum` im Gradle-Wrapper, Actions per Commit-SHA.
- CI bei jedem Push/PR; Release-Workflow nur bei Tags `v*`. Er prüft Tag gegen `versionName`,
  baut ohne Cache, signiert **optional** (nur wenn Secrets gesetzt sind) nachträglich mit
  `apksigner` (v2 + v3) und legt einen **Release-Entwurf** an. Veröffentlichen ist ein manueller
  Schritt.
- Die unsignierte APK wird immer mitgeliefert; `tools/release/compare-apks.sh` vergleicht den
  Inhalt ohne Signatur.

**Alternativen:** Signatur über Gradle-`signingConfig` mit Passwörtern aus Umgebungsvariablen
(verworfen: Gradle würde Signaturdaten in Build-Zwischenständen halten und die unsignierte,
vergleichbare APK fiele weg); automatisch veröffentlichte Releases (verworfen: Veröffentlichung
nur mit ausdrücklicher Zustimmung des Maintainers).

**Folgen:** Reproduzierbar ist die APK bei gleicher Werkzeugkette (JDK 21, SDK/NDK/CMake laut
`CONTRIBUTING.md`, Linux x86-64). `META-INF/version-control-info.textproto` enthält den
Git-Commit; nachgebaut wird deshalb aus einem Git-Checkout des Tags. Ohne Secrets enthält der
Entwurf nur die unsignierte APK, die Android nicht installiert.

## ADR-043 – Echte KDE-Plasma-6-Sitzung ohne GPU: KWin virtuell, udmabuf-Nachbildung, eigene RFB-Brücke
**Status:** angenommen (0.1.0-alpha.3); auf dem Zielgerät noch nicht getestet

**Kontext:** ADR-032 scheiterte an einem Punkt: KWin 6.8 findet ohne DRM-Render-Node kein
Render-Gerät („Found no render device!“), verweigert dann den Start ohne Compositing („The used
windowing system requires compositing … We are going to quit KWin now as it is broken“) und
liefert kein Bild nach außen. Plasma 6.8 gibt es nur noch für Wayland (`kwin-x11` und
`plasma-x11-session` fehlen im Arch-Linux-ARM-Repository). Untersucht wurde der KWin-Quelltext
v6.8.4 (`GpuManager`, `RenderDevice`, `UDmabufAllocator`, `VirtualBackend`, `ScreenShotDBusInterface2`,
`EisBackend`) und plasma-workspace v6.8.4 (`startplasma`, `startup.cpp`).

**Befund:**
1. Neben einem DRM-Render-Node kennt KWin ein **Software-Gerät**: Wenn `/dev/udmabuf` existiert,
   legt `RenderDevice::createSoftwareDevice` ein EGL-Gerät über `EGL_MESA_device_software`
   (Mesa llvmpipe) mit `UDmabufAllocator` an. `VirtualBackend::supportedCompositors()` liefert nur
   OpenGL; einen QPainter-Weg gibt es nicht mehr.
2. `UDmabufAllocator` legt den Speicher selbst als versiegelten memfd an und greift per `mmap`
   darauf zu; udmabuf macht daraus nur einen dma-buf für den Import in llvmpipe. Die Rückgabewerte
   von `DMA_BUF_IOCTL_SYNC` werden nicht ausgewertet. Android gibt Apps weder `/dev/dri` noch
   `/dev/udmabuf` (auch der Test-Host hat kein `CONFIG_UDMABUF`).
3. Das Bild ist über KWins D-Bus-Schnittstelle `org.kde.KWin.ScreenShot2.CaptureScreen` (Rohdaten
   über eine Pipe, Format QImage RGBX8888) erreichbar, Eingaben über
   `org.kde.KWin.EIS.RemoteDesktop.connectToEIS` (libei-Sender mit Tastatur, Zeiger, Touch und
   Text-Keysyms). Beides braucht nur den Sitzungsbus, kein PipeWire und keinen Netzwerk-Port.
4. Ohne systemd startet die Sitzung korrekt, wenn `kwin_wayland_wrapper --virtual … --xwayland
   --exit-with-session=<Skript>` zuerst läuft und das Skript erst nach dem Erscheinen von
   `org.kde.KWinWrapper` am Bus `startplasma-wayland` ausführt (`plasma_session` startet dann keinen
   zweiten KWin) und `~/.config/startkderc` `systemdBoot=false` enthält. Direkt gestartetes
   `startplasma-wayland` oder `plasma_session` erzeugt einen zweiten, verschachtelten KWin; der
   Bildschirm bleibt schwarz. Ohne die Umgebung aus `startplasma-wayland` brechen
   `kactivitymanagerd` und plasmashell ab.

**Entscheidung:**
- `aether-desktop session` mit `SESSION=plasma` (Standard der App): `dbus-run-session` →
  `kwin_wayland_wrapper --virtual --width/--height (logisch) --scale (aus der DPI, Viertelschritte)
  --xwayland --no-lockscreen`, danach `startplasma-wayland`. Keine Simulation: Es laufen die echten
  Programme kwin_wayland, Xwayland, plasmashell, ksmserver, kded6, powerdevil, kactivitymanagerd,
  Portale usw.
- **`libaether-udmabuf.so`** (LD_PRELOAD nur für KWin und Xwayland): `open("/dev/udmabuf")` liefert
  `/dev/null`; `UDMABUF_CREATE` (Offset 0, nur memfd) liefert ein Duplikat des memfd;
  `DMA_BUF_IOCTL_SYNC` auf einem memfd ist ein No-op. Gerendert wird weiterhin von llvmpipe in echten
  Speicher. Eine PRoot-Erweiterung wurde verworfen: qemu-user (Host-Tests) lehnt unbekannte ioctls ab,
  bevor PRoot sie sieht, und die Nachbildung gehört nur in KWin, nicht in alle Gastprozesse.
- **`aether-plasma-bridge`** (C, GPL-3.0-or-later): RFB-3.8-Server auf demselben Unix-Socket
  `vnc.sock` (0600, VncAuth mit dem Passwort der App, `RAND_bytes`, konstante Vergleichszeit), den der
  Desktop-Viewer der App unverändert nutzt. Bilder per `CaptureScreen` (bei Skalierung ≠ 1 mit
  `native-resolution`), Übertragung als Raw in geänderten 64×64-Kacheln, Abfragerate bis zur
  eingestellten Bildrate und bei Ruhe abnehmend bis 4/s. Eingaben per libei: Zeiger absolut
  (logische Koordinaten), Tasten, Rad, Tastatur als Keysyms (`ei_device_text_keysym`, KWin bildet
  sie auf das Layout ab). Nicht unterstützt: Zwischenablage, Größenänderung per `SetDesktopSize`
  (Auflösung gilt ab dem nächsten Start).
- Beide Programme liegen als Quelltext im APK (Ressourcen von `:rootfs`), werden von
  `refreshHelpers` nach `/usr/local/share/aether/` geschrieben und im Gast mit dem installierten gcc
  gegen libei, libsystemd (sd-bus) und libcrypto gebaut; der Dateiname im Cache
  (`~/.cache/aether-desktop`) enthält den Quelltext-Hash. Es werden keine vorgebauten Binärdateien
  verteilt, und die ABI passt immer zu den installierten Bibliotheken.
- Erststart-Vorgaben: Breeze Dark (`plasma-apply-lookandfeel` und `plasma-apply-colorscheme`,
  offscreen, einmalig), Einfachklick, keine Bildschirmsperre, kein Startbildschirm, keine
  Energiesparaktionen (Bildschirm und Energie verwaltet Android), Tastaturlayout aus der App.
- Die Openbox-Sitzung (ADR-030..032) bleibt unverändert als `SESSION=openbox` wählbar und heißt
  überall „Openbox (einfache Sitzung, kein Plasma)“.
- Beenden: `org.kde.Shutdown.logout`, nach 10 s TERM an KWin, nach 15 s an die Sitzung; die App
  wartet 40 s, danach beendet `--kill-on-exit` den PRoot-Baum.

**Validierung (Host, aarch64-RootFS unter qemu-user mit derselben PRoot-Konfiguration, kein GPU,
kein udmabuf):** Sitzung bereit, Panel mit Startmenü, Fensterliste, Systemabschnitt und Uhr in
Breeze Dark; per RFB Startmenü geöffnet, „kons“ gesucht, Konsole gestartet (Fenster mit
Breeze-Dekoration und Taskleisteneintrag); `äöü€ß` per Keysym korrekt in eine Datei geschrieben;
aus einem zweiten PRoot-Baum (wie ein Terminal-Tab) öffnen Konsole, Dolphin und Kate Fenster
(Xwayland). Siehe TESTLOG T-47.

**Offen bzw. Risiken:**
- Auf Android (seccomp-Filter, SELinux, Speicher) nicht getestet. Kein bekannter Blocker; ob
  `memfd_create` mit Versiegelung und `EGL_MESA_device_software` dort funktionieren, ist unbestätigt.
- KWins Xwayland lauscht zusätzlich auf abstrakten Unix-Sockets `@/tmp/.X11-unix/X0`/`X1`.
  Abstrakte Sockets haben keine Dateirechte; der Zugang ist durch das X-Cookie (MIT-MAGIC-COOKIE-1)
  geschützt. Ein Umlenken per `bind`-Hook im Shim wurde geprüft und verworfen: Xwayland nahm danach
  keine Verbindungen mehr an. Ob andere Android-Apps die Sockets überhaupt erreichen (SELinux,
  App-Kategorien), ist nicht auf dem Gerät geprüft. Die Openbox-Sitzung hat keine abstrakten Sockets.
- Rund 30 Prozesse: nahe an Androids Phantom-Prozess-Grenze (32 Kindprozesse). Die
  Desktop-Diagnose zeigt die Zahl.
- Abmelden dauerte unter Emulation länger als 10 s; dann greift TERM. Ob Plasma auf dem Gerät
  rechtzeitig sauber abmeldet, ist zu prüfen.
- Leistung: alles läuft auf der CPU (llvmpipe, Bilddiff, Raw-Übertragung über einen lokalen Socket).
  Keine Messungen auf dem Gerät.

**Alternativen:** KRdp (braucht PipeWire-Screencast, also ebenfalls einen Allocator, und lauscht auf
TCP), krfb-virtualmonitor (stürzt ohne Render-Gerät ab, lauscht auf 0.0.0.0), weston/wayvnc als
Zwischencompositor (plasmashell zeichnet nur unter KWin, ADR-032), Kernel-udmabuf (nicht verfügbar).

## ADR-044 – GPU-Beschleunigung: VirGL (virglrenderer-vtest) auf dem Android-GLES-Treiber
**Status:** angenommen (0.1.0-alpha.4) als Proof of Concept; **auf dem Zielgerät nicht getestet**.
Auf dem Test-Host (x86-64, Gast unter qemu-user) ist nur die Funktionskette belegt, nicht die
Beschleunigung durch eine echte GPU.

**Kontext:** Fastfetch meldet im Gast `Mesa LLVMpipe`. Ziel: die GPU des Tablets für grafische
Linux-Anwendungen und KDE Plasma nutzen – ohne Root, ohne ADB, ohne entsperrten Bootloader, mit
der vorhandenen PRoot-Laufzeit und dem vorhandenen Desktop-Viewer. Eine Apps unter Android 16
zugängliche GPU-Schnittstelle gibt es nur im eigenen (bionic-)Prozess: EGL/OpenGL ES und Vulkan
über den System-Loader. `/dev/dri` (DRM) gibt es auf Android-Geräten nicht oder nicht für Apps; Mali-
GPUs werden vom proprietären kbase-Treiber (`/dev/mali0`) bedient, Adreno von KGSL
(`/dev/kgsl-3d0`). Welche GPU das Tablet wirklich hat, ist **nicht nachgewiesen** (README nennt
Dimensity 8400 / Mali-G720 ohne Prüfung) – dafür gibt es jetzt die Geräteanalyse.

**Geräteanalyse:** `libaethergpuinfo.so` (eigenes Programm, eigener Prozess) gibt aus:
Build-/SoC-Eigenschaften (`ro.soc.*`, `ro.hardware.egl/vulkan`), Zugriff auf Gerätedateien
(`/dev/mali0`, `/dev/kgsl-3d0`, `/dev/dri/*`, dma-heap, ion, udmabuf), Treiberdateien unter
`/vendor/lib64/egl` und `hw`, EGL (Version, Hersteller, Erweiterungen), OpenGL ES 3.x (Vendor,
Renderer, Version, Erweiterungen, **Rendertest** mit Pixelprüfung und Zeitmessung), Vulkan (Loader,
Geräte, API, Treiber-ID und -Version, Konformität, Geräteerweiterungen) und AHardwareBuffer
(Unterstützung, Allokation). Die Ausgabe steht im Diagnosebericht.

**Bewertung der Optionen** (✓ geeignet, ~ eingeschränkt, ✗ nicht geeignet, ? erst mit Gerätedaten):

| Option | Android 16 | PRoot | GPU (Mali) | ohne Root | Stabilität | OpenGL | Vulkan | KDE Plasma | Leistung | Lizenz |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 VirGL / virglrenderer (vtest) | ✓ nur EGL/GLES im App-Prozess | ✓ Unix-Socket im gebundenen Display-Verzeichnis, Gast-Mesa `virpipe` unverändert | ✓ jeder GLES-3-Treiber | ✓ | ~ Funktionslücken von virgl auf GLES-Hosts; Absturz trifft nur den Client-Prozess | ✓ Gast GL bis 4.x/ES 3.2 je nach Host-Erweiterungen | ✗ | ~ Anwendungen und Plasma-Shell ja, KWin-Compositing nein | ~ Shader auf der GPU, aber Rückkopie jedes Bildes | MIT |
| 2 Venus (Vulkan über virglrenderer) | ? | ✓ (vtest) | ? braucht Host-Vulkan mit `VK_KHR_external_memory_fd`/`VK_EXT_external_memory_dma_buf`; Android-Treiber bieten meist nur AHardwareBuffer | ✓ | ? | über Zink | ✓ falls Host passt | ✗ (KWin s. u.) | ? | MIT |
| 3 Zink (GL über Vulkan im Gast) | – | ✓ | braucht Gast-Vulkan → nur über Venus | ✓ | ~ | ✓ | – | ✗ | ? | MIT |
| 4 Mesa-Hardwaretreiber im Gast (Panfrost/PanVK, Freedreno) | ✗ | – | ✗ brauchen DRM-Kerneltreiber (`/dev/dri`), Android nutzt kbase/KGSL | ✗ | – | – | – | – | – | MIT |
| 5 ANGLE | ✓ | löst den Gastzugang nicht | ✓ | ✓ | ✓ | als Host-GLES für virgl denkbar | – | – | kein Gewinn ohne Fehler im Hersteller-GLES | BSD-3 |
| 6 Direkte Android-EGL/Vulkan-Brücke in den Gast (libhybris-artig) | ✗ Linker-Namespaces, bionic-Treiber in glibc-Prozessen | ✗ | ~ | ✗ unzuverlässig | ✗ | – | – | – | – | Apache-2.0 |
| 7 Turnip (Freedreno-Vulkan über KGSL) | ~ | ~ | ✗ **nur Adreno**; auf Mali ausgeschlossen, Gerät per Analyse prüfen (`/dev/kgsl-3d0`) | ✓ (KGSL ist für Apps offen) | ~ | über Zink | ✓ nur Adreno | ~ | gut auf Adreno | MIT |
| 8 Integrierter beschleunigter X11-Server (Ansatz Termux:X11) | ✓ | ✓ | ✓ | ✓ | ~ | beschleunigt nur die Darstellung, nicht Client-OpenGL | – | ✗ Plasma 6 ist Wayland (KWin) | spart Kopien für X11-Sitzungen | GPL-3.0 |

Nicht untersucht: gfxstream (Googles Grafik-Streaming); als Alternative zu VirGL möglich, setzt aber
einen passenden Gast-Mesa-Treiber und einen eigenen Host-Teil voraus.

**KWin:** Das Compositing von KWin braucht ein EGL-Gerät, das dma-bufs importiert (DRM-Render-Node
oder das Software-Gerät aus ADR-043). VirGL über vtest liefert keines; KWin, Xwayland und Xvnc
rendern daher weiter mit llvmpipe. Beschleunigt werden OpenGL-Clients: Anwendungen und die
Plasma-Shell (Qt Quick).

**Entscheidung:**
- `libaethervirgl.so`: virglrenderer 1.3.0 mit dem vtest-Server (MIT), für Android gebaut gegen
  libepoxy 1.5.10 (MIT), das `libEGL.so`/`libGLESv2.so` des Systems lädt. Android-EGL kennt weder GBM
  noch `EGL_MESA_platform_surfaceless`; daher läuft virglrenderer ohne eigenes EGL-Backend mit den
  Rückrufen `create_gl_context`/`make_current` aus `aether_egl.c` (Standard-Display, ES-3-Konfiguration,
  dauerhafter Wurzelkontext für geteilte Kontexte, surfaceless oder 1×1-Pbuffer). Einzige Änderung am
  Fremdcode: `third_party/virglrenderer/aether-android-egl.patch`.
- Der Server läuft als **eigener Prozess** der App (execve aus nativeLibraryDir) und forkt je Client;
  ein Treiberabsturz trifft weder die App noch andere Clients. Socket `vtest.sock` im privaten
  Display-Verzeichnis (0700, Bind-Mount `/run/aether-display`), kein TCP, keine neue Berechtigung.
- Im Gast: `GALLIUM_DRIVER=virpipe VTEST_SOCKET_NAME=/run/aether-display/vtest.sock
  LIBGL_ALWAYS_SOFTWARE=1` für die Programme der Sitzung (`RENDER=virgl` in `session.conf`). Fehlt
  der Socket, setzt `aether-desktop` llvmpipe. Terminal-Tabs der App sehen das Display-Verzeichnis
  nicht und bekommen llvmpipe.
- Einstellung „Grafik“: **Automatisch** (VirGL nur, wenn der letzte Selbsttest VirGL auf einem
  Hardware-Treiber mit korrektem Prüfbild **und schneller als llvmpipe** gemessen hat), **Hardware-
  beschleunigung (VirGL)** (Rückfall auf llvmpipe, wenn der Server nicht startet), **Software-
  Rendering (llvmpipe)** (manueller Rückfall). Experimentelle Backends werden nicht angeboten, weil es
  keine nutzbaren gibt (Venus/Zink s. o.).
- **Grafik-Selbsttest** (Bereich Desktop): Geräteanalyse mit Rendertest auf dem Android-Treiber,
  VirGL-Server starten, im Gast `aether-gltest` (Quelltext im APK, im Gast gebaut) einmal mit VirGL
  und einmal mit llvmpipe: Prüfbild 512×512 mit rechenintensivem Shader, Pixelprüfung, ms/Bild. Ein
  Renderer-Name allein zählt nicht; `virgl (llvmpipe …)` gilt ausdrücklich nicht als Hardware.

**Sicherheit:** Gastprogramme schicken Befehlsströme an virglrenderer und den GPU-Treiber. Ein Fehler
darin könnte Code mit der UID der App ausführen – dieselbe UID, unter der der Gast ohnehin läuft
(PRoot ist keine Sandbox, ADR-040); kein Rechtegewinn. Keine Android-Schutzmechanismen werden
abgeschaltet.

**Ergebnisse (Test-Host, nicht Gerät):** Host-EGL ist Mesa llvmpipe; der Server läuft mit denselben
`aether_egl`-Rückrufen. Im Gast (Arch Linux ARM, Mesa 26.3.2, qemu-user): `eglinfo -B` meldet
`virgl (LLVMPIPE (LLVM 20.1.2, 256 bits))`, GL 4.3, ES 3.2; `glmark2 --validate`: build, texture,
phong „Validation Success“, refract „Unknown“; `aether-desktop gltest`: VirGL ok, Pixel
255,128,64,255. Die Zeiten (VirGL 7,9 ms/Bild gegen llvmpipe 6774 ms/Bild) zeigen nur, dass die
Arbeit im nativen Host-Prozess statt im emulierten Gast läuft – **keine** GPU-Messung. Die
Android-Builds (`libaethervirgl.so`, `libaethergpuinfo.so`) sind gebaut, aber nicht ausgeführt.
`glxinfo` mit virpipe scheitert an `X_GetImage` (BadMatch) im Software-Winsys von Mesa; für Prüfungen
`eglinfo`, `glmark2` oder den Selbsttest verwenden.

**Offen:** Ergebnis auf dem Tablet (Geräteanalyse, Selbsttest, glmark2 VirGL gegen llvmpipe);
Verhalten der Plasma-Shell mit VirGL; Venus erst prüfen, wenn die Analyse passende
Vulkan-Erweiterungen zeigt. Falls die GPU nicht nutzbar ist, bleibt llvmpipe (nutzt bereits alle Kerne).

## ADR-045 – Desktop-Viewer: Anzeige-Backends, Shared Memory, dynamische Auflösung und Zwischenablage für Plasma
**Status:** angenommen (0.1.0-alpha.5); **auf dem Zielgerät nicht getestet**.

**Kontext:** Der Viewer soll sich wie ein nativer Linux-Desktop bedienen lassen: geringe
Eingabelatenz, effiziente Bildübertragung, Auflösung folgt dem Android-Fenster (Drehung,
Split-Screen), Vollbild, Zwischenablage in beide Richtungen, alle Maustasten, QWERTZ, Linux-
Tastenkürzel. Bis alpha.4 hatte die Plasma-Sitzung eine feste Auflösung ab Start und keine
Zwischenablage; die Bilder liefen als Raw-Rechtecke durch den Unix-Socket.

**Vergleich der Anzeige-Backends** (✓ geeignet, ~ eingeschränkt, ✗ nicht geeignet):

| Backend | Plasma 6 (Wayland) | Openbox (X11) | Latenz/Kopien | Aufwand/Risiko | Entscheidung |
|---|---|---|---|---|---|
| TigerVNC Xvnc (bisher) | ✗ nur X11 | ✓ RandR-Größe, Zwischenablage, ZRLE/CopyRect | ~ Kodierung + Socket | vorhanden | **bleibt** Openbox-Backend und Rückfall |
| Integrierter X11-Server (Ansatz Termux:X11) | ✗ KWin ist Wayland-Compositor | ✓ | ✓ direkt ins Surface | groß, zweiter Server | nicht umgesetzt: nützt Plasma nicht |
| Lokale Unix-Sockets | ✓ | ✓ | ✓ kein TCP | vorhanden | **beibehalten** (`vnc.sock`, 0600, Passwort je Start) |
| Shared Memory | ✓ eigene Brücke | ✗ Xvnc ohne Erweiterung | ✓ keine Pixel im Socket, keine Umrechnung | klein | **umgesetzt** für die Plasma-Brücke |
| Wayland-Integration (App als Compositor, KWin geschachtelt) | ~ KWin-Wayland-Backend braucht EGL mit dma-buf-Import im App-Prozess | – | ✓ | sehr groß: libwayland-server für Android, Protokolle, Puffer-Import | bewertet, nicht umgesetzt |

**Entscheidung:**
- **Shared Memory (Plasma):** Der Client meldet die private Pseudo-Kodierung `0x41455301`. Die
  Brücke legt dann ihren Vergleichspuffer als `fb.shm` (0600, `O_NOFOLLOW`) im privaten
  Display-Verzeichnis an; Rechtecke mit dieser Kodierung tragen keine Pixel, der Client kopiert die
  Zeilen per `MappedByteBuffer` (ARGB, Little-Endian) in seinen Bildpuffer. Die Brücke schreibt nur
  nach einer Update-Anforderung, der Client liest vor der nächsten – keine weitere Synchronisation.
  Ohne die Kodierung (fremder Client, Datei nicht anlegbar) bleibt Raw.
- **Dynamische Auflösung (Plasma):** ExtendedDesktopSize/SetDesktopSize in der Brücke; die Größe
  wird per `kscreen-doctor` als eigener Modus des virtuellen KWin-Ausgangs gesetzt (gerade Werte,
  begrenzt), der vorige eigene Modus entfernt. KWin speichert Modi in `kwinoutputconfig.json`; das
  Skript löscht die Datei vor jedem Start, damit die Startgröße aus der App gilt.
- **Zwischenablage (Plasma):** RFB Extended Clipboard (UTF-8, zlib) ↔ Klipper über D-Bus
  (`setClipboardContents`, `getClipboardContents`, Signal `clipboardHistoryUpdated`); Klipper hält die
  Wayland-Zwischenablage. Wiederholungen werden unterdrückt. Android liest die Zwischenablage nur,
  solange die App den Fokus hat (Android-Datenschutz); übertragen wird beim Fokuswechsel.
- **Viewer:** Werkzeugleiste (Vollbild, Tastatur mit Kombinationen, Eingabemodus, Auflösung, Zoom,
  Grafik, Audio, Neustart, Beenden; im Vollbild ausblendbar), Sondertastenleiste (Strg/Alt/Super/⇧
  einrastend, F1–F12, Pfeile, Pos1/Ende/Bild, Einfg/Entf, Druck), manuelle Auflösung, Bildqualität
  (100/75/50 % Renderauflösung), Bildrate, Mausfang (Pointer Capture, relative Bewegung wird in
  absolute RFB-Koordinaten umgerechnet; Strg+Alt gibt frei), ungepufferte Zeigerereignisse,
  Zusammenfassen von Mausbewegungen, horizontales Scrollen, automatische Wiederverbindung mit
  Backoff (1–10 s) und beim Zurückkehren in die App.

**Sicherheit:** `fb.shm` liegt im privaten Display-Verzeichnis (0700) und wird von der App nur
lesend gemappt; ihre Größe wird vor dem Mappen geprüft. Ein Gastprogramm (gleiche UID, PRoot ist
keine Sandbox, ADR-040) könnte die Datei während des Lesens kürzen und die Desktop-Ansicht der App
zum Absturz bringen – kein Rechtegewinn, gleiche Lage wie beim Beenden der Sitzung.

**Android-Grenzen:** Android und Launcher können Alt+Tab, Meta und einige Systemkürzel abfangen;
dafür gibt es das Kombinationsmenü. Echte relative Mausereignisse gibt es im Gast nicht (EIS-Gerät
ist absolut). Pointer Capture verlangt Fensterfokus.

**Ergebnisse (Test-Host, nicht Gerät):** Kopie eines 1920×1200-Bildes aus dem gemappten Puffer
1,0–1,3 ms gegen 2–6 ms für die Raw-Umrechnung derselben Pixel (Host-JVM x86-64, ohne die 9,2 MB
Socketübertragung von Raw). Funktionsnachweise: TESTLOG T-49. Latenz auf dem Gerät **nicht gemessen**.

## ADR-046 – Ressourcen: Messwerte richtig zuordnen, schlanke Plasma-Sitzung, Prozessverwaltung
**Status:** angenommen (0.1.0-alpha.6); **auf dem Zielgerät nicht getestet**.

**Kontext:** Auf dem Tablet zeigte Fastfetch 5,33 von 6,72 GiB RAM (79 %) und 3 von 3 GiB Swap
belegt; Aether zeigte „Android-Limit systemweit 32“. Zu klären war, was davon die Linux-Instanz
betrifft und ob Android den Start grafischer Programme verhindert.

**Zuordnung der Werte:**

| Wert | Quelle | Betrifft |
|---|---|---|
| RAM 5,33/6,72 GiB (Fastfetch, `free`) | `/proc/meminfo` des Kernels – PRoot zeigt das echte `/proc` | **gesamtes Gerät** (alle Apps, System, Kernel) |
| Swap 3/3 GiB | `/proc/meminfo`, auf Android zram | **gesamtes Gerät**; voller zram ist auf Android üblich und allein kein Fehler |
| „Android-Limit 32“ | Konstante in der App (`ProcessSupervisor.ANDROID_PHANTOM_PROCESS_LIMIT`), **nicht vom Gerät gelesen** | Kindprozesse **aller Apps zusammen** (AOSP `DEFAULT_MAX_PHANTOM_PROCESSES = 32`, per `DeviceConfig` änderbar) |
| Speicher der Instanz | PSS je Gastprozess aus `/proc/<pid>/smaps_rollup` | nur Aether Linux |
| Speicher der App | `Debug.getPss()` | nur der App-Prozess |

Der bisherige Text „systemweit“ war missverständlich; die Übersicht trennt jetzt Gerät, App und
Instanz, und die Kachel „Arbeitsspeicher“ zeigt den Balken der Instanz statt der Gerätebelegung.

**Verhindert Android den Start?** Nein, nicht beim Start: `fork`/`exec` gelingen. Android beendet
danach:
- **Phantom-Process-Killer** (Android 12+, `PhantomProcessList.trimPhantomProcessesIfNecessary`):
  übersteigen die Kindprozesse aller Apps 32, werden die überzähligen per SIGKILL beendet, sortiert
  nach der oom-Priorität ihrer App (Hintergrund-Apps zuerst, bei Gleichstand die jüngsten). Er
  beendet außerdem Kindprozesse mit übermäßiger CPU-Last im Hintergrund. Auf Android 14+ in den
  Entwickleroptionen abschaltbar („Disable child process restrictions“), ohne ADB.
- **Low Memory Killer (lmkd)** beendet bei Speicherdruck ganze Apps nach `oom_score_adj`; der
  Foreground Service hält Aether in einer günstigen Klasse.
Folge: Ein GUI-Programm startet, verschwindet aber kurz danach, wenn die Grenze überschritten ist –
oder es trifft einen anderen Prozess der Sitzung (KWin, Plasma-Shell), der jünger ist.

**Messung (Host, qemu-user, Plasma 6 im Leerlauf):** vorher 29 Gastprozesse plus PRoot-Tracer;
mit schlanker Sitzung **14**. Entfallen: AT-SPI (Bus-Launcher, Registry, eigener D-Bus-Daemon),
kaccess, PowerDevil, xembedsniproxy, gmenudbusmenuproxy, Polkit-Agent. Im Leerlauf liefen außerdem
kactivitymanagerd, die xdg-Portale und ein kioworker nicht mehr; sie sind per D-Bus aktivierbar und
starten bei Bedarf. Speicher-
werte unter qemu (RSS des Emulators) sind nicht auf das Gerät übertragbar und werden nicht genannt.

**Entscheidung:**
- **Schlanke Sitzung** (Standard an, `SERVICES=minimal`): Autostart-Einträge mit `Hidden=true` und
  Markierung `X-Aether-Managed=true` in `~/.config/autostart`, kded-Module ohne Funktion im
  Container (`donationmessage`, `geotimezoned`, `oom_notifier`, `smbwatcher`, `remotenotifier`,
  `wpad_detector`, `devicenotifications`) mit `autoload=false`, und eine Nutzerdatei
  `org.a11y.Bus.service` mit `Exec=/bin/false`, damit Qt-Programme den AT-SPI-Bus nicht per
  D-Bus-Aktivierung nachstarten. Ausschalten entfernt nur die markierten Dateien und Schlüssel.
  Nachteil: keine Bildschirmleser-Unterstützung in der Sitzung.
- **Effekte** (`EFFECTS=off|reduced|full`, KWin `[Plugins]`): reduziert schaltet Weichzeichnen und
  Kontrast ab (auf llvmpipe teuer), aus schaltet zusätzlich alle Übergänge ab, voll löscht die
  Schlüssel (KDE-Standard).
- **Dateiindizierung** (Baloo) wird bei jedem Start nach der Einstellung gesetzt (Standard aus).
- **Profile:** Akku sparen = bis 1280×800, Rendern mit 75 %, 15 fps, Effekte aus; Ausgewogen =
  bis 1920×1200, 30 fps, Effekte reduziert; Leistung = Bildschirmauflösung, 60 fps, alle Effekte.
  Grafik bleibt „Automatisch“: VirGL nur nach bestandenem Selbsttest (ADR-044).
- **Prozessverwaltung:** Gastprozesse werden nach Rolle eingeordnet (Desktop: Tracer mit
  eingeblendetem Display-Verzeichnis oder Umgebung `AETHER_DISPLAY_DIR`; Terminal/Autostart;
  verwaist: nur über RootFS-Dateien gefunden). Nach jedem Ende der Desktop-Sitzung beendet die App
  verbliebene Desktop-Prozesse (SIGTERM, 3 s, SIGKILL; PID-Wiederverwendung geprüft), Terminals
  bleiben unberührt. Startet der Desktop nicht in 5 min, gilt er als fehlgeschlagen und wird
  beendet (vorher blieb er für immer „Startet“). Exit 128+n wird als Signal n gemeldet (137 =
  SIGKILL, möglicherweise Android). Der Viewer verbindet höchstens 6 Mal in Folge automatisch neu.
  Einen automatischen Neustart des Desktops gibt es weiterhin nicht (keine Neustartschleife).
- **Diagnose:** Übersicht und Diagnosebericht zeigen RAM und Swap des Geräts, PSS der App,
  Prozesse und PSS der Instanz je Rolle, CPU der Instanz, Zahl der Prozesse der App-UID,
  RLIMIT_NPROC, `oom_score_adj`, Desktop-Backend, Renderer, Startauflösung, Desktop-Ereignisse und
  Androids Exit-Gründe der App (`getHistoricalProcessExitReasons`, ab Android 11).

**Nicht möglich ohne Root/ADB (bleibt Einschränkung):** den Wert von `max_phantom_processes` oder
den Schalter des Killers lesen oder ändern; Gesamt-CPU des Geräts (`/proc/stat` ist gesperrt);
Prozesse anderer Apps sehen; Beendigungen einzelner Kindprozesse durch Android von außen erkennen
(sie erscheinen nur als Signal-Exit bzw. fehlende Prozesse).

## ADR-047 – Audio-Brücke, Mikrofon, Anwendungsverwaltung und App-Start
**Status:** angenommen (0.2.0-alpha.1); **auf dem Zielgerät nicht getestet**.

**Audio – untersuchte Wege (rootless, ohne Netzwerkdienst):**

| Weg | Bewertung |
|---|---|
| PulseAudio 17 mit `module-pipe-sink`/`module-pipe-source` → FIFO → AudioTrack/AudioRecord | **gewählt**: ein Gastprozess, keine Ports, FIFO im privaten Display-Verzeichnis (0700); auf dem Host unter qemu gemessen (s. u.) |
| PipeWire + WirePlumber + pipewire-pulse | gleiche Pipe-Module möglich, aber drei Dauerprozesse statt einem – zählt gegen die Phantom-Grenze (ADR-046); kein Latenzvorteil, da die Android-Seite gleich bleibt |
| PulseAudio `module-native-protocol-tcp` / `module-simple-protocol-tcp` | verworfen: offener TCP-Port (auch auf localhost für andere Apps erreichbar) |
| Unix-Socket mit eigenem Protokoll (`module-simple-protocol-unix`) | kein Vorteil gegenüber der FIFO, mehr Code in der App |
| AAudio/OpenSL ES nativ | AudioTrack `PERFORMANCE_MODE_LOW_LATENCY` nutzt denselben schnellen Pfad; kein JNI nötig |

Gemessen (Host, qemu-user, kein Android): Pipe-Sink mit fester Latenz 21,3 ms; im Leerlauf
`SUSPENDED` (`module-suspend-on-idle timeout=1`); eine neu geöffnete FIFO enthielt bis zu 64 KiB
alten Ton → wird beim Öffnen verworfen. Pipe-Source: `parec` erhielt 192000 von 192000 Bytes.
Werte auf dem Tablet (Latenz, Aussetzer) sind **nicht gemessen**.

**Entscheidung Audio:**
- AudioTrack `USAGE_MEDIA`, 48 kHz Stereo s16, Start mit max(Gerätemindestpuffer, 20 ms), bei
  jedem neuen Aussetzer +10 ms bis 200 ms (`BufferTuner`). Schreiben nicht blockierend: was nicht
  passt, wird verworfen, damit die Latenz begrenzt bleibt. Nach 1 s ohne Daten pausiert der Track.
- Lautstärke: Android-Medienlautstärke (Lautstärketasten in der App regeln `STREAM_MUSIC`).
  Kopfhörer und Bluetooth: Android leitet den Track selbst um; Bluetooth fügt seine eigene Latenz
  hinzu (Codec, nicht beeinflussbar). Kein Audiofokus: Aether würde sonst Musik anderer Apps anhalten.
- Stumm: die Brücke liest weiter (sonst läuft die Pipe im Gast voll und Programme blockieren),
  schreibt aber nicht. `ACTION_AUDIO_BECOMING_NOISY` (Kopfhörer/BT getrennt) schaltet stumm.
- Mikrofon: nur mit eigener Einstellung **und** Laufzeitberechtigung `RECORD_AUDIO` (erst beim
  Einschalten angefragt). AudioRecord 48 kHz Mono → `mic.fifo` → Quelle `aether_mic`. Nicht
  blockierend; ohne Leser werden Daten verworfen. Android liefert im Hintergrund Stille und zeigt
  den Mikrofon-Hinweis – das wird nicht umgangen.

**Anwendungsverwaltung:**
- Katalog: Dolphin, Konsole, Kate, Firefox, Chromium, LibreOffice (fresh), GIMP, Krita, FileZilla –
  alle in den offiziellen Arch-Linux-ARM-Quellen für aarch64 (Paketdatenbank geprüft). Ob ein Paket
  verfügbar ist, prüft die App zur Laufzeit (`pacman -Si`), installiert ist `pacman -Q`.
- **Visual Studio Code / Code - OSS: nicht angeboten.** In Arch Linux ARM gibt es weder `code`
  noch `code-oss`, `vscodium` oder `electron` für aarch64. Fremde Binärpakete (AUR-Builds,
  Microsoft-Tarballs) installiert Aether nicht (keine geprüfte Quelle, kein Paketmanager-Update).
- Installation `pacman -Syu --needed --noconfirm <pakete>` (Arch kennt keine Teilaktualisierung),
  Entfernen `pacman -Rns --noconfirm` nach Bestätigungsdialog; Dolphin, Konsole und Kate gehören
  zur Desktop-Grundausstattung und werden hier nicht entfernt. Höchstens ein Auftrag je Instanz,
  nicht während einer Sicherung. Fortschritt aus der pacman-Ausgabe (Phasen, „(i/n)“), Protokoll
  (500 Zeilen) in `instances/<id>/app-logs/<app>.log`, Fehlergrund = letzte `error:`-Zeile.
- **Chromium:** angeboten, aber unverändert. Seine Sandbox braucht Namespaces bzw. seccomp-Funktionen,
  die PRoot unter Android nicht bereitstellt. Aether startet Chromium **nicht** mit `--no-sandbox`;
  startet es nicht, steht der Grund im Startprotokoll. Firefox ist der unterstützte Browser.

**App-Start:**
- `.desktop`-Dateien aus `~/.local/share/applications`, `/usr/local/share/applications`,
  `/usr/share/applications` (spätere überschreiben frühere), nur reguläre Dateien ohne Symlink,
  ≤ 64 KiB; `Type=Application` mit `Exec`, ohne `NoDisplay`/`Hidden`, `OnlyShowIn`/`NotShowIn`
  für KDE ausgewertet. Die App führt `Exec` **nicht** selbst aus.
- Start per Auftragsdatei `launch/<id>.req` im privaten Display-Verzeichnis; `aether-desktop`
  prüft die ID (`^[A-Za-z0-9][A-Za-z0-9._+-]*\.desktop$`), sucht die Datei in denselben
  Verzeichnissen und startet sie mit `gio launch` **innerhalb der Sitzung** – mit deren
  `DISPLAY`/`WAYLAND_DISPLAY`, `DBUS_SESSION_BUS_ADDRESS`, `PULSE_SERVER` und GL-Umgebung.
  Ausgabe nach `apps/<id>.log` (in der App: Startprotokoll).
- Läuft kein Desktop, merkt die App den Start vor, startet die Sitzung und führt ihn aus, sobald
  sie läuft; schlägt der Start fehl, wird der Auftrag verworfen.

**GTK-Anwendungen und glycin:** GTK lädt Bilder (auch Symbol-SVGs) über glycin, das seine Loader
in bwrap startet. Unter PRoot gibt es keine Namespaces; ohne Capabilities (wie in einer Android-App)
meldet bwrap „Creating new namespace failed“, glycin erkennt das und lädt **nach eigener
Upstream-Logik** ohne Sandbox („Glycin running without sandbox. Bubblewrap (bwrap) doesn't work in
the environment.“). Aether setzt dafür nichts (kein `GLYCIN_DISABLE_SANDBOX`). Im Host-Test mit
Root-Capabilities brach bwrap stattdessen mit „Unexpected capabilities“ ab und FileZilla stürzte
ab – ein Artefakt der Testumgebung; mit entzogenen Capabilities startete FileZilla.
