# Testprotokoll

Hier steht **nur, was tatsächlich ausgeführt wurde**, mit Umgebung und Ergebnis.
Nicht ausgeführte Tests stehen ausdrücklich unter „Nicht durchgeführt“.

---

## Phase 0 – 2026-12-16

### Umgebung

- Cloud-Entwicklungscontainer, **x86_64**, Linux-Kernel 6.18.44, Prozess läuft als root
- gcc 13.3.0 (Ubuntu 24.04), aarch64-linux-gnu-gcc 13.3.0, qemu-aarch64-static 8.2.2
- **Kein** Android-Gerät, **kein** Android SDK/NDK verfügbar

### T-01 Repository-Analyse

- `git log`: ein Commit („Initial commit“); Dateien: `LICENSE` (GPL-3.0), `README.md` (nur Titel).
- Ergebnis: Repository praktisch leer → Projekt initialisiert (Dokumentation, `tools/probe`, `.gitignore`).

### T-02 Build von `aether-probe` (Host, x86_64)

`make -C tools/probe test-host` → kompiliert mit `-Wall -Wextra -std=c11`, **0 Warnungen**.

Ergebnis (Auszug):

```
arch=x86_64  page_size=4096
wx_execve_writable=ok          wx_mmap_exec_writable=ok   wx_anon_mprotect_exec=ok
wx_exec_via_linker64=n/a       (kein Android)
ptrace_traceme=ok  ptrace_setoptions=ok  ptrace_setoptions_seccomp=ok
ptrace_syscall_trace=ok syscall_stops=5
fs_hardlink=ok  fs_symlink=ok  fs_mkfifo=ok
syscall_clone3=reachable ret=-1 errno=22   (EINVAL wie erwartet bei size=0)
syscall_rseq=reachable …  syscall_shmget=reachable …  syscall_io_uring_setup=reachable …
userns_unprivileged=ok          (aussagelos: Prozess läuft als root)
```

**Bewertung:** Das Prüfprogramm funktioniert; alle Testpfade (execve, mmap, ptrace inkl.
Syscall-Stopps, Dateisystem, Syscall-Erreichbarkeit mit SIGSYS-Erkennung) liefern auf
einem uneingeschränkten Linux die erwarteten Positivwerte. Das ist die **Referenz**, gegen
die das Android-Ergebnis verglichen wird.

### T-03 Cross-Build und Lauf für aarch64 (qemu-user)

`make -C tools/probe test-aarch64` → statisches `ELF 64-bit LSB executable, ARM aarch64`,
**0 Warnungen**, Lauf unter `qemu-aarch64-static`:

```
arch=aarch64  page_size=4096  hwcap=0xeffffffb  hwcap2=0x18007fc77fff
wx_execve_writable=denied errno=8(Exec format error)   ← qemu-Artefakt (kein binfmt), nicht W^X
wx_mmap_exec_writable=ok   wx_anon_mprotect_exec=ok
ptrace_traceme=denied traceme_failed                    ← qemu-user unterstützt ptrace nicht
syscall_clone3=enosys  syscall_rseq=enosys  syscall_io_uring_setup=enosys
syscall_landlock_create_ruleset=enosys  syscall_epoll_pwait2=enosys  syscall_futex_waitv=enosys
syscall_close_range/faccessat2/pidfd_open/memfd_create/statx/shmget/unshare=reachable
userns_unprivileged=denied errno=22                     ← qemu-user unterstützt CLONE_NEWUSER nicht
```

**Bewertung:** Der ARM64-Code kompiliert und läuft; Syscall-Nummern und SIGSYS-Behandlung
funktionieren auf aarch64. Die `denied`/`enosys`-Werte stammen von **qemu-user**, nicht
von Android – sie sind kein Machbarkeitsbefund. Der Lauf beweist nur, dass die Sonde
auf ARM64 korrekt arbeitet und auswertbare Ausgaben liefert.

### T-04 Online-Recherche (Quellenprüfung)

Gelesen bzw. per Suchauszug geprüft (Details und URLs in FEASIBILITY.md):

- Android 10 Behavior Changes (W^X) – Volltext-Auszug gelesen
- Android 16 Behavior Changes – Volltext gelesen (Abschnitte Adaptive Layouts, GPU-Syscall-
  Filterung, Local Network Permission u. a.)
- AOSP `untrusted_app_all.te` und `untrusted_app_27.te` (Zweig `main`) – Quelltext gelesen
- Foreground-Service-Typen/Timeouts – Suchauszüge
- 16-KB-Seitengrößen – Suchauszug
- Amazon-Gerätespezifikation – nur Suchauszug (Seite dynamisch, Direktabruf scheiterte)
- KDE-Blog „Going all-in on a Wayland future“ + Distributionsmeldungen zu Plasma 6.8 – Suchauszüge

### Nicht durchgeführt (mit Grund)

| Test | Grund |
|---|---|
| Probe auf dem Alexa Tablet 12 Pro | Kein Gerätezugriff aus dieser Umgebung → Phase 1, Gate G1 |
| Android-Build der Probe (`make android`) | Kein NDK verfügbar (Download-Hosts gesperrt) |
| Build von PRoot (Termux-Fork) für Host/Android | Build des heruntergeladenen Fremdcodes wurde in der Umgebung nicht freigegeben; Quellcode wurde geklont, aber nicht gebaut oder ausgeführt |
| Arch-Linux-ARM-Tarball laden/entpacken | `archlinuxarm.org` aus der Umgebung nicht erreichbar |
| Gradle-/APK-Build | Android SDK nicht verfügbar (ADR-008) |

---

## Phase 1 – 2026-12-16

### Umgebung

- Cloud-Entwicklungscontainer, x86_64, 4 Kerne, 15 GB RAM, **ohne** `/dev/kvm` / Hardware-Virtualisierung
- OpenJDK 21.0.13, Gradle 9.9.4 (Wrapper), AGP 9.5.3, Kotlin 2.5.0, Compose-BOM 2026.12.00
- Android SDK: `platforms;android-36`, `platforms;android-37.2`, `ndk;30.0.16248370` (r30), `cmake;4.1.2`
- Für den SDK-Download wurde die Netzwerkfreigabe von `dl.google.com` (eigene Umgebung „aether-linux“) eingerichtet
- **Kein** Android-Gerät, **kein** Emulator (ohne KVM nicht lauffähig)

### T-10 Gradle-Build (Debug, Release)

`./gradlew assembleDebug assembleRelease` → **BUILD SUCCESSFUL**.

Behobene Fehler auf dem Weg dorthin:

| Fehler | Ursache | Behebung |
|---|---|---|
| `Unresolved reference 'kotlinx'` in `:engine:*`, `:rootfs` | Coroutines-Abhängigkeit fehlte | `api(project(":core:common"))` |
| `checkDebugAarMetadata`: compileSdk 37 erforderlich | Compose 1.13 / material3 1.5 | compileSdk 37 (ADR-011) |
| `checkDebugAarMetadata`: compileSdk 37.1 erforderlich | foundation 1.13.1 | `compileSdk { release(37) { minorApiLevel = 2 } }` |
| „Unable to strip libaetherprobe.so“ (androidTest) | Bibliotheksmodule ohne `ndkVersion` suchten NDK 28.2 | `ndkVersion` zentral im Convention-Plugin |
| Modul `:rootfs` wäre nicht eingecheckt worden | `.gitignore`-Muster `rootfs/` aus Phase 0 | Muster entfernt (Kommentar in `.gitignore`) |

Ergebnis: Debug-APK 35 MB (unminifiziert), Release-APK 2,1 MB (R8, unsigniert).

### T-11 Unit-Tests

`./gradlew test` → **57 Tests, 0 Fehler, 0 übersprungen** (eindeutige Testfälle).

| Modul | Tests | Schwerpunkt |
|---|---|---|
| `:core:common` | 2 | Byte-Formatierung |
| `:runtime:api` | 4 | Validierung von `LaunchSpec`/`GuestCommand` |
| `:runtime:process` | 7 | echte Prozesse über `/bin/sh`: Exit-Code, stdout/stderr, leere Umgebung, Timeout-Kill, Enkelprozess hält Pipes offen (kein Hänger), Startfehler, 20 000 Zeilen ohne Verklemmung, Streaming-Reihenfolge |
| `:runtime:proot` | 5 | exakte PRoot-Kommandozeile, Bind-Validierung, „nicht paketiert“ |
| `:runtime:nativeprobe` | 8 | ELF-Parser (synthetisch + Host-Binary), Probe-Parser, Prototyp-Ablauf mit Fake-Programm und Host-ELF |
| `:engine:terminal` | 3 | Zellberechnung |
| `:engine:desktop` | 3 | Auflösung/Skalierung (u. a. 2800×1840 @ 280 dpi) |
| `:rootfs` | 5 | Path-Traversal-Schutz, Symlink-Regeln, Abschlussmarker |
| `:storage` | 4 | Pfadableitung, `lib*.so`-Regel, Traversal-Schutz |
| `:instance` | 5 | atomare JSON-Persistenz, Reload, defekte Datei, Id-Ableitung |
| `:backup` | 2 | Dateinamen (UTC) |
| `:compat` | 6 | Bewertung: Zielgerät-Profil, fehlendes ARM64, verweigertes mmap-exec, fehlgeschlagene Ausführung, ältere Android-Version, knappe Ressourcen |
| `:app` | 3 | ViewModels (StateFlow, Fehlerpfad), Teilen-Text |

### T-12 APK-Inhalt (Paketierung des nativen Testprogramms)

Geprüft mit `unzip`, `file`, `llvm-readelf` (NDK) und `apkanalyzer`:

```
lib/arm64-v8a/libaetherprobe.so: ELF 64-bit LSB pie executable, ARM aarch64,
    interpreter /system/bin/linker64, stripped
Type: DYN   Machine: AArch64   LOAD-Ausrichtung 0x4000 (16 KB)   GNU_STACK RW (nicht ausführbar)
<uses-sdk minSdkVersion="29" targetSdkVersion="36" />
android:extractNativeLibs="true"   android:allowBackup="false"   dataExtractionRules gesetzt
Berechtigungen: nur org.aetherlinux.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION (app-intern, AndroidX)
```

Gilt für Debug- und Release-APK. Nur die ABI `arm64-v8a` ist enthalten.

### T-13 Android-Lint

`./gradlew lint` (mit `checkDependencies`) → **No issues found**.
Behoben: `DataExtractionRules` (Sicherungsregeln ergänzt), `UnusedAttribute`
(`enableOnBackInvokedCallback` entfernt – bei targetSdk 36 Standard).
Bewusst unterdrückt (`lint.xml`): `OldTargetApi` (ADR-011), `ChromeOsAbiSupport` (ADR-009).

### T-14 Instrumentierungstests

`./gradlew assembleDebugAndroidTest` → baut. **Nicht ausgeführt** (kein Gerät/Emulator).

### T-15 NDK-Kompilat unter qemu-aarch64

`aether-probe.c` mit NDK r30 (`aarch64-linux-android29-clang -static -Werror`) gebaut und
unter `qemu-aarch64-static` ausgeführt → Exit 0, vollständige Ausgabe (47 Zeilen).
Belegt, dass der Code mit Bionic korrekt kompiliert und auf AArch64 läuft. Die Messwerte
selbst sind (wie in T-03) qemu-Artefakte und keine Android-Aussage.

### T-16 Frischer Klon

`git clone` des Commits in ein leeres Verzeichnis, dann
`./gradlew clean assembleDebug assembleRelease test lint assembleDebugAndroidTest`
ohne Configuration-Cache → **BUILD SUCCESSFUL**, Lint ohne Befund. Das Repository ist
vollständig (keine lokal fehlenden Dateien).

### T-17 Prüfprogramm (Regression)

`make -C tools/probe test-host test-aarch64` → beide Läufe vollständig, unverändert zu T-02/T-03.

### Nicht durchgeführt (mit Grund)

| Test | Grund |
|---|---|
| App/Probe auf dem Alexa Tablet 12 Pro | Kein Gerätezugriff → Gate G1 |
| `connectedDebugAndroidTest` | Kein Gerät; Emulator ohne KVM nicht betreibbar |
| Sichtprüfung der UI (Screenshots) | Kein Emulator; keine Screenshot-Test-Bibliothek eingebunden |

### T-18 – Erster CI-Lauf auf GitHub Actions (2026-12-16)

- Commit `eaf3598`, Workflow `.github/workflows/android.yml`, Auslöser `push` und `pull_request` (PR #1)
- Schritte: SDK/NDK/CMake-Installation, Probe `test-host`/`test-aarch64`, `./gradlew assembleDebug assembleRelease test lint assembleDebugAndroidTest`
- Ergebnis: beide Läufe **erfolgreich** (Job `build`: success)
- Damit ist der Build auch außerhalb dieser Arbeitsumgebung (frischer Runner) reproduzierbar.

---

## Phase 2 – 2026-12-16 (Linux-Runtime)

### Umgebung

- Wie Phase 1 (x86_64-Container, kein KVM, **kein Android-Gerät**), zusätzlich
  `qemu-aarch64-static` 8.2.2, cmake, Host-gcc.
- Netzwerk über einen TLS-abfangenden Egress-Proxy der Sandbox. Für Tests im Gast wird
  dessen CA zusätzlich gebunden (nur Test, siehe tools/runtime-e2e). Der Sandbox-DNS
  löst `archlinuxarm.org` nicht auf (Host: `getent` rc=2), `github.com` schon.
- **Grenze:** qemu-user emuliert kein `ptrace`. Deshalb lief hier ein **x86_64-PRoot**,
  das die aarch64-Gastprogramme über `--qemu` startet. Das ARM64-`libproot.so` aus der
  APK wurde gebaut und statisch geprüft, aber **nicht ausgeführt**.

### T-20 PRoot + talloc: Build (NDK und Host)

- NDK r30 (arm64-v8a, API 29): `libproot.so` = ELF64 AArch64 PIE, Interpreter
  `/system/bin/linker64`, NEEDED nur `libm`, `libdl`, `libc`; `libproot-loader.so` =
  statisch, Text bei `0x5400000000`, 16-KB-Ausrichtung. Eigener Patch 0001 nötig
  (fehlendes `#include <string.h>`, `third_party/README.md`).
- Host-Build (gcc, gleiche CMake-Datei): `libproot.so --root-id -r / sh -c 'id -u; uname -m'`
  → `0`, `x86_64`. Dieser Rauchtest läuft jetzt auch in der CI.

### T-21 Build, Unit-Tests, Lint (gesamtes Projekt)

`./gradlew assembleDebug assembleRelease test lint assembleDebugAndroidTest` → **BUILD SUCCESSFUL**.

| Modul | Tests | Fehlgeschlagen |
|---|---|---|
| `:rootfs` (Signatur, Extraktor, Konfiguration, AUR-Skript) | 21 | 0 |
| `:runtime:linux` (Benutzer, Pakete; E2E ohne `-Paether.e2e.dir` übersprungen) | 7 (1 übersprungen) | 0 |
| `:engine:terminal` | 16 | 0 |
| `:runtime:process` (inkl. `ProcessTree`) | 10 | 0 |
| `:runtime:proot` | 9 | 0 |
| übrige Module (app, backup, compat, core, desktop, instance, api, nativeprobe, storage) | 37 | 0 |

- Signaturtest mit echten Dateien: `archlinuxarm-keyring-20240419-2-any.pkg.tar.xz` + `.sig`
  (signiert von `68B3…E6A6`) → gültig; verändertes Byte → ungültig; fremder Schlüssel → abgelehnt.
- Lint: 0 Fehler (eine Warnung `InlinedApi` wurde behoben).
- APK (debug/release) enthält `lib/arm64-v8a/libproot.so`, `libproot-loader.so`,
  `libaetherpty.so`, `libaetherprobe.so`; Release-APK 3,4 MB (R8).

### T-22 Echte Installation des Arch-Linux-ARM-RootFS (Host)

`ArchEndToEndTest` mit `RootfsInstaller` – derselbe Code wie in der App:

- HTTPS-Download von `de3.mirror.archlinuxarm.org`, 829 367 415 Bytes, 289 s.
- OpenPGP-Prüfung der `.sig` gegen den gepinnten Schlüssel: gültig (~3 s).
- Entpacken: 49 104 Einträge, 33 457 Dateien, 2 820 Verzeichnisse, 10 994 Symlinks,
  1 833 Hardlinks kopiert, 2 112 939 831 Bytes, **0 abgelehnt** (~10 s).

### T-23 Grundbefehle im Gast (PRoot, qemu-user)

`uname -m` → `aarch64`; `/etc/os-release` → `Arch Linux ARM`, `ID=archarm`;
`pacman --version` → `Pacman v7.1.0 - libalpm v16.0.1`; `bash` 5.3; `id` → root.

### T-24 Ersteinrichtung

`pacman-key --init` (7 s), `--populate archlinuxarm` (1 s), Entfernen von
`linux-aarch64`/Firmware (11 s), `pacman -Syu --noconfirm` (exit 0, 216 s – pacman 7.1
mit der Konfiguration aus ADR-020), Benutzer `aether` (uid 1001, Gruppe wheel).
pacman-Hooks melden für systemd korrekt „Skipped: Current root is not booted“.

### T-25 Selbsttest (`RuntimeSelfTest`, wie in der App)

Alle 9 Prüfungen **PASS**: Architektur, Distribution, pacman, DNS (`getent ahosts github.com`),
HTTPS (`curl https://archlinuxarm.org/` → 200), Prozesse/Pipes/Signale, Testpaket
(`pacman -S tree` → `tree 2.1.0-1`), Persistenz, Benutzer-Sitzung (`id -un` → `aether`).
In Lauf 2 schlug DNS mit Ziel `archlinuxarm.org` fehl – Ursache ist der Sandbox-DNS
(auch auf dem Host rc=2), nicht der Gast; das Prüfziel ist seitdem einstellbar.

### T-26 Persistenz nach Neustart

Neuer PRoot-Prozess mit neuer `LinuxEnvironment`: Marke des vorigen Laufs gelesen
(`vorher: …`), `pacman -Q tree` → `tree 2.1.0-1`. Über mehrere Testläufe (Stunden,
neue JVMs) blieben Installation, Pakete und Benutzer erhalten.

### T-27 Entwicklungswerkzeuge (als Benutzer `aether`)

`pacman -Syu --needed base-devel git python nodejs gcc rust openssh make` → exit 0.
Ergebnis: `git 2.56.1`; `python 3.14.10` mit `ssl` (OpenSSL 3.5); `node v26.15.0 arm64`;
C-Programm mit gcc kompiliert und ausgeführt; `rustc 1.100.1`, Rust-Programm kompiliert und
ausgeführt; `OpenSSH_10.6p2`.

### T-28 AUR-Build ohne sudo (`aether-aur-build`, ADR-021)

`pfetch-git`: `fetch` (Benutzer, git clone von aur.archlinux.org) → `install-deps` (root)
→ `build` (Benutzer, `makepkg` mit fakeroot) → `install` (root, `pacman -U`) → alle exit 0,
`/usr/bin/pfetch` installiert. Dabei gefunden und behoben: `fetch` brach bei Paketen ohne
Abhängigkeiten ab (`grep` + `pipefail`). Weitere Beobachtungen: `neofetch` scheitert
korrekt an der PGP-Prüfung des Git-Tags, solange der Schlüssel nicht importiert ist (das
Skript gibt jetzt den `gpg --recv-keys`-Hinweis aus); `pfetch` (Tarball von
`github.com/…/archive/…`) bekam vom Sandbox-Proxy 403 – auch auf dem Host, kein Fehler der App.

Vollständiger Bericht: [docs/e2e/2026-12-16-host-qemu.md](e2e/2026-12-16-host-qemu.md).

## Phase 3 – 2026-12-16 (Terminal)

### Umgebung

Wie Phase 2: x86_64-Container ohne KVM und ohne Android-Gerät; JDK 21, Android SDK/NDK r30,
host-gebautes PRoot mit `qemu-aarch64-static`; Arch-Linux-ARM-RootFS aus T-22 (Benutzer `aether`).
Gast-Pakete: bash 5.3.20, zsh 5.9.2, fish 4.9.3, htop 3.5.3, tmux 3.8a, neovim 0.13.0, ncurses 6.6.

### T-29 Build, Unit-Tests, Lint

`./gradlew assembleDebug assembleRelease test lint assembleDebugAndroidTest` → **BUILD SUCCESSFUL**.

| Modul | Tests | Fehlgeschlagen |
|---|---|---|
| `:engine:terminal-emulator` (Termux-Upstream-Tests, unverändert) | 147 | 0 |
| `:engine:terminal` (Tastenkürzel inkl. QWERTZ, Einstellungen, Größe; Terminal-E2E ohne `-Paether.e2e.dir` übersprungen) | 13 (4 übersprungen) | 0 |
| `:app` (u. a. `WorkspaceLayout`: Tabs, Teilung, Aufräumen nach Schließen) | 9 | 0 |
| `:runtime:linux` (u. a. Standard-Shell, Profil „Terminal-Werkzeuge“) | 10 (1 übersprungen) | 0 |
| übrige Module | 81 | 0 |

- Lint: 0 Fehler. Gefunden und behoben: `RestrictedApi` (Überschreiben von
  `ComponentActivity.dispatchKeyEvent` → `Window.Callback`, ADR-028) und
  `DiscouragedPrivateApi` (Reflection auf `FileDescriptor.descriptor` in Termux-`TerminalSession`
  → `ParcelFileDescriptor.adoptFd`, `third_party/termux-terminal/PATCHES.md`).
  Verbleibende Warnungen stammen aus dem Termux-Quelltext (überflüssige `SDK_INT`-Prüfungen u. ä.).
- APK: `lib/arm64-v8a/libtermux.so` (9 KB, `LOAD`-Ausrichtung 0x4000, NEEDED nur libc/libm/libdl),
  Nerd Font 2 573 248 Bytes (`res/font/…`, im Release von R8 umbenannt); Release-APK 5,1 MB.
- Beim Bau des Host-`termux.c` fiel auf: glibc versteckt `clearenv`/`putenv`/`asprintf`/`strdup`
  unter `-std=c11` → `-D_GNU_SOURCE` nur im Host-Build (Bionic stellt sie ohnehin bereit).

### T-30 Terminal Ende-zu-Ende: echtes PTY + Termux-Emulator + Arch-Gast

`GuestPtyEndToEndTest` (`tools/runtime-e2e/run-host-e2e.sh … --terminal`): dasselbe `termux.c`
wie in der App (für den Host gebaut) öffnet ein PTY, darin PRoot mit dem Arch-RootFS; die Ausgabe
wertet der Termux-`TerminalEmulator` aus, Sondertasten kommen aus dem Termux-`KeyHandler`.
Geprüft wird der Bildschirminhalt des Emulators. **4 Tests, 0 Fehler** (Laufzeit ≈ 6 s).

| Prüfung | Ergebnis |
|---|---|
| bash als Login-Shell (Benutzer `aether`) | Prompt `[aether@vm ~]$` |
| `TERM`, `tput colors`, `COLORTERM` | `xterm-256color`, `256`, `truecolor` |
| True Color `ESC[38;2;255;100;0m` | Zelle trägt `0xffff6400` |
| 256er-Palette `ESC[38;5;196m` | Farbindex 196 |
| UTF-8 `äöüß€→日本|` | korrekt; `|` steht in Spalte 12 (日本 = 4 Spalten) |
| Resize 100×30 → 132×40 (`TIOCSWINSZ`) | `stty size` → `40 132` |
| htop | Oberfläche im alternativen Puffer, Fußzeile `F1Help … F10Quit`; F10 (KeyHandler) → exit 0 |
| tmux | Statuszeile `[0] 0:…`, Strg-b % teilt, Trennlinie `│` sichtbar; `kill-server` |
| Neovim | `nvim --clean`, Eingabe `hallo äß 日本`, Esc, `:wq` → `cat` zeigt den Text |
| zsh (`-f -i`) / fish (`--no-config -i`) | `ZSH_VERSION=5.9.2`, `FISH_VERSION=4.9.3` |

Hinweis: Unter qemu-user heißt das tmux-Fenster `qemu-aarch64-static` (O-33).

### Nicht durchgeführt (mit Grund)

| Test | Grund |
|---|---|
| Irgendein Lauf auf dem Alexa Tablet / unter Android 16 | Kein Gerät, kein ARM-Emulator (kein KVM) – O-16, O-21 |
| `ProotInstrumentedTest` (PRoot unter Android mit `-r /`) | nur kompiliert; braucht Gerät (`connectedDebugAndroidTest`) |
| ARM64-`libproot.so` ausführen | qemu-user unterstützt kein `ptrace` |
| Terminal-UI, Foreground Service, Benachrichtigung | kein Gerät/Emulator; nur kompiliert und gelintet |
| Terminal auf dem Gerät: Hardware-Tastatur (QWERTZ, AltGr, F-Tasten), IME-Verhalten, Maus, Eingabelatenz, Teilung/Tabs in der UI | kein Gerät/Emulator – O-30; Tastenkodierung und Programme nur im Host-E2E (T-30) |
| `ProotInstrumentedTest.terminalSessionRunsShellOnPty` (Termux-PTY unter Android) | nur kompiliert; braucht Gerät |
| Release-APK (R8) mit Signaturprüfung | kein Gerät – O-23 |
| Hintergrundbetrieb ≥ 1 h, Phantom-Prozess-Limit | kein Gerät – Gate G3/G4 |

## Desktop-Phase – 2026-12-17 (KDE-Anwendungen über TigerVNC)

### Umgebung

Wie Phase 3: x86_64-Container ohne KVM und ohne Android-Gerät; JDK 21, Android SDK/NDK r30.
Host-gebautes PRoot (mit Patch 0002 `--loopback-bind`) und `qemu-aarch64-static`;
Arch-Linux-ARM-RootFS aus T-22. Gast-Pakete: tigervnc 1.16.2, openbox 3.6.1, tint2 17.0.2,
dolphin/konsole/kate/krfb 26.12.0, systemsettings/breeze/kwin/plasma-workspace 6.8.4, kded 6.33.0,
qt6-base 6.12.1, mesa 26.3.2, dbus 1.16.6, pulseaudio 17.0, labwc 0.20.3, wayvnc 0.10.2.
Der Host-Test läuft als root, das Gerät dagegen als App-UID (siehe O-40).

### T-31 Untersuchung der Display-Backends (manuell, im Gast)

| Versuch | Ergebnis |
|---|---|
| Plasma-X11-Sitzung | `plasma-x11-session`, `kwin-x11` nicht im Repository |
| `kwin_wayland` (X11-Backend) in Xvnc | Abbruch: „X11 server is missing support for DRI3 1.2+, which the nested X11 backend requires“, auch mit `KWIN_COMPOSE=Q`/`O` |
| `kwin_wayland` in cage | Exit 1, `zwp_pointer_constraints_v1` fehlt |
| `kwin_wayland` in sway (headless, pixman) | „requires compositing … quit“ |
| `kwin_wayland --virtual` + plasmashell ohne systemd | startet (plasmashell, kded6, Xwayland, Portal), aber „Found no render device!“ – Screencast ohne Allocator |
| `krfb-virtualmonitor` | Segfault (gdb: `memcmp` ← `rfbShowCursor` ← `rfbSendFramebufferUpdate`, Framebuffer NULL); lauscht auf 0.0.0.0 |
| plasmashell unter labwc / X11 | zeichnet nichts (`ScreenPool` braucht `kde_output_order_v1`) |
| labwc (headless) + wayvnc `-u` (Unix-Socket) | funktioniert; Konsole über den eigenen RFB-Client korrekt dargestellt |
| Xvnc + Openbox + tint2 + KDE-Anwendungen | funktioniert → gewählt (ADR-030) |
| PipeWire + pipewire-pulse + WirePlumber ohne systemd | WirePlumber dauerhaft ≈ 100 % CPU (> 2,5 min), `pactl` ohne Verbindung → verworfen |
| PulseAudio (`-n`, eigene Konfiguration, `module-pipe-sink`) | Senke `aether` aktiv, 40 s FIFO-Strom = 40,3 s × 192 000 B/s, Testsignal vollständig angekommen |

### T-32 Desktop Ende-zu-Ende (`DesktopEndToEndTest`, 5 Tests, alle bestanden)

Aufruf: `tools/runtime-e2e/run-host-e2e.sh --desktop` (bzw. `./gradlew :engine:desktop:test
--tests '*DesktopEndToEndTest*' -Paether.e2e.dir=…`). Die echte `DesktopSession` startet
`aether-desktop session` über `LinuxEnvironment` (PRoot, `--loopback-bind`), der Test verbindet
sich mit dem RFB-Client der App über den Unix-Socket.

| Prüfung | Ergebnis |
|---|---|
| Start bis `Running` (Pakete bereits installiert) | 2 s bis `ready`; Taskleiste/Konsole erscheinen einige Sekunden später (qemu) |
| `vnc.sock` | Rechte `rw-------`; Display-Verzeichnis 0700 |
| abstrakte X11-Sockets (`@/tmp/.X11-unix/…` in `/proc/net/unix`) | 0 |
| Xvnc-Aufruf | `-rfbport -1 -rfbunixpath … -rfbunixmode 0600 -SecurityTypes VncAuth -nolisten tcp -nolisten local` |
| falsches Passwort / ohne Passwort | „Authentication failed“ / keine unterstützte Sicherheitsart `[2]` |
| Desktop gezeichnet | 68 Farben (Taskleiste mit Startern und Uhr), Screenshot `desktop-1-start.png` |
| Größenänderung per SetDesktopSize | 1280×800 → 1024×640 bestätigt |
| Strg+Alt+T öffnet Konsole, Tastatur (Belegung `de`) | getippt „äöüÄÖÜß@€µ{}[]|~“, im Gast identisch angekommen |
| Zwischenablage Android → Linux | `xclip -o` liefert „Grüße aus Android – 😀 ok“ |
| Zwischenablage Linux → Android | Client erhält „Linux sagt: Größe ✓“ |
| Stopp | `Stopped`, 0 verbliebene Prozesse, Socket und Passwortdatei entfernt |
| Audio-Brücke (Start mit `audio = true`, `pacat` 1 s Rauschen) | 4711 KiB in ≈ 25 s aus `audio.fifo` gelesen (Echtzeit-Rate), 186 KiB ≠ 0 (= 1 s Signal), Stopp entfernt die FIFO |

Zusätzlich manuell: PRoot `--loopback-bind` – ein Gast-Server, der `0.0.0.0` (TCP und UDP)
anfordert, lauscht tatsächlich auf `127.0.0.1` (`/proc/net/tcp`, `/proc/net/udp`).

### T-33 Build, Unit-Tests, Lint

`./gradlew assembleDebug assembleRelease test lint assembleDebugAndroidTest --rerun-tasks` → erfolgreich.

| Modul | Tests | übersprungen | Fehler |
|---|---|---|---|
| `:engine:desktop` (RFB-Client gegen Referenzdaten, VNC-Auth gegen `vncpasswd`, `KeyTranslator`, `Viewport`, `DesktopCheck`, Sitzungskonfiguration, `DisplayModeCalculator`) | 26 | 2 (E2E/Diagnose ohne `-Paether.e2e.dir`) | 0 |
| `:rootfs` (u. a. `DesktopSupportTest`: `bash -n`, Sicherheitsflags, manipulierte `session.conf` wird nicht ausgeführt) | 27 | 0 | 0 |
| `:runtime:proot` (u. a. `--loopback-bind`) | 10 | 0 | 0 |
| `:storage` (u. a. kurzer Display-Pfad < 108 Byte) | 5 | 0 | 0 |
| übrige Module | 216 | 5 | 0 |

### Nicht durchgeführt (mit Grund)

| Test | Grund |
|---|---|
| Desktop-Viewer in der App (`DesktopView`: `LocalSocket`, Touch, Maus, Touchpad-Gesten, Bildschirmtastatur, Vollbild, AudioTrack) | kein Gerät/Emulator (kein KVM) – O-34; nur kompiliert und gelintet. RFB-Protokoll, Tastatur-Keysyms und Zwischenablage sind im Host-E2E mit demselben Client geprüft |
| Leistung (Bildrate, Startzeit) auf dem Tablet | kein Gerät – O-35, Gate G5 |
| Hardwarebeschleunigung | kein Render-Node auf Android (ADR-032); im Host-Test ebenfalls keiner |
| KDE Discover | nicht kompatibel, nicht installiert (ADR-032) |

## Phase 4 – 2026-12-17 (Instanzverwaltung und Sicherungen)

Umgebung wie in der Desktop-Phase: Linux-Host (x86_64) mit qemu-user-static für den
aarch64-Gast, PRoot aus `third_party/` für den Host gebaut, bestehende Arch-Linux-ARM-Instanz
aus T-30/T-32. Der Host-Test läuft als root (siehe O-46).

### T-34 Build, Unit-Tests, Lint

`./gradlew assembleDebug assembleRelease test lint assembleDebugAndroidTest` → erfolgreich.

| Modul | Tests | übersprungen | Fehler |
|---|---|---|---|
| `:backup` (Rundreise mit Rechten 0000–0777, Symlinks inkl. hängender und absoluter, Hardlinks als Kopie, leere Verzeichnisse, mtimes, Unicode- und `\`-Namen, Sockets/FIFOs übersprungen; manipulierte Archive: Pfad-Traversal, Symlink-Elternverzeichnis, Duplikat, fremder Eintragstyp, falsche Prüfsumme, abgeschnittenes gzip, fehlendes Manifest, zu neue Formatversion; zu wenig Speicher; Abbruch räumt das Ziel auf; `RootfsSwap` inkl. Rollback und Absturz-Wiederherstellung) | 14 | 0 | 0 |
| `:rootfs` (u. a. `FileTreesTest`: 0000-Verzeichnis wird vollständig durchlaufen und wiederhergestellt; `DistributionTest`: Erkennung über `ID`/`ID_LIKE`, os-release über Gast-Symlinks, ELF-Architektur; Hostname in `/etc/hosts`; `\` ist ein normales Namenszeichen) | 37 | 0 | 0 |
| `:instance` (Umbenennen, Konfiguration validieren und speichern, alte JSON-Dateien ohne Konfiguration laden) | 11 | 0 | 0 |
| `:runtime:process` (`InstanceProcesses` gegen nachgebautes `/proc` und einen echten Prozess: Zuordnung über `--rootfs=`, Nachfahren und cwd; SIGTERM → SIGKILL, Gast vor Tracer, PID-Wiederverwendung erkannt) | 14 | 0 | 0 |
| `:app` (u. a. `ConfigParsingTest` für die Umgebungsvariablen-Eingabe) | 11 | 0 | 0 |
| übrige Module | 252 | 8 (E2E ohne `-Paether.e2e.dir`) | 0 |

Lint: keine neuen Warnungen (zwei durch den Umbau ungenutzte Strings entfernt).

**Ohne root:** Der erste CI-Lauf (Runner ohne root) scheiterte in `:backup` an Dateien mit Modus
0000, die lokal als root unbemerkt blieben:
- `BackupWriter`/`FileTrees.usage` setzten `u+rx` nur für das Auflisten eines 0000-Verzeichnisses;
  beim anschließenden Abstieg fehlte das `x`. Jetzt bleibt es für den ganzen Teilbaum gesetzt.
- `BackupReader` setzte erst die Rechte, dann die Zeit; Java öffnet die Datei zum Setzen der Zeit,
  was bei 0000 scheitert. Reihenfolge getauscht.

Lokal reproduziert und bestätigt mit entzogenen Root-Rechten
(`capsh --drop=cap_dac_override,cap_dac_read_search,cap_fowner -- -c "./gradlew :backup:test :rootfs:test …"`):
vorher 8 von 14 Fehlern, danach alle grün; neuer Regressionstest `FileTreesTest`.

### T-35 Instanz Ende-zu-Ende (`InstanceBackupEndToEndTest`, bestanden)

Gegen die echte Arch-Instanz (187 562 Einträge, 5 064 MiB):

| Schritt | Ergebnis |
|---|---|
| Erkennung (os-release, ELF) | „Arch Linux ARM“, `aarch64` |
| Prozesse finden (Shell, Hintergrundprozess, per `setsid` abgelöster Daemon) | 4 Prozesse inkl. Daemon, PSS ≈ 17 MB |
| Kontrolliert beenden | 27 ms, 0 × SIGKILL, 0 übrig |
| Sicherung schreiben | 2 294 MiB Archiv in 96 s; 30 Sockets/FIFOs übersprungen |
| Prüfung (gzip-CRC + SHA-256 über alle Einträge) | 18 s, in Ordnung |
| Wiederherstellung (Staging + `RootfsSwap`) | 23 s; 0 verworfene Symlinks; 31 Sonderbits (setuid/setgid/sticky) nicht anwendbar, wie bei der Installation |
| Baumvergleich Original ↔ Wiederherstellung (Typ, Modus, mtime, Größe, SHA-256, Link-Ziel) | 187 562 Einträge, **0 Abweichungen** |
| Wiederhergestellte Instanz starten | `os-release` korrekt, `pacman -Q` = 691 Pakete, Benutzer `aether` vorhanden, `/etc/shadow` 0600, `su aether` legt Datei im Home an |

**Gefundener Fehler:** Der erste Lauf scheiterte bei der Prüfung („Prüfsumme stimmt nicht“).
Ursache: `ArchiveEntryPolicy` behandelte `\` als Pfadtrenner, Namen wie
`system-systemd\x2dcryptsetup.slice` wurden umgeschrieben. Behoben (Korrektur an ADR-019 in
ADR-035), Regressionstests in `:rootfs` und `:backup`; Altlast in bestehenden Installationen: O-47.

### T-36 Oberfläche: Robolectric-UI-Tests in mehreren Fenstergrößen (bestanden)

Compose-UI-Tests laufen mit Robolectric 4.18.1 (Android 16 / API 36, natives Grafik-Rendering) auf
der JVM, ohne Gerät oder Emulator. `-Paether.screenshots=<dir>` speichert Bildschirmfotos zur
Sichtprüfung.

| Test | Fenster | Geprüft |
|---|---|---|
| `AppShellUiTest` – echter `DefaultAppContainer`, leerer App-Speicher | 1280×800 dp quer | Seitenleiste mit allen Bereichen und Statusfeld „Keine Instanz“; alle sechs Bereiche per Strg+Alt+1…6 (über `NavigationShortcuts.dispatch`, wie aus `MainActivity`); Einstellungen als Liste/Detail; „Über“ zeigt Version, Lizenz und die tatsächlich angeforderten Berechtigungen |
| | 800×1280 dp hoch | Symbolleiste, Wechsel zu „Dateien“ per Klick |
| | 640×800 dp (Split-Screen) | Symbolleiste, Einstellungen |
| | 400×800 dp hoch | untere Leiste, Instanzen, Einstellungen → Unterseite „Tastatur und Bedienung“ |
| | 800×360 dp quer (Telefon) | Symbolleiste statt unterer Leiste, Terminal-Leerzustand |
| `ScreensUiTest` – Übersicht und Dateien mit festen Testzuständen | 1100×1000, 400×1800, 700×900, 1100×760, 400×820 dp | Raster ein-/zwei-/vierspaltig, Liste + Detailbereich, Schnellaktion löst Aktion aus, Einstellungsliste, Tastenkürzel-Übersicht |
| `ComponentsUiTest` | 420×900 dp | Komponenten-Previews (Status, Kennzahl, Schnellaktion, Panel) |
| `NavigationTest`, `ActiveInstanceTest` (JVM) | – | Navigationsform je Fenstergröße; Kürzel nur mit Strg + linker Alt (nicht AltGr, nicht Meta); Wahl der aktiven Instanz |
| `GuestFileSystemTest` (`:rootfs`) | – | Auflisten, Gast-Symlinks innerhalb des RootFS, absolute Links verlassen das RootFS nicht, Löschen eines Links lässt das Ziel stehen, Namensprüfung, atomarer Import ohne Überschreiben inkl. Aufräumen bei Abbruch, Binär-/gekürzte Vorschau, Rechte |

**Mit den Bildschirmfotos gefundene und behobene Darstellungsfehler:**
- Text außerhalb einer `Surface` war schwarz auf schwarz → `AetherTheme` setzt `LocalContentColor`.
- Dateien, Detailbereich: Aktionsknöpfe wurden rechts abgeschnitten → umbrechende Zeile.
- Übersicht, schmales Fenster: Instanzname wurde vom Zustands-Chip abgeschnitten → Chip unter dem Namen.
- Einstellungen, zweispaltig: Kopf der Detailseite stand höher als der Listentitel → gleiche Oberkante.
- Symbolleiste: Einträge zeigten nur die Kurzbezeichnung („Optionen“) → volle Bezeichnung als
  Beschreibung für Screenreader.

**Robolectric-Abhängigkeit:** Maven Central lieferte die großen Robolectric-Artefakte mit HTTP 429
(Ratenbegrenzung). Die Gruppe `org.robolectric` wird deshalb aus Googles Spiegel von Maven Central
(`maven-central.storage-download.googleapis.com`) bezogen – derselbe Inhalt, nur für diese Gruppe.

### T-37 Build, Unit-Tests, Lint

`./gradlew assembleDebug assembleRelease test lint assembleDebugAndroidTest` → erfolgreich;
348 Tests, 8 übersprungen (E2E ohne `-Paether.e2e.dir`), 0 Fehler. Davon `:app` 32 (neu: 21 UI- und
Navigationstests), `:rootfs` 45 (neu: 8 `GuestFileSystemTest`). Lint: keine neuen Warnungen; durch
den Umbau ungenutzte Texte entfernt, `ModifierParameter` und `AutoboxingStateCreation` in neuem Code
behoben.

### Nicht durchgeführt (mit Grund)

| Test | Grund |
|---|---|
| Export/Import über das Storage Access Framework (Dateiauswahl, Cloud-Anbieter) | kein Gerät/Emulator – O-41; nur kompiliert und gelintet. Die Stream-Logik dahinter ist dieselbe wie im Host-Test |
| UI der Instanzverwaltung (Dialoge, Bestätigungen, Fortschritt) | kein Gerät – O-41 |
| Speicherplatzprüfung mit `StorageManager.getAllocatableBytes` | nur auf Android – O-41 |
| Modus-0000-Pfad im Host-E2E und auf Android | Host-E2E läuft als root; abgedeckt durch Unit-Tests ohne Root-Rechte (CI, `capsh`) – O-46 |
| Debian, Ubuntu, Fedora, Alpine | bewusst nur vorbereitet (ADR-033), nicht installierbar |
| Oberfläche auf dem Tablet (OLED, Split-Screen unter Fire OS, Tastatur-Hülle, Touchpad) | kein Gerät – O-48 |
| SAF-Import/-Export der Dateiverwaltung | kein Gerät – O-41/O-48; Stream-Logik im Host-Test geprüft |

## Einrichtungsassistent (ADR-038/039)

### T-38 Einrichtungs-Pipeline gegen echtes Arch Linux ARM (Host + qemu-user)

`SetupPipelineEndToEndTest` (`-Paether.e2e.profile=desktop`, vorhandene Instanz aus T-35):

- Alle Stufen liefen echt:
  - pacman-Einrichtung: Keyring, Kernelpakete, `pacman -Syu` („nothing to do“)
  - Messung im Gast: 15 fehlende Pakete, 9,3 MB Download, 58,6 MB installiert
  - Installation der Profilpakete und des Benutzers `aether`
  - Überprüfung, Abschlussmarker
- Ergebnis: `COMPLETED` nach 49 s mit 50 Fortschrittsereignissen.
- Alle 8 Prüfungen bestanden:
  - aarch64, `ID=archarm`, pacman 7.1.0, 445 Schlüssel-UIDs
  - 36 Profilpakete vollständig
  - git, Python 3.14, Node 26, GCC 16, rustc und cargo 1.100, OpenSSH 10.6, Neovim 0.13, tmux 3.8a
  - `Xvnc`, `openbox`, `tint2`, `dbus-daemon`, `dolphin`, `konsole`, `kate`, `systemsettings`
  - Schreibtest, Benutzer
- **Gefundener Fehler:** Beim Streaming enthält das Endergebnis von `JvmProcessRunner` keine
  Ausgabe. Die Messung schlug deshalb zunächst fehl („Paketgrößen konnten nicht ermittelt werden:
  OK“). Die Pipeline sammelt die Ausgabe jetzt selbst. Der Unit-Test-Fake verhält sich jetzt wie der
  echte Runner, damit der Fehler dort nicht mehr verdeckt wird.
- **Speicherschätzung**, validiert an derselben Instanz (684 Pakete, Dev + Terminal + Desktop):
  - pacman-Datenbank: 4167 MiB „Installed Size“
  - `du` ohne Cache: 4,6 GiB, also Faktor ≈ 1,15 (ADR-039)

### T-39 Build, Unit-Tests, UI-Tests, Lint

`./gradlew assembleDebug assembleRelease test lint assembleDebugAndroidTest` → erfolgreich.

- 375 Tests, 9 übersprungen (E2E ohne `-Paether.e2e.dir`), 0 Fehler.
- Neu: 11 `SetupPipelineTest`:
  - vollständiger Lauf
  - fehlgeschlagene Überprüfung bleibt unvollständig
  - Fortsetzen überspringt Erledigtes
  - neues RootFS verwirft alte Gast-Schritte
  - Downloadfehler wird der richtigen Stufe zugeordnet
  - Speichermangel stoppt vor pacman
  - Abbruch speichert `CANCELLED`
  - pacman-Fortschritt, Messung, Geschwindigkeit, Gewichtung
- Neu: 5 `ProfileSizesTest`:
  - Paketlisten stimmen in Kotlin, Ressource und Werkzeug überein
  - Formel der Schätzung
  - keine Plasma-Shell im Desktop-Profil
  - atomarer Store und Kürzung des Protokolls
- Neu: 9 `SetupWizardUiTest` (1280×800, 1100×760, 700×900, 400×860 dp) und 1 Ablauf im
  App-Gerüst: der Assistent öffnet sich beim ersten Start genau einmal und ist über das Dashboard
  wieder erreichbar.
- Lint: keine neuen Warnungen. `UsableSpace` ist behoben: Freier Speicher kommt von
  `StorageManager.getAllocatableBytes`.
- Sichtprüfung der Bildschirmfotos. Behoben: Auf dem Telefon wurde der Schritt-Titel von
  „Im Hintergrund fortsetzen“ abgeschnitten; der Titel steht jetzt in einer eigenen Zeile. Ein
  Eingabefehler erschien doppelt (am Feld und in der Leiste); die Leiste nennt jetzt nur den Grund.

### Nicht durchgeführt (mit Grund)

| Test | Grund |
|---|---|
| Frische Installation aller drei Profile über den Assistenten auf dem Tablet | kein Gerät – O-51 |
| Frischer Host-Lauf inklusive Download (Stufen 9–11) über die neue Pipeline | Download, Signatur und Entpacken sind dieselbe `RootfsInstaller`-Kette wie in T-35; die Pipeline-Abbildung ist im Unit-Test geprüft. Ein Neulauf (~830 MB) wurde nicht wiederholt |
| App-Neustart während einer echten Installation | nur als Unit-Logik (`recoverInterrupted`, `INTERRUPTED`) und UI-Zustand geprüft – O-51 |

## Sicherheitsüberprüfung (ADR-040, SECURITY.md)

### T-40 Sicherheitskorrekturen gegen echtes PRoot (Host + qemu-user)

PRoot wurde für den Host mit den Patches aus `third_party/` neu gebaut (`runtime/prootnative`,
CMake). Grund: Die vorhandene Host-Version kannte `--loopback-bind` noch nicht. Der erste Lauf
brach deshalb mit „unknown option '--loopback-bind'“ ab; das war ein Fehler der Testumgebung,
nicht der App.

- `SetupPipelineEndToEndTest` (Desktop-Profil, vorhandene Instanz) mit `--loopback-bind` als
  neuem Standard → `COMPLETED` nach 14 s, alle 8 Prüfungen bestanden (pacman-Keyring,
  Paketinstallation, Werkzeuge, Benutzer).
- Ausgehende Verbindungen unter `--loopback-bind`: `pacman -Sy` lud core, extra, alarm und aur
  erfolgreich (Exit 0).
- Ein Server, der `0.0.0.0` anfordert (`python3 -m http.server 8765 --bind 0.0.0.0`), lauscht
  laut `/proc/net/tcp` auf `0100007F:223D` (127.0.0.1:8765), Zustand `0A` (LISTEN).
- AUR-Hilfsskript (aus `AurSupport.GUEST_BUILD_SCRIPT` extrahiert, mit pacman-Attrappe):
  `install-deps` mit den Abhängigkeiten `glibc`, `--config=/tmp/evil` und `foo-bar` →
  pacman erhält `-S --needed --noconfirm --asdeps -- glibc foo-bar`. Die Option wird verworfen
  und gemeldet. `bash -n` meldet keinen Syntaxfehler.

### T-41 Build, Unit-Tests, Lint, APK-Prüfung

`./gradlew assembleDebug assembleRelease test lint assembleDebugAndroidTest` → erfolgreich.

- 388 Tests, 9 übersprungen (E2E ohne `-Paether.e2e.dir`), 0 Fehler. Neu (13):
  - `RootfsExtractorTest`: Datei ersetzt Symlink statt hindurchzuschreiben
  - `SignatureVerifierTest`: übergroße Signaturdatei wird vor dem Lesen abgelehnt
  - `BackupRoundTripTest.manifestLimitsAreEnforcedWhileWriting`: mehr Daten oder Einträge als
    im Manifest → Abbruch, kein Ziel bleibt zurück; gilt auch für `verify`
  - `InstanceConfigTest` (2): LAN-Freigabe standardmäßig aus, auch beim Lesen alter
    Konfigurationen; externe Sicherung ohne Autostart und LAN-Freigabe; ungültige Konfiguration
    wird durch die Ersatzwerte ersetzt
  - `ProotCommandBuilderTest` (2): Variablennamen wie `-S`, `A=B`, `--chdir` und NUL-Werte werden
    abgelehnt; Programm mit `=` wird abgelehnt
  - `LinuxEnvironmentTest` (2): `--loopback-bind` ist Standard; ohne ihn nur nach Freigabe; der
    Desktop erzwingt ihn immer
  - `TerminalLogTest` (2): OSC-, DCS- und DECRQM-Inhalte erscheinen nicht im Log
  - `LicenseAssetsTest` (2): Lizenztexte in der APK stimmen mit den Originalen überein
- Lint: 27 Hinweise wie vor der Überprüfung (`ObsoleteSdkInt`, `UseKtx`, `DefaultLocale`,
  `UseRequiresApi`), keine neuen, keine Sicherheitsprüfungen von Lint ausgelöst.
- Release-APK (`app-release-unsigned.apk`, `llvm-readelf` aus NDK 30):
  - `assets/licenses/` enthält 8 Lizenzdateien.
  - `libproot.so`, `libaetherprobe.so`, `libtermux.so`: PIE, `GNU_RELRO`, `BIND_NOW`,
    `GNU_STACK` RW (nicht ausführbar), `__stack_chk_fail` referenziert. Bei `libtermux.so` ist
    das neu (S-11).
  - `libproot-loader.so`: statisch und freestanding, `GNU_STACK` RW, ohne Stack-Schutz
    (läuft vor jeder libc).
- Suche nach Geheimnissen im Arbeitsbaum und in der Git-Historie (private Schlüssel, Cloud- und
  GitHub-Tokens, `password=`, `api_key`): keine Treffer. Keine Keystores oder `.env`-Dateien
  eingecheckt, keine Signaturpasswörter in Gradle-Dateien.
- Lizenzprüfung: 116 aufgelöste Laufzeit-Artefakte aus `releaseRuntimeClasspath`, Lizenz je
  Artefakt aus dem POM (fünf über das Eltern-POM): Apache-2.0 oder Bouncy Castle (MIT). Dazu
  kommen die Quellkomponenten aus `third_party/`. Alle sind GPLv3-verträglich
  (THIRD_PARTY_LICENSES.md).

### Nicht durchgeführt (mit Grund)

| Prüfung | Grund |
|---|---|
| Alle Maßnahmen auf dem Tablet (SELinux, `--loopback-bind` unter Android, Lizenzansicht) | kein Gerät – O-16, O-54 |
| Abgleich der Abhängigkeiten mit einer Schwachstellendatenbank (OSV, OWASP Dependency-Check) | Die Datenbanken sind aus dieser Umgebung nicht erreichbar. Die Versionen sind vom 2026-12-16. Nachholen in CI mit Netzzugang |
| Erreichbarkeit eines Gast-Servers aus dem LAN bzw. durch eine andere App | Kein zweites Gerät und keine zweite App. Geprüft wurde die tatsächliche Bindungsadresse im Kernel (`/proc/net/tcp`) |
| UI-Test für das LAN-Kontrollkästchen im Konfigurationsdialog | Die Logik ist über `InstanceConfig` und `LinuxEnvironment` getestet; der Dialog wurde nur kompiliert |

### T-42 Leistungsprofile (ADR-041) – Host, nicht Zielgerät

Keine Leistungsmessung auf dem Tablet. Die folgenden Angaben stammen vom x86-Host mit qemu-user
und belegen nur die **Funktion**. Zeiten unter Emulation sind kein Benchmark für ARM64-Geräte.

- `DesktopEndToEndTest` (PRoot + qemu-user, echtes TigerVNC/KDE aus Arch Linux ARM): 5/5
  bestanden. Xvnc startet mit `-FrameRate=30` (Standardprofil *Ausgewogen*) und nimmt die
  Option an. Im Gast steht danach `AnimationDurationFactor=0` in `~/.config/kdeglobals` (per
  `kwriteconfig6`). Nach dem Stoppen der Sitzung sind 0 Prozesse übrig.
- Unit-Tests neu: `PerformanceProfileTest` (4: Standard = *Ausgewogen*, Profil anwenden ergibt
  dieses Profil und ändert nur Profilwerte, Einzeländerung = individuell, Scrollback in den
  Grenzen der Engine), `InstanceProcessesTest.cpuTicksAndPercent` (utime+stime aus
  `/proc/<pid>/stat`, Prozentrechnung, ungültige Intervalle → kein Wert),
  `DesktopSessionConfigTest` (`FPS`/`ANIMATIONS` in `session.conf`, Bildrate außerhalb 5–60
  abgelehnt), `DesktopSupportTest` (`-FrameRate` gesetzt, eingeschleuste Befehle in `FPS` und
  `ANIMATIONS` werden nicht ausgeführt).
- `./gradlew assembleDebug assembleRelease test lint assembleDebugAndroidTest` → erfolgreich:
  393 Tests, 8 übersprungen (E2E ohne `-Paether.e2e.dir`), 0 Fehler. Lint: dieselben 27
  Hinweise wie in T-41.
- **Nicht gemessen** (O-57): CPU-Last, RAM, Akkuverbrauch, Startzeit von Instanz und Desktop,
  Terminal- und VNC-Latenz, Rendering- und Dateisystemleistung auf dem Gerät, jeweils pro
  Profil.

### T-43 Gesamtprüfung: alle Host-E2E-Suiten, vier behobene Fehler

Übersicht und Einordnung in [TESTING.md](../TESTING.md). Alles auf dem Host (PRoot + qemu-user),
nicht auf dem Tablet.

- Frische Erstinstallation in leerem Verzeichnis (`ArchEndToEndTest`): 829 MB vom Spiegel de3,
  Signatur geprüft, 6 Einrichtungsschritte, Selbsttest 9/9, 4 min 26 s.
- Vorhandene Instanz: `ArchEndToEndTest` bestanden, `SetupPipelineEndToEndTest` (Desktop)
  bestanden, `GuestPtyEndToEndTest` 4/4, `DesktopEndToEndTest` 5/5 (nach den Korrekturen erneut
  ausgeführt), `InstanceBackupEndToEndTest` bestanden (Sicherung 5 129 MiB → 2 321 MiB in 169 s,
  Prüfung 18 s, Wiederherstellung 24 s, Bäume identisch).
- Behoben, jeweils mit Test, der ohne Korrektur rot war:
  - F-1: VNC-Rechtecke außerhalb des Bildpuffers → `IOException` statt Absturz bzw. stiller
    Überschreibung.
  - F-2: Obergrenzen für Längen vom Server vor der Allokation.
  - F-3: Startfehler der Desktop-Sitzung → `Failed` statt ungefangener Ausnahme; Fehlerhandler
    im App-Scope.
  - F-4: Foreground Service ruft vor dem Stoppen immer `startForeground()` auf.
- Neu: `DesktopSessionFailureTest`, `ForegroundTrackerTest`, zwei Fälle in `RfbClientTest`,
  `ForegroundLifecycleInstrumentedTest` (nur kompiliert, kein Gerät).

### T-44 Veröffentlichungsvorbereitung: reproduzierbarer Build, Workflows (ADR-042)

Alles auf dem Host, nicht auf dem Tablet; die Workflows liefen nicht auf GitHub.

- Zwei Release-Builds in verschiedenen Verzeichnissen unterschieden sich zunächst in
  `libproot.so`, `libtermux.so`, `libaetherprobe.so` (absolute Pfade in `__FILE__`/Debug-Infos,
  danach nur noch Build-IDs durch den CMake-Hash-Ordner in `DW_AT_comp_dir` bzw. im
  `generated/`-Include-Pfad von PRoot). Nach `-ffile-prefix-map`, `-ffile-compilation-dir=.` und
  der Abbildung des PRoot-Build-Ordners: Commit `307f359` als Arbeitsverzeichnis und als
  frischer Klon mit anderem SDK-Pfad ohne Build-Cache → `app-release-unsigned.apk` bytegleich
  (`b35e3bf1…027a`).
- Vollbuild: 398 Tests, 9 übersprungen, 0 Fehler; Lint 27 alte Hinweise; Host-PRoot gebaut und
  gestartet.
- GitHub Actions (PR #8, Commit `6bdc478`): Push- und PR-Lauf von `android.yml` erfolgreich;
  Gradle-Distribution gegen `distributionSha256Sum` geprüft. Release-APK des Push-Laufs
  (`5cf1e77f…799f` laut Job-Log) bytegleich mit lokalem Klon ohne Build-Cache.
- `sign-apk.sh` mit Wegwerf-Schlüssel, `compare-apks.sh`, `check-and-hash.sh` (inkl.
  Negativfall), `actionlint`, Geheimnis-Scan über die gesamte Historie: siehe TESTING.md.


### T-45 Abschluss-Audit 0.1.0-alpha.1 – Host, nicht Zielgerät

- Vollbuild `clean assembleDebug assembleRelease test lint assembleDebugAndroidTest --offline`:
  404 Tests, 9 übersprungen, 0 Fehler; Lint 27 bekannte Hinweise. Neu `DiagnosticsTest` (6/6).
- Host-PRoot aus dem aktuellen `runtime/prootnative` (mit `-ffile-prefix-map` für den
  CMake-Build-Ordner) gebaut; damit alle Host-E2E-Suiten gegen echtes Arch Linux ARM unter
  qemu-user erneut ausgeführt:
  - `ArchEndToEndTest` (vorhandene Instanz): bestanden.
  - `SetupPipelineEndToEndTest` (Profil Desktop): bestanden (19 s).
  - `GuestPtyEndToEndTest`: 4/4.
  - `DesktopEndToEndTest`: 5/5 (74 s).
  - `InstanceBackupEndToEndTest`: bestanden – 4 Prozesse (3 Gast) gefunden und in 29 ms beendet,
    0 übrig; 193 349 Einträge, 5 129 MiB → 2 321 MiB Archiv in 100 s; Vergleich Original ↔
    Wiederherstellung: 0 Abweichungen.
- Debug-APK `aether-linux-0.1.0-alpha.1-arm64-v8a-debug.apk`: versionCode 3, nur `arm64-v8a`,
  `extractNativeLibs=true`, Debug-Signatur (v2) gültig, SHA-256 im Release-Dokument. Nicht
  installiert (kein Gerät).
- Nicht ausgeführt: Diagnosebericht auf einem Gerät (Sammeln, `logcat`, SAF-Export).


### T-46 Desktop: GUI-Programme starten nicht (0.1.0-alpha.2) – Host, nicht Zielgerät

- Nachgestellt mit Host-PRoot und Arch Linux ARM unter qemu-user, Aufrufparameter wie in der App
  (`--sysvipc`, `--link2symlink`, `-L`, `-p`, `--kill-on-exit`, Bindungen `/dev`, `/proc`, `/sys`,
  `/dev/shm`). Laufende Desktop-Sitzung und ein zweiter PRoot-Prozessbaum wie ein Terminal-Tab:
  - `kate` ohne `DISPLAY` → SIGABRT (Qt ohne Display); `DISPLAY=:1 kate` → „Authorization
    required, but no authorization protocol specified“.
  - Mit `DISPLAY`, `XAUTHORITY`, `DBUS_SESSION_BUS_ADDRESS` der Sitzung → Kate-Fenster.
- Nach dem Fix: `bash --login` im Tab-gleichen Aufruf ohne Display-Bindung → `DISPLAY=:1`,
  Konsole- und Dolphin-Fenster (`xwininfo`). Beim Beenden werden `env` und `xauthority`
  gelöscht; 0 Gast-Prozesse bleiben übrig.
- `aether-desktop diagnose` mit laufender Sitzung: Starttest Konsole, Dolphin und Kate je
  Fenster nach 2–3 s, `qtdiag6 -platform xcb` Exit 0 (Qt 6.12.1 auf xcb), xterm „nicht
  installiert“. Ohne Sitzung: Starttest übersprungen, Exit 0.
- `DesktopEndToEndTest` mit dem neuen Skript: 5/5. Vollbuild `test lint assembleDebug`:
  405 Tests, 9 übersprungen, 0 Fehler (neu: Profil-Test in `DesktopSupportTest`); Lint
  unverändert 27 Hinweise.
- Debug-APK 0.1.0-alpha.2: versionCode 4, `arm64-v8a`, gleiches Debug-Zertifikat wie alpha.1,
  SHA-256 in `docs/releases/0.1.0-alpha.2.md`. Nicht installiert (kein Gerät).
- Nicht ausgeführt: alles auf dem Gerät, insbesondere der Start aus dem Desktop-Menü auf dem
  Tablet und die Phantom-Prozess-Grenze unter Last.


### T-47 KDE Plasma 6 (0.1.0-alpha.3) – Host, nicht Zielgerät

- Host: Arch Linux ARM aarch64 unter qemu-user, Host-PRoot mit den App-Parametern, kein GPU, kein
  `/dev/udmabuf` (Kernel ohne `CONFIG_UDMABUF`). Pakete: Plasma 6.8.4, KWin 6.8.4, Qt 6.12.1,
  Mesa 26.3.2, libei 1.6.0, xorg-xwayland 24.1.15.
- Ohne Shim: `kwin_core: Found no render device!` → KWin beendet sich. Mit `libaether-udmabuf.so`:
  „Chose /dev/udmabuf as the primary GPU“ (llvmpipe).
- `aether-desktop session` mit `SESSION=plasma`: Hilfsprogramme im Gast gebaut, Sitzung bereit; es
  laufen kwin_wayland, Xwayland, startplasma-wayland, plasma_session, ksmserver, kded6, plasmashell,
  powerdevil, kactivitymanagerd, Portale, ksecretd – 30 Gastprozesse.
- Per RFB (Python-Client und `DesktopEndToEndTest` mit dem RFB-Client der App): Panel in Breeze
  Dark; Startmenü öffnet, Suche „kons“ → Konsole; Alt+Leertaste öffnet KRunner, „dolphin“ → Dolphin
  in Breeze Dark; Maximieren über die Titelleiste; `äöüÄÖÜß@€µ{}[]|~` korrekt im Gast
  (Keysyms über EIS).
- Aus einem zweiten PRoot-Baum (wie ein Terminal-Tab): `DISPLAY=:0`, `xdpyinfo` 1280×800,
  plasmashell am Sitzungsbus; `aether-desktop diagnose`: Konsole, Dolphin, Kate je Fenster nach
  2–3 s, qtdiag6 Exit 0.
- Abstrakte Sockets: KWin öffnet `@/tmp/.X11-unix/X0` und `X1`. Ein `bind`-Hook, der sie auf
  Dateisystem-Sockets umlenkt, ließ Xwayland keine Verbindungen mehr annehmen (`xrdb` hing,
  Backlog von `/tmp/.X11-unix/X0` voll) – verworfen, siehe ADR-043.
- Beenden über die Stopp-Datei: 13–26 s, danach 0 Gastprozesse. Einmal erreichte die Abmeldung
  das 10-s-Limit, danach griff TERM.
- Openbox-Sitzung (`SESSION=openbox`) unverändert: `DesktopEndToEndTest` a–e grün (Socket 0600,
  0 abstrakte Sockets, Passwortprüfung, Größenänderung, Tastatur, Zwischenablage in beide
  Richtungen, 0 Restprozesse, Audio-Brücke). Neu f (Plasma): grün, Beenden nach 13 s.
- Vollbuild `test lint assembleDebug`: grün; Lint unverändert bis auf die alte `UseKtx`-Stelle.
- Nicht ausgeführt: alles auf dem Gerät; Skalierung ≠ 1 nur im Code (`native-resolution`, logische
  EIS-Koordinaten), nicht im Test; Touch über EIS; Leistung.

### T-48 GPU: VirGL-Server, Geräteanalyse, Grafikmodus (0.1.0-alpha.4) – Host, nicht Zielgerät

- Android-Build (NDK 30, CMake über Gradle `:runtime:gpu`): `libaethervirgl.so` (virglrenderer 1.3.0
  + vtest + libepoxy, NEEDED nur liblog/libm/libdl/libc; EGL/GLES werden zur Laufzeit geladen) und
  `libaethergpuinfo.so` sind in der APK. **Auf Android nicht ausgeführt.**
- Host-Kette mit derselben `aether_egl.c` (Host-EGL Mesa llvmpipe, `EGL_PLATFORM=surfaceless`),
  Gast Arch Linux ARM unter qemu-user, Mesa 26.3.2, `GALLIUM_DRIVER=virpipe`:
  `eglinfo -B` → `virgl (LLVMPIPE (LLVM 20.1.2, 256 bits))`, GL 4.3, ES 3.2;
  `glmark2 --validate` build/texture/phong „Validation Success“, refract „Unknown“.
- `aether-desktop gltest` (Prüfbild 512×512, Pixelprüfung): VirGL ok (Pixel 255,128,64,255),
  7,91 ms/Bild; llvmpipe im emulierten Gast ok, 6774 ms/Bild. Die Zeiten sagen nichts über eine GPU
  (Host-llvmpipe nativ gegen Gast-llvmpipe unter qemu). `GlSelfTest` wertet das korrekt als „nicht
  Hardware“ (Host-Renderer llvmpipe).
- `app_gl_env`: RENDER=virgl mit Socket → virpipe; ohne Socket → llvmpipe mit Meldung; RENDER=software
  → llvmpipe.
- `glxinfo` mit virpipe: X-Fehler BadMatch bei `X_GetImage` (Mesa-Software-Winsys) – bekannte
  Einschränkung.
- `DesktopEndToEndTest` (Openbox a–e, Plasma f, Software-Rendering): 6/6 grün.
- Vollbuild `test lintDebug assembleDebug`: grün; Lint ohne neue Befunde (übrige in Termux-Code bzw.
  alt).
- Nicht ausgeführt: alles auf dem Gerät (welche GPU, ob virgl auf dem Android-Treiber startet, Leistung,
  Plasma-Shell mit VirGL); Venus/Zink nicht implementiert (ADR-044).

### T-49 Desktop-Viewer: Shared Memory, Plasma-Größenänderung und -Zwischenablage (0.1.0-alpha.5) – Host, nicht Zielgerät

- `DesktopEndToEndTest` (Openbox a–e, Plasma f, echter App-RFB-Client, Gast unter qemu-user): 6/6 grün.
  - Openbox wie bisher: Größenänderung 1280×800 → 1024×640, deutsche Tasten, Zwischenablage beide
    Richtungen, Audio, 0 Restprozesse.
  - Plasma: 4096 Farben, Konsole über KRunner, deutsche Tasten über EIS, **871 Shared-Memory-Rechtecke**
    (Bilder ohne Pixel im Socket), Zwischenablage Android → Linux („Grüße aus Android – € 😀“ in
    Klipper) und Linux → Android („Linux sagt: Größe €“ über Klipper), **Größenänderung 1280×800 →
    1024×640 während der Sitzung** (kscreen-doctor, Brücke meldet neue Größe, Bild danach gezeichnet),
    Abmeldung nach 13 s.
- Gefundene und behobene Fehler: Klipper sendet `clipboardHistoryUpdated`, bevor
  `getClipboardContents` den neuen Text liefert – die Brücke liest jetzt mehrmals nach und ignoriert nach
  einer Übergabe aus Android abweichende (veraltete) Antworten, bis Klipper den übergebenen Text zeigt.
  KWin speichert Laufzeitmodi in `kwinoutputconfig.json` – wird vor dem Start gelöscht. Im Test:
  `dbus-send` ohne `--print-reply` ändert Klipper nicht; KRunner-Rangfolge der Testinstanz wird
  zurückgesetzt.
- `RfbClientTest`: Shared-Memory-Rechtecke ergeben dieselben Pixel; Kopie 1920×1200 aus dem gemappten
  Puffer 1,0–1,3 ms gegen 2–6 ms Raw-Umrechnung (Host-JVM, Einzelmessung, ohne Socketübertragung).
- Vollbuild `test lintDebug assembleDebug`: grün; Lint ohne neue Befunde in den geänderten Dateien.
- Nicht ausgeführt: alles auf Android (Werkzeugleiste, Vollbild/Immersive, Mausfang, Touch, Drehen,
  Split-Screen, Wiederverbindung nach App-Wechsel, Latenz); Ziehen & Ablegen nicht gesondert getestet.

### T-50 Ressourcen: schlanke Plasma-Sitzung, Prozessverwaltung, Diagnose (0.1.0-alpha.6) – Host, nicht Zielgerät

- Manuelle Plasma-Sitzung (Gast Arch Linux ARM unter qemu-user, 1280×800, Leerlauf nach Bereitschaft
  + 60 s bzw. + 150 s), Prozesse unterhalb des PRoot-Tracers gezählt: vorher 29, mit
  `EFFECTS=off SERVICES=minimal INDEXING=0` **14** (bash ×2, sleep, dbus-run-session, dbus-daemon,
  kwin_wayland_wrapper, kwin_wayland, Xwayland, aether-plasma-bridge, startplasma-wayland,
  plasma_session, kded6, ksmserver, plasmashell). Autostart-Overrides und `kwinrc [Plugins]` wie
  erwartet geschrieben; `org.a11y.Bus`-Aktivierung scheitert wie vorgesehen („Activated service
  'org.a11y.Bus' failed“), keine neuen Fehlermeldungen in `session.log`. RSS-Werte unter qemu nicht
  aussagekräftig, daher nicht angegeben.
- `DesktopEndToEndTest` (Openbox a–e, Plasma f mit Standard `EFFECTS=reduced SERVICES=minimal`):
  6/6 grün – Konsole über KRunner, 903 Shared-Memory-Rechtecke, Zwischenablage beide Richtungen,
  Größenänderung 1280×800 → 1024×640, 0 Restprozesse nach dem Stopp.
- Unit-Tests: Rollen-Einordnung (Desktop über Display-Bind-Mount und über geerbte Umgebung,
  Terminal, verwaist) und gezieltes Beenden nur der Desktop-Prozesse (`InstanceProcessesTest`);
  `/proc/meminfo`- und `/proc/self/limits`-Parser (`AppResourcesTest`); `session.conf` mit
  EFFECTS/INDEXING/SERVICES (`DesktopSessionConfigTest`); Profile (`PerformanceProfileTest`).
- AOSP-Quelltext geprüft (`PhantomProcessList`, `ActivityManagerConstants`): Standard 32, Kill nach
  oom-Priorität der Eltern-App, jüngste zuerst.
- Nicht ausgeführt: alles auf Android (Phantom-Process-Killer, LMK, Exit-Gründe, PSS-, Swap- und
  Prozesswerte der Übersicht, Wirkung der Profile auf Akku und Bildrate). Der 5-Minuten-Startabbruch
  und die Restprozess-Bereinigung der App sind nur durch Code und Unit-Test belegt, nicht end-to-end.

### T-51 Audio, Mikrofon, Anwendungsverwaltung, App-Start (0.2.0-alpha.1) – Host, nicht Zielgerät

- Paketdatenbank Arch Linux ARM (aarch64) geprüft: dolphin, konsole, kate, firefox 162.0.1,
  chromium 159, libreoffice-fresh 26.8.3, gimp 3.2.8, krita 6.0.5, filezilla 3.72.1 vorhanden;
  `code`, `code-oss`, `vscodium`, `electron` nicht vorhanden. Statusskript der App im Gast:
  alle neun als verfügbar, dolphin/konsole/kate als installiert erkannt.
- Installation wie in der App (`pacman -Syu --needed --noconfirm filezilla`, als root unter PRoot,
  qemu-user, ohne TTY): Exit 0, 14 Pakete, 15 MiB Download. Die Ausgabe ohne TTY enthält keine
  „(i/n)“-Zähler, sondern „Packages (14)“ und je Paket „x downloading...“/„installing x...“ – der
  Fortschrittsparser wurde daraufhin angepasst (Unit-Test mit dieser Ausgabe).
  Entfernen (`pacman -Rns --noconfirm filezilla`): Exit 0, alle 14 Pakete entfernt, `.desktop` weg.
- Manuelle Plasma-Sitzung mit `AUDIO=1 MIC=1`: `audio.fifo` und `mic.fifo` angelegt; Standard-Senke
  `aether`, Standard-Quelle `aether_mic`. Mikrofon: Host schrieb 440-Hz-Ton nicht blockierend in
  `mic.fifo`, `parec -d aether_mic` nahm 796800 Byte in 8 s auf; ohne Leser wurde verworfen (kein
  Blockieren). Ausgabe: `pacat` → 1 MB aus `audio.fifo` gelesen. Im Leerlauf `SUSPENDED`.
- Startanforderungen: `../evil.desktop` verworfen („Ungültige Startanforderung“), `nicht-da.desktop`
  → Protokoll „ist nicht installiert“, `org.kde.kate.desktop` gestartet (Kate-Prozess in der Sitzung).
  `filezilla.desktop` stürzte im Host-Test ab: glycin (Bildlader von GTK) startete bwrap, das mit
  Root-Capabilities des Test-Containers „Unexpected capabilities“ meldete. Mit entzogenen
  Capabilities (`setpriv --bounding-set=-all`, wie eine Android-App) meldet bwrap „Creating new
  namespace failed“, glycin lädt laut eigener Meldung ohne Sandbox, FileZilla öffnet seine Fenster
  („Welcome to FileZilla“ per `xwininfo`). Nach dem Sitzungsende FIFOs und `launch/` entfernt.
- `DesktopEndToEndTest` 6/6 grün. Test e angepasst: mit `module-suspend-on-idle` fließt nur während
  der Wiedergabe (471 KiB in 25 s bei 1 s Rauschen, vorher Dauerstrom aus Stille); Test f startet
  zusätzlich Kate über `requestLaunch` (läuft) und prüft, dass eine ungültige ID abgelehnt wird.
  Erster Lauf scheiterte an der alten Erwartung in e (f nur als Folgefehler).
- Unit-Tests: Katalog/Status/Skripte und pacman-Fortschritt (`AppCatalogTest`), `.desktop`-Parser
  inkl. Symlink und Hidden-Überschreibung (`DesktopEntriesTest`), `MIC=` und Desktop-IDs
  (`DesktopSessionConfigTest`), Puffergröße (`BufferTunerTest`). Lint ohne neue Warnungen.
- Nicht ausgeführt: alles auf Android (AudioTrack/AudioRecord, Latenz, Lautstärketasten,
  Kopfhörer, Bluetooth, BECOMING_NOISY, Berechtigungsdialog, UI der Anwendungsverwaltung),
  Installation von Firefox/Chromium/LibreOffice/GIMP/Krita (Größe), Start von Chromium.
