# Architektur – Aether Linux

Stand: Phase 0 (Entwurf). Grundlage: [docs/FEASIBILITY.md](docs/FEASIBILITY.md).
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
