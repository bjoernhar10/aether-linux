# Machbarkeitsanalyse: PRoot + Arch Linux ARM unter Android 16

Stand: 2026-12-16 · Phase 0 · Autor: Projektteam Aether Linux

Diese Analyse trennt strikt zwischen

- **[Q] belegt** – aus offizieller Dokumentation oder Quellcode (Quelle angegeben),
- **[E] Erfahrungswert** – aus etablierten Projekten (Termux, UserLAnd), nicht offiziell garantiert,
- **[A] Annahme** – plausibel, aber auf dem Zielgerät noch zu messen (→ `tools/probe`).

Auf dem Zielgerät selbst wurde in Phase 0 **noch nichts** gemessen (kein Gerätezugriff
in dieser Entwicklungsumgebung). Siehe [TESTLOG.md](TESTLOG.md).

---

## 0. Zielgerät

| Eigenschaft | Wert | Status |
|---|---|---|
| Gerät | Amazon Alexa Tablet 12 Pro (2026) | [Q] Amazon Developer Docs „Alexa Tablet 12 Pro Model“ |
| Betriebssystem | Android 16, API-Level 36 (nicht mehr Fire OS), mit Google Play | [Q] Amazon Developer Docs |
| SoC | MediaTek Dimensity 8400 (4 nm), 8× Cortex-A725 (1× 3,25 GHz, 3× 3,0 GHz, 4× 2,1 GHz) | [E] GSMArena, devicespecifications.com, PCMag |
| GPU | Arm Mali-G720 (MC7) | [Q] Amazon Developer Docs; GSMArena |
| RAM / Speicher | bis 16 GB / 128–256 GB (UFS 3.1/4.0) | [E] Amazon-Produktseite, GSMArena |
| Display | 11,95″, 2800×1840 | [E] GSMArena |

Folgerungen:

- **ARMv9.2-A, nur AArch64.** Cortex-A725 führt keinen AArch32-Code aus → nur
  `aarch64`-RootFS möglich, kein `armv7h`. Arch Linux ARM `aarch64` zielt auf ARMv8-A
  und läuft auf ARMv9 unverändert. [Q] Arm-Kerndokumentation / [A] auf Gerät via `hwcap` prüfen.
- **Mali statt Adreno.** Der verbreitete Weg zu GPU-Beschleunigung in Linux-auf-Android-
  Projekten (Mesa *Turnip* + Zink) funktioniert **nur** mit Qualcomm Adreno. Für Mali
  gibt es keinen gleichwertigen Weg ohne Root (siehe §9).
- **Viel RAM.** 16 GB machen einen KDE-Desktop speicherseitig realistisch; der Low-Memory-Killer
  ist weniger kritisch als auf typischen Geräten.

---

## 1. Android-App-Sandbox

- Jede App läuft unter eigener Linux-UID und in einer SELinux-Domain, die vom
  `targetSdkVersion` abhängt (`untrusted_app_27`, `untrusted_app_29`, `untrusted_app_30`,
  `untrusted_app_32`, `untrusted_app` …). [Q] AOSP `system/sepolicy`, `seapp_contexts`
- Private Daten liegen unter `/data/data/<paket>` bzw. `/data/user/0/<paket>`
  (SELinux-Typ `app_data_file`). Nur dort und im App-spezifischen externen Speicher
  darf die App ohne Zusatzrechte schreiben.
- Die APK und ihre extrahierten nativen Bibliotheken (`nativeLibraryDir`,
  `/data/app/…/lib/arm64`) sind **schreibgeschützt** und als ausführbar gekennzeichnet.
- Kein Root bedeutet: kein `chroot`, kein `mount`, keine Gerätedateien anlegen, kein
  Wechsel der UID, keine echten Dateieigentümer außer der App-UID.

**Konsequenz:** Alles, was Linux-Distributionen an Root-Rechten erwarten (Dateieigentum
`root`, `chown`, `mknod`, `chroot`, Bind-Mounts), muss **emuliert** werden → PRoot (§5).

---

## 2. SELinux – was die Policy tatsächlich erlaubt

Gelesen im AOSP-Quellcode, Zweig `main` (Dezember 2026):
`system/sepolicy/private/untrusted_app_all.te` und `untrusted_app_27.te`. [Q]

```te
# untrusted_app_all.te – gilt für ALLE Drittanbieter-Apps
allow untrusted_app_all app_data_file:file { r_file_perms execute };
auditallow untrusted_app_all app_data_file:file execute;
allow untrusted_app_all system_linker_exec:file execute_no_trans;
allow untrusted_app_all app_data_file:{ lnk_file sock_file fifo_file } create_file_perms;
allow untrusted_app_all self:process ptrace;
create_pty(untrusted_app_all)
virtualizationservice_use(untrusted_app_all)   # aber Permission MANAGE_VIRTUAL_MACHINE nötig

# untrusted_app_27.te – NUR für targetSdk 26..28
allow untrusted_app_27 app_data_file:file execute_no_trans;
```

Was das bedeutet:

| Operation | targetSdk ≤ 28 | targetSdk ≥ 29 |
|---|---|---|
| `execve()` einer Datei in `app_data_file` (`execute_no_trans`) | erlaubt | **verboten** |
| `mmap(PROT_EXEC)` einer Datei in `app_data_file` (`execute`) | erlaubt | **erlaubt**, aber mit `auditallow` protokolliert |
| `execve("/system/bin/linker64", …)` | erlaubt | erlaubt (eingeführt für Chrome Crashpad) |
| `execve()` aus `nativeLibraryDir` (`apk_data_file`) | erlaubt | erlaubt [E] Termux/UserLAnd-Praxis |
| `ptrace` auf Prozesse derselben Domain | erlaubt | erlaubt |
| Symlinks, FIFOs, Unix-Sockets im Datenverzeichnis | erlaubt | erlaubt |
| Hardlinks (`link`) im Datenverzeichnis | [E] verweigert | [E] verweigert |
| Pseudo-Terminals (`/dev/ptmx`) | erlaubt | erlaubt |
| `/proc/stat`, `/proc/uptime`, `/proc/vmstat` | verweigert (`dontaudit` seit Android 8) | verweigert |

Warnsignal: Das `auditallow` auf `app_data_file:file execute` zeigt, dass Google diese
Nutzung beobachtet. Eine künftige Android-Version **könnte** auch `mmap(PROT_EXEC)` aus
dem Datenverzeichnis verbieten. Das ist das größte strategische Risiko des gesamten
PRoot-Ansatzes (→ [RISKS.md](RISKS.md), R-01).

---

## 3. Native Executables und W^X

Offizielle Aussage (Android 10 Behavior Changes, „Removed execute permission for app
home directory“) [Q]:

> „Untrusted apps that target Android 10 cannot invoke `execve()` directly on files within
> the app's home directory. […] Apps should load only the binary code that's embedded
> within an app's APK file.“

Erlaubte Wege, nativen Code zu starten:

1. **Binaries als `lib<name>.so` in `jniLibs/arm64-v8a/` der APK.** Mit
   `android:extractNativeLibs="true"` (bzw. `packaging.jniLibs.useLegacyPackaging = true`)
   extrahiert der Paketmanager sie nach `nativeLibraryDir`, wo `execve()` erlaubt ist.
   Die Datei muss nicht wirklich eine Bibliothek sein – ein PIE-Executable genügt. [E]
2. **ELF-Loader im Userspace.** Ein Programm aus (1) blendet ein beliebiges ELF aus dem
   Datenverzeichnis per `mmap(PROT_EXEC)` ein und springt hinein. Genau das macht der
   **PRoot-Loader** (`PROOT_LOADER`). [Q] SELinux-Regel oben, [E] Termux/UserLAnd
3. **`/system/bin/linker64 <pfad>`** – der Android-Linker lädt ein *bionic*-ELF. Für
   glibc-Binaries (Arch) **nicht** geeignet, da Arch-Programme `ld-linux-aarch64.so.1`
   erwarten. Nur für eigene, gegen bionic gebaute Hilfsprogramme interessant.
4. **targetSdk 28.** Umgeht W^X vollständig (Termux-Weg auf F-Droid), ist aber
   rückwärtsgewandt: Android 14+ verweigert die Installation von targetSdk < 23, und
   künftige Mindestwerte sind absehbar; Google Play verlangt aktuelle targetSdks;
   Android-16-Verbesserungen für große Bildschirme greifen nicht. → nur Notfall-Variante.

Weitere W^X-Details:

- Ab Android 10 dürfen per `dlopen()` geladene Bibliotheken keine Text-Relokationen haben.
  [Q] Für glibc-Programme unter PRoot irrelevant (die lädt `ld-linux` selbst).
- Anonymer Speicher RW→RX (JIT) ist erlaubt (Java/ART-JIT, Chrome). [E] → `probe`
- **16-KB-Seiten:** Android 15+ unterstützt Geräte mit 16-KB-Speicherseiten; native
  Bibliotheken müssen dafür mit 16-KB-ELF-Ausrichtung gebaut werden. [Q]
  developer.android.com/guide/practices/page-sizes. Unsere eigenen `.so` werden mit
  `-Wl,-z,max-page-size=16384` gebaut. Arch-Binaries für `aarch64` werden vom GNU-Linker
  standardmäßig mit 64-KB-`max-page-size` gelinkt und sind damit meist kompatibel; Pakete
  mit fest kodiertem `PAGE_SIZE=4096` (z. B. manche jemalloc-Builds) wären es nicht.
  Ob das Tablet 4 KB oder 16 KB nutzt: [A] → `probe` (`page_size`).

---

## 4. Prozessmanagement

### 4.1 Prozesse einer App

- Eine App darf beliebig viele Kindprozesse per `fork()`/`execve()` erzeugen
  (innerhalb ihrer Domain). [Q] AOSP-Policy
- Android betrachtet Kindprozesse, die nicht vom System-Zygote stammen, als
  **„Phantom-Prozesse“**.

### 4.2 Phantom Process Killer (Android 12+)

[E] Dokumentiert durch AOSP-Code (`PhantomProcessList`) und Termux-Dokumentation, nicht auf
developer.android.com:

- Systemweit werden höchstens **32 Phantom-Prozesse** (über **alle** Apps) geduldet;
  darüber werden die ältesten mit `SIGKILL` beendet.
- Phantom-Prozesse mit übermäßiger CPU-Last im Hintergrund werden ebenfalls beendet.
- Android 12L/13: abschaltbar nur über `adb shell device_config …` / `settings put global …`.
- **Android 14+:** In den Entwickleroptionen gibt es den Schalter
  „**Disable child process restrictions**“ / „Beschränkungen für untergeordnete Prozesse
  deaktivieren“ – **ohne ADB**. Ob Amazon diesen Schalter auf dem Alexa Tablet anbietet: [A].

**Bedeutung für KDE Plasma:** Eine Plasma-Sitzung besteht aus 30–60 Prozessen
(kwin, plasmashell, kded, dbus, pipewire, Xwayland, kioworker …). **Ohne deaktivierte
Beschränkung ist Plasma unter Android 12+ praktisch nicht stabil betreibbar.**
Ein Terminal mit wenigen Prozessen ist dagegen unkritisch. → [RISKS.md](RISKS.md), R-02.

### 4.3 PRoot und Prozesse

- PRoot ist **ein** Tracer-Prozess, der alle Linux-Prozesse als Tracees verfolgt. Jeder
  Linux-Prozess bleibt ein echter Kernel-Prozess (zählt also als Phantom-Prozess).
- Beendet Android den PRoot-Tracer, sterben die Tracees mit (`PTRACE_O_EXITKILL`).
- Es gibt kein Init-System: **systemd kann nicht als PID 1 laufen** (keine Namespaces,
  kein cgroup-Zugriff, keine echten Mounts). Dienste (dbus, pipewire) startet Aether
  selbst als Sitzungsprozesse.

---

## 5. PRoot und ptrace

### 5.1 Funktionsweise

PRoot (GPL-2.0-or-later) setzt via `ptrace(PTRACE_SYSCALL)` auf jeden Syscall der
verfolgten Prozesse auf, übersetzt Pfade (`-r rootfs`, `-b` Bind-Mounts), täuscht Root
vor (`-0`, Fake-UID 0), ersetzt Hardlinks durch Symlinks (`--link2symlink`) und startet
Programme über seinen Loader (`PROOT_LOADER`). Mit `PTRACE_O_TRACESECCOMP` + seccomp-BPF
werden nur relevante Syscalls angehalten (deutlich schneller). [E] Termux-Fork von PRoot

### 5.2 Ist ptrace erlaubt?

Ja: `allow untrusted_app_all self:process ptrace;` [Q]. Der Tracer (PRoot) ist Elternprozess
der Tracees und in derselben Domain. Android-Kernel aktivieren Yama in der Regel nicht
restriktiv; und selbst mit `ptrace_scope=1` ist Tracing des eigenen Kindes erlaubt. [A] → `probe`

### 5.3 seccomp-Filter der App

Seit Android 8 installiert Zygote einen seccomp-Filter für alle App-Prozesse. Syscalls
außerhalb der erlaubten Liste lösen `SIGSYS` aus. [Q] Android-Blog „Seccomp filter in
Android O“. Die Liste orientiert sich an bionic; glibc und moderne Desktop-Software
nutzen evtl. Syscalls, die dort fehlen (`clone3`, `rseq`, SysV-IPC `shmget`,
`io_uring_*`, `landlock_*`). Der Filter wird an Kindprozesse vererbt und kann nicht
entfernt werden – PRoot kann blockierte Syscalls nur **vor** dem Kernel abfangen und
emulieren oder einen Fehler zurückgeben. [A] → `probe` (`syscall_*`).

Bekannte Lösungen [E]:

- `shmget` & Co.: PRoot-Erweiterung `--sysvipc` emuliert SysV-IPC (Termux-Fork).
- `clone3`: glibc fällt bei `ENOSYS` auf `clone` zurück – PRoot muss `ENOSYS` liefern statt
  `SIGSYS` durchzulassen.
- `rseq`: glibc ≥ 2.35 registriert rseq, toleriert aber `ENOSYS`
  (`GLIBC_TUNABLES=glibc.pthread.rseq=0` als Notlösung).

### 5.4 Kosten

Jeder abgefangene Syscall kostet mehrere Kontextwechsel. Rechenlastige Programme laufen
nahezu nativ, syscall-lastige (Paketinstallation, Kompilieren, Dateimanager) spürbar
langsamer (Faktor 1,5–3 ist Erfahrungswert). [E]

### 5.5 /proc und /sys

Android verbirgt `/proc/stat`, `/proc/uptime`, `/proc/vmstat`, teils `/proc/net/*` und
`/sys/class/net`. Linux-Werkzeuge (top, KSysGuard, NetworkManager-Applets) erwarten sie.
Lösung: PRoot bindet erzeugte Ersatzdateien ein (`-b fake_stat:/proc/stat`). [E] proot-distro

---

## 6. Android-16-spezifische Einschränkungen

Quelle: developer.android.com „Behavior changes: Apps targeting Android 16“ und
„Foreground service types / timeouts“ [Q].

| Änderung | Auswirkung | Maßnahme |
|---|---|---|
| Hintergrundausführung nur über Foreground Service mit deklariertem Typ (seit Android 14) | Linux-Sitzung muss in einem FGS laufen, sonst wird sie im Hintergrund eingefroren/beendet | FGS-Typ `specialUse` mit `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`; sichtbare Benachrichtigung |
| `dataSync`/`mediaProcessing` FGS: Zeitlimit 6 h / 24 h (seit Android 15) | Ungeeignete Typen | Nicht verwenden |
| Kein `dataSync`-FGS aus `BOOT_COMPLETED` (Android 15) | Autostart beim Booten eingeschränkt | Kein Autostart; Sitzung startet durch Nutzer |
| Große Bildschirme: Orientierung/Resizability-Sperren werden ignoriert (targetSdk 36, ≥ 600 dp) | Desktop-Ansicht muss jede Fenstergröße beherrschen | Desktop-Auflösung dynamisch an Fenstergröße koppeln (XRandR/Output-Resize) |
| Edge-to-Edge nicht mehr abschaltbar, Predictive Back | Darstellung, Zurück-Taste | Insets korrekt behandeln; Zurück-Geste nicht an Linux durchreichen |
| Local Network Permission (in 16 opt-in, Durchsetzung später angekündigt) | Linux-Programme mit LAN-Zugriff (ssh im LAN, mDNS, Samba) könnten künftig eine Runtime-Berechtigung brauchen | Frühzeitig deklarieren/anfragen, sobald verpflichtend |
| GPU-Syscall-Filterung: veraltete/Profiling-Mali-IOCTLs blockiert (OEM opt-in) | Direkter Zugriff auf `/dev/mali0` aus Linux-Userspace noch unrealistischer | GPU nur über Android-APIs (GLES/Vulkan) ansprechen |
| Akku-Optimierung / App-Standby | Drosselung im Hintergrund | Nutzer um Ausnahme bitten (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`), optional |
| Safer Intents | Explizite Intents nötig | Normale Android-Hygiene |

Nicht betroffen (nach heutigem Stand [Q]): `ptrace`, `execve` aus `nativeLibraryDir`,
`mmap(PROT_EXEC)` aus dem Datenverzeichnis.

---

## 7. ARM64-Kompatibilität

- Arch Linux ARM liefert `aarch64`-Pakete (ARMv8-A Baseline) mit glibc. Läuft auf
  Cortex-A725 nativ, keine Emulation nötig. [Q] archlinuxarm.org
- Keine 32-Bit-ARM-Programme möglich (Hardware ohne AArch32). Kein Problem für Arch
  `aarch64`, aber relevant für evtl. proprietäre armhf-Software.
- x86-Programme bräuchten Box64/FEX – außerhalb des Projektumfangs.
- Kernel: Android-GKI-Kernel (6.x). Linux-Userspace sieht diesen Kernel; Arch-Pakete,
  die Kernelmodule oder bestimmte Kernel-Features verlangen (Docker, Flatpak/bwrap,
  WireGuard-Kernelmodul), funktionieren nicht.

---

## 8. Arch-Linux-ARM-RootFS unter PRoot

| Schritt | Herausforderung | Lösung |
|---|---|---|
| Download | Offizielles `ArchLinuxARM-aarch64-latest.tar.gz` (+ `.md5`, `.sig`) von archlinuxarm.org | Signatur mit Arch-Linux-ARM-Build-Key prüfen (Key in APK gepinnt) |
| Entpacken | Hardlinks, setuid-Bits, Gerätedateien, root-Eigentum | Entpacken **unter PRoot** mit `-0 --link2symlink` (bsdtar im RootFS) oder eigener Extraktor in der App, der Hardlinks → Symlinks/Kopien umsetzt, `/dev`-Knoten auslässt und Eigentümer in einer Metadaten-DB speichert |
| `/dev`, `/proc`, `/sys` | Nicht mountbar | PRoot-Bindings auf Android-`/dev`, `/proc`, `/sys` + Ersatzdateien |
| pacman | Erwartet Root; pacman ≥ 7 nutzt Sandbox (Landlock, Download-User) | Fake-Root (`-0`); `DisableSandbox` in `pacman.conf` [E] proot-distro |
| pacman-Hooks | Rufen `systemctl`, `systemd-tmpfiles`, `ldconfig` auf | Größtenteils offline lauffähig; `systemctl` ohne laufendes systemd scheitert harmlos |
| Kernel-Paket | `linux-aarch64` im Tarball, unnötig | Nach Bootstrap entfernen, `IgnorePkg` |
| Keyring | `pacman-key --init && pacman-key --populate archlinuxarm` | Läuft unter PRoot [E] |
| DNS | Android hat kein `/etc/resolv.conf` | Aether erzeugt `resolv.conf` aus Android-`LinkProperties` |
| Speicherbedarf | Basis ≈ 1–2 GB, Plasma-Desktop ≈ 4–6 GB | Hinweis vor Installation |

**KDE Plasma (Stand Dezember 2026):** Plasma 6.8 hat die X11-Sitzung entfernt; Arch
liefert seit Oktober 2026 nur noch Wayland-Plasma. [Q] KDE-Blog „Going all-in on a Wayland
future“ (26.11.2025). Folgen für die Architektur: siehe ARCHITECTURE.md §5.

---

## 9. Grafik

| Weg | Voraussetzung | Bewertung |
|---|---|---|
| **llvmpipe** (Mesa, CPU-Rendering) | nichts | Funktioniert sicher; 8 Kerne A725 genügen für 2D-Desktop bei reduzierter Auflösung/Skalierung. **Startpunkt.** |
| **virglrenderer** mit Android-GLES-Backend (Server in der App, Guest nutzt `virgl`-Mesa-Treiber) | eigener Build | Bewährt in Termux-Projekten [E], GL ≈ 4.x-Teilmenge, mittlerer Aufwand |
| **Venus** (Vulkan über virglrenderer) / Zink | Vulkan-Treiber des Geräts | Experimentell |
| **Turnip + Zink** | Adreno-GPU + KGSL-Zugriff | **Nicht möglich** (Mali) |
| **Panfrost/PanVK** (freier Mali-Treiber) | DRM-Kernel-Treiber `panthor` | **Nicht möglich** (Android nutzt proprietäres `kbase` `/dev/mali0`; Android 16 filtert Mali-IOCTLs zusätzlich) |

---

## 10. Fazit

**Machbar mit Einschränkungen.**

- *Terminal + Arch Linux ARM + pacman:* **hoch wahrscheinlich machbar**, alle nötigen
  Rechte sind nach AOSP-Policy für targetSdk 36 vorhanden (ptrace, mmap-exec, exec aus
  `nativeLibraryDir`).
- *KDE Plasma:* **machbar, aber mit zwei harten Hürden:** (1) Phantom-Process-Killer
  muss vom Nutzer über die Entwickleroptionen deaktiviert werden (sonst instabil),
  (2) Plasma ist Wayland-only → kwin_wayland muss verschachtelt in einem
  App-eigenen Display-Server laufen, zunächst ohne GPU-Beschleunigung.
- *Strategisches Risiko:* Android könnte `mmap(PROT_EXEC)` aus dem Datenverzeichnis
  künftig verbieten (`auditallow`). Gegenmaßnahme: austauschbares Backend
  (ADR-003), QEMU-System-Emulation als Rückfallebene.

Alle [A]-Punkte werden in Phase 1 mit `tools/probe` auf dem Tablet gemessen.

---

## Quellen

- Android 10 Behavior Changes – Removed execute permission for app home directory:
  https://developer.android.com/about/versions/10/behavior-changes-10#execute-permission
- Android 16 Behavior Changes (targetSdk 36):
  https://developer.android.com/about/versions/16/behavior-changes-16
- Foreground service types / timeouts:
  https://developer.android.com/develop/background-work/services/fgs/service-types ,
  https://developer.android.com/develop/background-work/services/fgs/timeout ,
  https://developer.android.com/about/versions/14/changes/fgs-types-required
- 16-KB-Seitengrößen: https://developer.android.com/guide/practices/page-sizes
- AOSP SELinux-Policy:
  https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/main/private/untrusted_app_all.te ,
  https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/main/private/untrusted_app_27.te
- Amazon Alexa Tablet 12 Pro – Gerätespezifikation:
  https://developer.amazon.com/docs/device-specs/device-specifications-alexa-12-pro-models
- GSMArena (SoC/GPU): https://www.gsmarena.com/amazon_alexa_tablet_12_pro_(2026)-15001.php
- KDE: Going all-in on a Wayland future: https://blogs.kde.org/2025/11/26/going-all-in-on-a-wayland-future/
- Termux-Doku/Erfahrungen zum Phantom Process Killer:
  https://github.com/termux/termux-app/issues/2366 ,
  https://github.com/sabamdarif/termux-desktop/blob/main/docs/disable-phantom-process-killing.md
- PRoot (Termux-Fork): https://github.com/termux/proot
- Arch Linux ARM: https://archlinuxarm.org/
