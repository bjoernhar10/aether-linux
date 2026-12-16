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
