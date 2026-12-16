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
