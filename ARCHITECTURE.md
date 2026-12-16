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
| **App-Shell / UI** | Kotlin, Jetpack (Views oder Compose – Phase 1 entscheidet) | Assistent, Terminal, Desktop, Einstellungen. Vollständig resizable (Android 16, große Displays). |
| **SessionService** | Kotlin | Foreground Service `specialUse`; hält Linux-Sitzungen am Leben, zeigt Status-Benachrichtigung, beendet sauber. |
| **RuntimeBackend** | Kotlin-Interface | Abstraktion „starte Prozess X im RootFS Y mit Umgebung Z“. Erlaubt späteren Wechsel von PRoot auf eine Alternative (QEMU, Namespaces), falls Android den PRoot-Weg schließt. |
| **ProotBackend** | Kotlin + nativer PRoot | Baut die PRoot-Kommandozeile (`-r`, `-0`, `--link2symlink`, `--sysvipc`, `--kill-on-exit`, Bindings), setzt `PROOT_LOADER`, `PROOT_TMP_DIR`. |
| **RootfsManager** | Kotlin (+ nativer Extraktor) | Download nur auf Nutzeraktion, GPG-Signaturprüfung, Entpacken mit Hardlink-Behandlung, Erst-Einrichtung (Keyring, `pacman.conf`, Locale, Benutzer). |
| **ProcessSupervisor** | Kotlin/nativ | Überwacht Prozessbaum, zählt Prozesse (Phantom-Limit 32), warnt, sammelt Logs, Neustart von Sitzungsdiensten (dbus, pipewire). |
| **Display-Server** | C (JNI) + Kotlin | X11-Server, der in eine Android-`Surface` rendert (Basis: Termux:X11-Code, GPL-3.0). Darin läuft `kwin_wayland --x11-display`, siehe §5. |
| **Terminal** | Kotlin (Termux `terminal-view`/`terminal-emulator`, Apache-2.0) | PTY-basierte Shell ins RootFS. |
| **Bridges** | gemischt | resolv.conf aus Android-Netzwerk, Zwischenablage (X11 ↔ Android), Audio (PulseAudio/PipeWire-Sink → AAudio), Dateifreigabe (SAF-Verzeichnisse als Bind-Mounts). |

## 3. Verzeichnislayout auf dem Gerät

```
/data/app/…/lib/arm64/          (nativeLibraryDir, read-only, exec erlaubt)
    libproot.so libproot-loader.so libaetherprobe.so libaether-x11.so …

/data/data/org.aetherlinux/     (filesDir-Elternverzeichnis, app_data_file)
├── files/
│   ├── rootfs/arch/            Arch Linux ARM RootFS
│   ├── rootfs/arch.meta/       Metadaten (Eigentümer/Modi, die Android nicht speichern kann)
│   ├── fake-proc/              Ersatz für /proc/stat, /proc/uptime, /proc/loadavg, …
│   └── keys/                   gepinnte Arch-ARM-Signaturschlüssel
├── cache/
│   ├── proot-tmp/              PROOT_TMP_DIR
│   └── downloads/              RootFS-Tarball (nach Installation gelöscht)
└── …
```

Paketname (`org.aetherlinux`) ist ein Platzhalter bis Phase 1.

## 4. Start einer Sitzung (Sequenz)

1. Nutzer tippt „Start“ → `SessionService` startet als Foreground Service.
2. `RootfsManager` prüft Integrität (Marker-Dateien, freier Speicher).
3. Bridges erzeugen `resolv.conf`, `fake-proc/*`, Umgebungsvariablen
   (`HOME`, `LANG`, `TMPDIR`, `XDG_RUNTIME_DIR`, `DISPLAY`/`WAYLAND_DISPLAY`).
4. `ProotBackend` startet `nativeLibraryDir/libproot.so` mit
   `PROOT_LOADER=nativeLibraryDir/libproot-loader.so` und
   `-r files/rootfs/arch -0 --link2symlink --sysvipc --kill-on-exit -b /dev -b /proc -b /sys -b fake-proc/stat:/proc/stat … /usr/bin/env -i … /bin/login-shell`.
5. Terminal-Ansicht verbindet sich mit dem PTY; Desktop-Sitzung startet zusätzlich
   Display-Server und `startplasma-wayland`-Äquivalent (§5).
6. Beenden: SIGTERM an Sitzungsleiter → Timeout → SIGKILL an PRoot (Tracees sterben mit).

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
- Downloads ausschließlich über HTTPS **und** GPG-Signaturprüfung gegen gepinnten Schlüssel.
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

## 8. Modulstruktur (Phase 1)

Umgesetzt als Gradle-Multimodulprojekt. Reine Kotlin/JVM-Module enthalten die
Logik und sind ohne Android-Gerät testbar; Android-Bibliotheken kapseln nur die
Plattformzugriffe.

| Verantwortung | Modul | Typ | Inhalt (Phase 1) |
|---|---|---|---|
| Android UI | `:app` | Android-App | Compose/Material 3, NavigationRail (≥ 600 dp) bzw. NavigationBar, ViewModels (StateFlow), `AppContainer` (DI) |
| Gemeinsame Basis | `:core:common` | JVM | `DispatcherProvider`, `Logger`, `ByteSize` |
| Linux Runtime | `:runtime:api` | JVM | `LaunchSpec`, `ProcessRunner`, `LinuxRuntime`, `GuestCommand`, `RuntimeAvailability` |
| Process Management | `:runtime:process` | JVM | `JvmProcessRunner` (nebenläufiges Lesen, Timeout, Abbruch), `ProcessSupervisor` (Zählung für Phantom-Limit) |
| PRoot Integration | `:runtime:proot` | JVM | `ProotConfig`, `ProotCommandBuilder`, `ProotRuntime` (meldet „nicht paketiert“ bis Phase 2) |
| Natives Testprogramm | `:runtime:nativeprobe` | Android + NDK | CMake-Build von `tools/probe/aether-probe.c` → `libaetherprobe.so`; `ElfInspector`, `ProbeReport`, `NativeProbeRunner` |
| Terminal Engine | `:engine:terminal` | JVM | `TerminalEngine`/`TerminalSession`-Schnittstellen, `TerminalSize` |
| Desktop Engine | `:engine:desktop` | JVM | `DesktopEngine`-Schnittstelle, `DisplayModeCalculator` |
| RootFS Management | `:rootfs` | JVM | `RootfsSource` (Arch Linux ARM), `ArchiveEntryPolicy` (Path-Traversal-Schutz), `RootfsManager`-Schnittstelle |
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

Zuordnung zu den Begriffen aus §1/§2: `RuntimeBackend` = `LinuxRuntime`,
`ProotBackend` = `ProotRuntime`, `ProcessSupervisor` wie beschrieben.
`SessionService`, Display-Server und Bridges folgen ab Phase 3–5.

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
