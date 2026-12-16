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
| **Terminal** | Kotlin + JNI-PTY | Eigener Emulator (`:engine:terminal`, ADR-025), PTY über `libaetherpty.so` (ADR-024). |
| **Bridges** | gemischt | resolv.conf aus Android-Netzwerk, Zwischenablage (X11 ↔ Android), Audio (PulseAudio/PipeWire-Sink → AAudio), Dateifreigabe (SAF-Verzeichnisse als Bind-Mounts). |

## 3. Verzeichnislayout auf dem Gerät

```
/data/app/…/lib/arm64/          (nativeLibraryDir, read-only, exec erlaubt)
    libproot.so libproot-loader.so libaetherpty.so libaetherprobe.so

/data/data/org.aetherlinux/     (app_data_file)
├── files/
│   ├── instances.json          Instanz-Metadaten (atomar geschrieben)
│   └── instances/<id>/
│       ├── rootfs/             Arch Linux ARM RootFS (+ .aether-installed-Marker)
│       ├── rootfs.staging/     nur während des Entpackens
│       └── state/              resolv.conf-Quelle, /dev/shm, Ersatzdateien für /proc
├── cache/
│   ├── proot-tmp/              PROOT_TMP_DIR
│   └── downloads/              Tarball + .sig (nach erfolgreicher Installation gelöscht)
└── …
```

Der Signaturschlüssel ist Teil der APK (Ressource in `:rootfs`), nicht des Datenverzeichnisses.
Paketname `org.aetherlinux` ist weiterhin ein Platzhalter (O-09).

## 4. Start einer Sitzung (Sequenz)

Umgesetzt in Phase 2 (Terminal-Sitzung; Desktop folgt in Phase 5):

1. Nutzer öffnet ein Terminal (`InstanceScreen`) → `SessionManager.open()` meldet die
   Sitzung beim `ForegroundTracker` an; der erste Eintrag startet `RuntimeService`
   (FGS `specialUse`) mit Benachrichtigung „Alle beenden“.
2. `LinuxEnvironment.launchSpec()` schreibt `resolv.conf` aus den DNS-Servern der aktiven
   Android-Verbindung und bereitet `GuestBindings` vor (`/dev/shm`, Ersatzdateien nur für
   unlesbare `/proc`-Dateien).
3. `ProotCommandBuilder` erzeugt:
   `nativeLibraryDir/libproot.so --rootfs=… --root-id|--change-id=uid:gid --link2symlink
   --sysvipc -L -p --kill-on-exit --bind=/dev --bind=/proc --bind=/sys … --cwd=$HOME
   /usr/bin/env -i PATH=… HOME=… USER=… TERM=xterm-256color LANG=C.UTF-8 /bin/bash --login`
   mit `PROOT_LOADER=nativeLibraryDir/libproot-loader.so`, `PROOT_TMP_DIR=cache/proot-tmp`.
4. `PtyProcess` (JNI, `libaetherpty.so`) startet das Kommando in einem Pseudo-Terminal;
   `LinuxSession` liest die Ausgabe in den `TerminalEmulator`, `TerminalView` zeichnet und
   schickt Tastatureingaben (Hardware-Tastatur, IME, Sondertastenleiste) zurück.
5. `SessionManager` zählt alle Host-Prozesse der Sitzungen über `/proc` (`ProcessTree`)
   und zeigt sie gegen das Phantom-Limit (32) an.
6. Beenden: SIGHUP an die Prozessgruppe → nach 2 s SIGKILL; `--kill-on-exit` beendet alle
   Tracees. Die letzte beendete Sitzung/Installation stoppt den Foreground Service.

### Installation einer Instanz

`LinuxManager.install()` → `RootfsInstaller`: Spiegel der Reihe nach (HTTPS), `.sig`, dann
Tarball mit Fortsetzung → OpenPGP-Prüfung (ADR-018) → Platzprüfung (3 GiB) →
`RootfsExtractor` in `rootfs.staging` (ADR-019) → `ArchConfigurator` (ADR-020) →
Verschieben + Marker → `ArchBootstrap` im Gast (Keyring, Kernel-Pakete entfernen,
`pacman -Syu`, optional Benutzer) → Instanz `READY`. Fortschritt und Protokoll als StateFlow.

## 5. Grafik- und Eingabepfad (KDE Plasma)

**Randbedingung:** Plasma ≥ 6.8 hat keine X11-Sitzung mehr; Arch liefert nur Wayland-Plasma.
Es gibt unter Android weder DRM/KMS noch `/dev/dri` noch logind.

**Gewählter Startweg (ADR-005): verschachteltes KWin in einem App-eigenen X11-Server.**

```
Android Surface  ◄── X11-Server (in der App, rendert in Surface, empfängt Android-Input)
                        ▲  X11-Protokoll über Unix-Socket (im RootFS sichtbar als /tmp/.X11-unix/X0)
                        │
                  kwin_wayland --x11-display :0   (KWin-X11-Backend = Fenster im X-Server)
                        ▲  Wayland
                  plasmashell, KDE-Apps; X11-Apps über Xwayland (von KWin gestartet)
```

- Rendering: Mesa **llvmpipe** (EGL auf X11) im RootFS. Später **virgl** (Server in der App,
  nutzt Android-GLES), siehe FEASIBILITY §9.
- Eingabe: Android `KeyEvent`/`MotionEvent` → X11-Events. Maus über
  `View.requestPointerCapture()` für relative Bewegung; Hardware-Tastatur mit
  Scancode-Weitergabe. Systemkürzel, die Android selbst abfängt (z. B. Meta-/Alt-Tab-
  Kombinationen), sind offen (OPEN-ISSUES O-06).
- Auflösung folgt der Fenstergröße (Android 16 erzwingt Resizability) → RandR-Resize.

**Alternativen (nicht verworfen):**

- *KWin `--virtual`-Backend + RDP (KRdp) oder VNC*, Client in der App. Einfacher zu integrieren,
  aber höhere Latenz und doppelte Kopie.
- *Eigener Wayland-Host in der App* (Wayland-Compositor, der Clients direkt in Android-Surfaces
  rendert). Bestes Ergebnis, größter Aufwand – Langfristoption.

## 6. Sicherheit und Datenschutz

- Keine Telemetrie, keine Analytics-SDKs, keine Werbe-SDKs. Netzwerkzugriffe nur auf
  Nutzeraktion (RootFS-Download, pacman im Guest).
- Downloads ausschließlich über HTTPS **und** OpenPGP-Signaturprüfung gegen gepinnten
  Schlüssel (ADR-018); Pakete prüft danach pacman selbst mit dem Arch-ARM-Keyring.
- Alle Linux-„Benutzer“ laufen unter derselben Android-UID; `--change-id` ändert nur, was
  der Gast sieht. Es gibt keine Rechtetrennung im Gast.
- PRoot ist **keine Sicherheitsgrenze**: Linux-Prozesse haben die vollen Rechte der App-UID.
  Die Android-Sandbox der App ist die Sicherheitsgrenze.
- Externer Speicher nur über Storage Access Framework, nie pauschal `MANAGE_EXTERNAL_STORAGE`
  (ggf. später optional).

## 7. Build und Lieferung (geplant)

- Gradle (AGP) + Kotlin, NDK für native Teile; native Programme als `lib*.so` in
  `jniLibs/arm64-v8a`, mit `useLegacyPackaging = true` (Extraktion nach `nativeLibraryDir`)
  und 16-KB-ELF-Ausrichtung.
- Nur `arm64-v8a`.
- CI über GitHub Actions (SDK/NDK dort verfügbar); reproduzierbare Builds anstreben.
- Vertrieb: GitHub Releases, F-Droid; Google Play/Amazon Appstore optional später
  (Policy für `specialUse`-FGS und Codeausführung prüfen, OPEN-ISSUES O-08).

## 8. Modulstruktur (Phase 1, erweitert in Phase 2)

Umgesetzt als Gradle-Multimodulprojekt. Reine Kotlin/JVM-Module enthalten die
Logik und sind ohne Android-Gerät testbar; Android-Bibliotheken kapseln nur die
Plattformzugriffe.

| Verantwortung | Modul | Typ | Inhalt (Phase 1) |
|---|---|---|---|
| Android UI | `:app` | Android-App | Compose/Material 3, NavigationRail (≥ 600 dp) bzw. NavigationBar, ViewModels (StateFlow), `AppContainer` (DI), `LinuxManager`, `SessionManager`, `RuntimeService` (FGS), `TerminalView` |
| Gemeinsame Basis | `:core:common` | JVM | `DispatcherProvider`, `Logger`, `ByteSize` |
| Linux Runtime | `:runtime:api` | JVM | `LaunchSpec`, `ProcessRunner`, `LinuxRuntime`, `GuestCommand`, `RuntimeAvailability` |
| Process Management | `:runtime:process` | JVM | `JvmProcessRunner` (nebenläufiges Lesen, Timeout, Abbruch), `ProcessSupervisor` (Zählung für Phantom-Limit) |
| PRoot Integration | `:runtime:proot` | JVM | `ProotConfig`, `ProotCommandBuilder`, `ProotRuntime`, `GuestBindings` |
| PRoot (nativ) | `:runtime:prootnative` | Android + NDK | CMake-Build von `third_party/proot` + `talloc` → `libproot.so`, `libproot-loader.so` (ADR-017) |
| PTY | `:runtime:pty` | Android + NDK | `libaetherpty.so` (JNI), `PtyProcess` (ADR-024) |
| Linux-Umgebung | `:runtime:linux` | JVM | `LinuxEnvironment`, `ArchBootstrap`, `GuestUsers`, `PackageProfiles`/`PackageCompatibility`, `RuntimeSelfTest`, E2E-Test |
| Natives Testprogramm | `:runtime:nativeprobe` | Android + NDK | CMake-Build von `tools/probe/aether-probe.c` → `libaetherprobe.so`; `ElfInspector`, `ProbeReport`, `NativeProbeRunner` |
| Terminal Engine | `:engine:terminal` | JVM | `TerminalEmulator` (VT100/xterm-Teilumfang), `KeyEncoder`, Schnittstellen (ADR-025) |
| Desktop Engine | `:engine:desktop` | JVM | `DesktopEngine`-Schnittstelle, `DisplayModeCalculator` |
| RootFS Management | `:rootfs` | JVM | `RootfsSource`, `HttpsDownloader`, `OpenPgpSignatureVerifier`, `RootfsExtractor`, `ArchConfigurator`, `AurSupport`, `RootfsInstaller`, `GuestFiles` |
| Storage Management | `:storage` | Android | `AppPaths` (einzige Pfadquelle, `lib*.so`-Regel), `StorageInfo` (StatFs) |
| Instance Management | `:instance` | JVM | `Instance`, `FileInstanceRepository` (JSON, atomares Schreiben, StateFlow) |
| Backup Management | `:backup` | JVM | `BackupManifest`, `BackupNaming`, `BackupManager`-Schnittstelle |
| Device Compatibility | `:compat` | Android | `AndroidDeviceFactsCollector` (nur öffentliche APIs), `CompatibilityEvaluator` (reine Bewertung), `CompatibilityChecker` |

Abhängigkeiten (vereinfacht, Pfeil = „hängt ab von“):

```
app ──► compat ──► runtime:nativeprobe ──► runtime:api ──► core:common
 │        └──────► storage ──────────────────────────────► core:common
 ├──► runtime:process ──► runtime:api
 ├──► runtime:proot ────► runtime:api
 ├──► instance, rootfs, backup, engine:terminal, engine:desktop ──► core:common
```

Phase 2 ergänzt: `app ──► runtime:linux ──► rootfs, runtime:proot`, `app ──► runtime:pty`,
`app ──► runtime:prootnative` (nur native Programme, kein Kotlin).

Zuordnung zu den Begriffen aus §1/§2: `RuntimeBackend` = `LinuxRuntime`,
`ProotBackend` = `ProotRuntime`, `SessionService` = `RuntimeService` + `SessionManager`,
DNS-Bridge = `AndroidHostEnvironment`. Display-Server und weitere Bridges folgen ab Phase 5.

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
