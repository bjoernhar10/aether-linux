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
