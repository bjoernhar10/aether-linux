# aether-probe

Kleines, abhängigkeitsfreies C-Programm, das **auf dem Zielgerät** misst, ob die
Voraussetzungen für ein PRoot-basiertes Arch Linux ARM erfüllt sind. Es ersetzt
Annahmen aus der Recherche durch Messwerte.

## Was gemessen wird

| Bereich | Schlüssel | Warum relevant |
|---|---|---|
| System | `arch`, `kernel`, `page_size`, `hwcap*`, `selinux_context` | ARM64-Features, 4-KB- vs. 16-KB-Seiten, SELinux-Domain (`untrusted_app_XX`) |
| W^X | `wx_execve_writable` | Darf eine Datei aus dem App-Datenverzeichnis per `execve()` gestartet werden? (Android ≥ 10, targetSdk ≥ 29: erwartet *denied*) |
| W^X | `wx_mmap_exec_writable` | Darf ein Loader sie per `mmap(PROT_EXEC)` einblenden? (Grundlage des PRoot-Loaders, erwartet *ok*) |
| W^X | `wx_anon_mprotect_exec` | JIT-Muster (RW→RX), nötig für QEMU/JS-Engines |
| W^X | `wx_exec_via_linker64` | Start über `/system/bin/linker64` (Android-spezifischer Umweg) |
| ptrace | `ptrace_*` | `PTRACE_TRACEME`, Optionen inkl. `TRACESECCOMP`, Syscall-Stopps |
| Dateisystem | `fs_hardlink`, `fs_symlink`, `fs_mkfifo`, … | Hardlinks im RootFS (Arch-Tarball enthält welche) |
| Pfade | `path_*` | `/proc/stat`, `/proc/net/*`, `/dev/shm`, `/dev/mali0`, `/dev/kvm` … |
| Syscalls | `syscall_*` | Blockiert der App-seccomp-Filter Syscalls, die glibc/KDE nutzen (`clone3`, `rseq`, `close_range`, `shmget`, …)? |
| Namespaces | `userns_unprivileged` | Möglichkeit einer ptrace-freien Alternative |

Ergebniswerte: `ok`, `denied errno=…`, `reachable` (Kernel erreicht),
`enosys`, `eperm`, `blocked SIGSYS(seccomp)`, `n/a`.

## Bauen und ausführen

```sh
make test-host        # Linux-Host (nur Plausibilitätstest des Programms)
make test-aarch64     # ARM64-Build unter qemu-aarch64-static
make android NDK=/pfad/zum/android-ndk   # erzeugt build/libaetherprobe.so
```

Seit Phase 1 baut das Gradle-Modul `:runtime:nativeprobe` diese Quelle per
NDK/CMake als `libaetherprobe.so` und packt sie in die APK (`lib/arm64-v8a/`).
Die App startet sie aus `nativeLibraryDir` mit `filesDir/probe-work` als
Arbeitsverzeichnis (Bildschirm „Runtime“, Kompatibilitätsprüfung). Die Ausgabe
wird angezeigt und kann geteilt werden – nichts wird automatisch übertragen.
`tools/probe/aether-probe.c` bleibt die einzige Quelle.

> Hinweis: Unter `qemu-aarch64-static` sind `ptrace`, `execve` fremder Binaries
> und User-Namespaces nicht aussagekräftig (qemu-user emuliert sie nicht).
> Aussagekräftig ist nur der Lauf auf dem echten Gerät.
