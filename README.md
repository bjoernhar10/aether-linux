# Aether Linux

**Arch Linux ARM as a regular Android app – no root, no ADB, no Termux.**

Aether Linux is a standalone open-source Android app (GPLv3) and aims to be an alternative to
UserLAnd and Termux. The goal is a usable Arch Linux ARM desktop with KDE applications on
tablets with a physical keyboard and mouse.

> **Status: Linux runtime, terminal, desktop (KDE applications) and instance management with
> backups – tested on a Linux host, not yet on a device.**
> The app installs the official Arch Linux ARM rootfs (HTTPS, OpenPGP-verified), sets up pacman
> and opens Bash terminals under PRoot, as root or as a Linux user. PRoot and talloc are built
> from source with the NDK.
> **Tested:** the full chain on a Linux host with qemu-user (installation, `pacman -Syu`,
> package installs, git/Python/Node.js/GCC/Rust/OpenSSH, AUR builds, persistence – see
> [docs/TESTLOG.md](docs/TESTLOG.md)).
> **Not tested:** the tablet itself and Android 16. No device and no ARM emulator were available
> (O-16), so whether Android allows PRoot on the device is still open – see
> [Limitations](#limitations).

**Using the app:** see the [user guide](docs/USER-GUIDE.md) (installation, setup, terminal,
desktop, backups, troubleshooting). **Developing:** see [CONTRIBUTING.md](CONTRIBUTING.md).
The project documentation in `docs/`, `ARCHITECTURE.md`, `ROADMAP.md`, `SECURITY.md` and
`TESTING.md` is in German.

## Download

**Current version: 0.2.0-alpha.1** (test build, not published; see the
[release document](docs/releases/0.2.0-alpha.1.md) for known issues and what is still
unconfirmed, and the [hardware test plan](docs/HARDWARE-TESTPLAN.md), which needs no ADB).

No release has been published yet. Releases will appear on the GitHub Releases page with a signed
APK for `arm64-v8a` and a `SHA256SUMS` file. Check the APK before installing:

```sh
sha256sum -c SHA256SUMS --ignore-missing
```

Builds are reproducible: you can rebuild a release from its tag and compare it with the published
APK (see [CONTRIBUTING.md](CONTRIBUTING.md#reproducible-builds)). Every CI run also provides an
unsigned release APK and a debug APK as build artifacts.

## Goals

| Goal | Decision |
|---|---|
| Reference device | Amazon Alexa Tablet 12 Pro (2026), MediaTek Dimensity 8400, Mali-G720, Android 16 (API 36) |
| Architecture | ARM64 / AArch64 only (the Dimensity 8400 has no AArch32 support) |
| Privileges | No root, no unlocked bootloader, no ADB at runtime |
| Dependencies | Nothing from Termux or its packages |
| Distribution | Official Arch Linux ARM rootfs (`aarch64`) |
| Desktop | KDE Plasma 6 (KWin on a virtual Wayland output, software rendering, ADR-043); a simple Openbox session stays available |
| Graphics | OpenGL apps optionally on the GPU via VirGL (virglrenderer on Android's GLES driver, ADR-044, untested on devices); otherwise Mesa llvmpipe |
| Input | Physical keyboard and mouse/touchpad first |
| Ethics | No ads, no subscriptions, no telemetry, no network access without user action |

## How it works

Since targetSdk 29, Android does not let apps `execve()` programs from their writable data
directory (W^X). Three things are still allowed: (a) starting programs from the APK's read-only
library directory, (b) mapping files from the data directory as executable (`mmap PROT_EXEC`),
and (c) `ptrace` on the app's own child processes. Aether Linux therefore ships PRoot and its ELF
loader as `lib*.so` files inside the APK. PRoot intercepts every `execve()` of the Linux programs
and starts them through the loader. The unmodified Arch binaries run without Android ever seeing a
direct `execve()` on a writable file. Details and sources: [docs/FEASIBILITY.md](docs/FEASIBILITY.md).

## What works

- **Setup wizard** without terminal commands (ADR-038), in 15 steps:
  - checks the device (Android, CPU, PRoot, storage)
  - lets you pick a profile: Minimal, Developer or KDE Plasma desktop (ADR-043)
  - verifies the Linux environment inside the guest at the end
  - shows the storage needed per profile (from the package databases, ADR-039), progress,
    download speed and the log
  - saves its progress. An install can be cancelled, retried, resumed, and reset after
    confirmation.
- **Installation**: download with resume and mirror fallback, OpenPGP signature check, safe
  extraction, configuration, pacman setup (keyring, `pacman -Syu`), user accounts.
- **Terminal** (Termux engine):
  - real PTY, xterm-256color with 256 colours and true colour, UTF-8 including wide characters
  - scrollback up to 50,000 lines
  - mouse: wheel, right-click menu, middle-click paste, mouse reporting for tmux/htop/Neovim
  - selection, copy/paste with bracketed paste
  - tabs and split panes (side by side or stacked)
  - font size via keyboard or pinch; bundled Nerd Font (JetBrains Mono, OFL) or your own TTF/OTF
  - bash, zsh or fish as login shell
  - sessions keep running while you navigate and in the background (foreground service)
- **Physical keyboard**, including German QWERTZ, AltGr and dead keys. Ctrl, Alt, Shift, Esc, Tab,
  F1–F12, arrows, Home/End and PgUp/PgDn reach the program unchanged. With a keyboard attached, no
  on-screen keyboard appears.
- **Users**: root and user sessions (`useradd` in the guest); the process count is shown against
  Android's phantom process limit.
- **Self-test in the app**: `uname -m`, `os-release`, pacman, DNS, HTTPS, processes/signals,
  package install, persistence, users – the result can be shared.
- **"Install developer tools"**: base-devel, git, python, nodejs, gcc, rust, openssh …
- **AUR**: `aether-aur-build fetch|install-deps|build|install` (no sudo, ADR-021).

### Interface

Monochrome OLED design: black, white and greys, no accent colours; state is shown through shape
and text (ADR-036). There are six sections:

- **Overview**: active instance, distribution from os-release, runtime status, device and
  instance memory, storage, running terminal sessions, desktop status, quick actions. All values
  are real measurements.
- **Terminal**
- **Desktop**
- **Linux instances**
- **Files**: browse the guest file system, preview, create folders, rename, delete with
  confirmation, permissions, import/export via the Android file picker, open a terminal in a
  folder (ADR-037)
- **Settings**

Navigation adapts to the window size: side rail, icon rail or bottom bar, also in split screen.
Ctrl + left Alt + 1…6 switches sections, Tab moves focus, right-click opens context menus.

### Instances and backups

- **Instances**: several Linux instances, each with its own rootfs, configuration and processes.
  You can create, rename, start, stop, restart and delete them (deleting asks first).
- **Status per instance**:
  - state (stopped/running/…) and what is running: terminals, desktop, autostart
  - process list with memory use (PSS)
  - installed distribution and architecture, read from `/etc/os-release` and the ELF header
  - disk usage
- **Configuration**: hostname, locale, time zone, custom DNS servers, environment variables, an
  autostart script, and whether guest servers may be reachable from the local network (off by
  default).
- **Starting** an instance applies the configuration and runs the autostart script. **There is no
  init system**: services only run if you start them (ADR-034).
- **Stopping** ends the desktop, autostart and terminals of the instance, then every remaining
  process of its rootfs, including detached daemons (SIGTERM, 5 s, SIGKILL).
- **Terminal and KDE desktop** can be opened or stopped directly from the instance.
- **Backups** (`.aether-backup.tar.gz`) via the Storage Access Framework, with progress:
  - create, verify, export, import (as a new instance) and restore
  - SHA-256 integrity check; file modes, symlinks and timestamps are preserved
  - running processes are stopped cleanly first
  - a restore replaces the rootfs only after the archive has been verified; on error the old
    state stays (ADR-035)
- **Distributions**: Arch Linux ARM can be installed. Debian, Ubuntu, Fedora and Alpine Linux are
  prepared in the architecture (detection, package management) but **cannot be installed yet**
  (ADR-033).

### Desktop (KDE Plasma 6)

- **Desktop tab**: check and install packages (visible in the terminal); choose the session; start,
  stop and restart it. Stopping logs out of Plasma and then ends all desktop processes.
- **KDE Plasma 6 session** (default, ADR-043), tested on the Linux host only:
  - the real KWin (Wayland, virtual output, with Xwayland) and Plasma shell: panel, application
    launcher, task manager, system tray, widgets, KRunner, window management
  - Dolphin, Konsole, Kate and KDE System Settings, Breeze Dark by default
  - started without systemd (`startplasma-wayland` with its own D-Bus session bus)
  - software rendering with Mesa llvmpipe; `/dev/udmabuf`, which KWin needs for this and Android
    does not provide, is emulated for KWin by a small preload library
  - optional GPU acceleration for OpenGL programs: a VirGL server (virglrenderer 1.3.0) inside
    the app runs guest Mesa's commands on Android's OpenGL ES driver; a self-test decides whether
    "Automatic" uses it (ADR-044, not tested on a device)
  - a small RFB bridge reads frames from KWin's screenshot interface and sends input through
    KWin's EIS interface (libei); both are compiled inside the guest from source shipped in the app
- **Openbox session** (fallback, not Plasma): TigerVNC (Xvnc), Openbox and tint2 with the same
  KDE applications (ADR-030..032).
- **Display and input**:
  - toolbar with full screen, keyboard combinations, input mode, resolution, zoom, graphics,
    audio, restart and stop; a special-keys bar (sticky modifiers, F1–F12)
  - full screen; the resolution follows the window (rotation, split screen), with DPI scaling,
    or a fixed resolution; adjustable image quality
  - mouse capture for relative mouse movement; Plasma frames are passed via shared memory
  - touch, either direct or as a trackpad: long press or two-finger tap for right click,
    two-finger scroll, zoom
  - mouse and touchpad, physical keyboard with German QWERTZ
  - shared clipboard
- **Audio** (optional, ADR-047): PulseAudio → private FIFO → Android AudioTrack (low latency,
  media volume, headphones and Bluetooth through Android, mute); optional microphone only with
  Android's permission
- **Applications** (ADR-047): install, remove and start Dolphin, Konsole, Kate, Firefox, Chromium,
  LibreOffice, GIMP, Krita and FileZilla from the official Arch Linux ARM repositories, with
  progress and logs; start any graphical program found in `.desktop` files (the desktop starts
  if needed). No VS Code / Code - OSS (no aarch64 package)
- **Local only**: no TCP port, only a Unix socket with a random password per start.
- **Not available**: Discover (PackageKit/Flatpak), hardware acceleration through `/dev/dri`.

### Performance profiles

Settings → Leistung (performance) offers three presets (ADR-041). **Balanced** is the default.

| Profile | Desktop resolution | Frame rate | KDE animations | Scrollback |
|---|---|---|---|---|
| Battery Saver | up to 1280×800 | 15 fps | off | 1,000 lines |
| Balanced | up to 1920×1200 | 30 fps | off | 5,000 lines |
| Performance | screen resolution | 60 fps | on | 20,000 lines |

Each value can still be changed on its own. The overview shows only values Android actually
provides: device RAM, guest memory (PSS), storage, guest CPU time (as a share of one core) and
battery level. Device-wide CPU load and per-app battery use are not available to apps and are
not shown. How much each profile saves on the tablet has not been measured yet (O-57).

### Terminal shortcuts

| Shortcut | Action |
|---|---|
| Ctrl+Shift+T / Ctrl+Shift+W | New tab / close tab |
| Ctrl+Tab / Ctrl+Shift+Tab | Next / previous tab |
| Ctrl+Shift+C | Copy selection |
| Ctrl+Shift+V, Shift+Insert | Paste |
| Ctrl+Shift+D / Ctrl+Shift+E | Split side by side / stacked (toggle) |
| Ctrl+Shift+O | Focus the other pane |
| Ctrl+Plus / Ctrl+Minus / Ctrl+0 | Larger / smaller / default font |

Shortcuts are matched by the character of the active keyboard layout, so on QWERTZ the real
plus/minus keys work. Every other combination (Ctrl+C, Ctrl+D, Ctrl+R, Alt+B, Ctrl+arrows …)
reaches the program in the guest. Pressing Enter in a finished session closes the tab.

## Limitations

PRoot is **not** a virtual machine. What follows from that:

- No systemd: there is no PID 1 and no services via `systemctl`.
- No Docker, Podman or Flatpak: there are no namespaces or cgroups.
- No kernel modules.
- No `sudo`: setuid is ignored; use a root session instead.
- No `strace`: PRoot already holds ptrace.
- All Linux users run under the same Android UID.
- Android may kill background processes when more than 32 child processes run (phantom process
  limit, O-01).

The app does not pretend otherwise; `PackageCompatibility` lists the limits per package.

## Documentation

| Document | Contents |
|---|---|
| [docs/USER-GUIDE.md](docs/USER-GUIDE.md) | Installing the APK, Arch Linux ARM setup, terminal, KDE applications desktop, backups, limitations, troubleshooting |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Local development, build, reproducible builds, release process and signing |
| [CHANGELOG.md](CHANGELOG.md) | Changes per version |
| [docs/releases/0.1.0-alpha.1.md](docs/releases/0.1.0-alpha.1.md) | Alpha release notes, installation, checksum, confirmed and unconfirmed features, known issues (German) |
| [docs/HARDWARE-TESTPLAN.md](docs/HARDWARE-TESTPLAN.md) | Test plan for the tablet without ADB (German) |
| [docs/DESKTOP-ANALYSE.md](docs/DESKTOP-ANALYSE.md) | What the desktop session runs, why GUI programs did not start from the terminal, desktop diagnosis (German) |
| [docs/AUDIT-ALPHA.md](docs/AUDIT-ALPHA.md) | Final technical audit per area (German) |
| [ARCHITECTURE.md](ARCHITECTURE.md) | Components, process model, graphics/input path, directory layout |
| [TESTING.md](TESTING.md) | What was tested where, bugs found, tests that need the real tablet (German) |
| [ROADMAP.md](ROADMAP.md) | Phases with acceptance criteria ("gates") |
| [docs/FEASIBILITY.md](docs/FEASIBILITY.md) | Research: sandbox, SELinux, W^X, ptrace, processes, Android 16, ARM64, rootfs – with sources |
| [docs/RISKS.md](docs/RISKS.md) | Technical risks, mitigations and alternatives |
| [docs/DECISIONS.md](docs/DECISIONS.md) | Architecture decision records (ADRs) |
| [docs/OPEN-ISSUES.md](docs/OPEN-ISSUES.md) | Open problems and questions |
| [docs/TESTLOG.md](docs/TESTLOG.md) | Tests actually run, with results |
| [tools/probe/README.md](tools/probe/README.md) | Feasibility probe for the target device |
| [tools/runtime-e2e/README.md](tools/runtime-e2e/README.md) | End-to-end test of the runtime on a Linux host |
| [SECURITY.md](SECURITY.md) | Security model, audit findings, remaining risks, how to report a vulnerability |
| [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) | Every third-party component in the APK, with its license and compatibility |
| [third_party/README.md](third_party/README.md) | PRoot, talloc, Termux terminal, Nerd Font: origin, licenses, local patches |

## Repository layout

```
.
├── app/                    Android UI (Compose, Material 3, MVVM), DI container
├── core/common/            Dispatchers, logging, helpers
├── runtime/api/            Linux runtime interfaces (LaunchSpec, ProcessRunner, LinuxRuntime)
├── runtime/process/        Process management (ProcessBuilder, timeouts, supervisor)
├── runtime/proot/          PRoot integration (command line, bindings, availability)
├── runtime/prootnative/    NDK/CMake build of PRoot + loader from third_party/
├── runtime/linux/          Guest environment: first-run setup, users, packages, self-test
├── runtime/nativeprobe/    NDK build of libaetherprobe.so + runtime prototype
├── engine/terminal-emulator/  Termux terminal emulator + PTY (termux.c), built from third_party/
├── engine/terminal-view/   Termux TerminalView (rendering, input, selection), built from third_party/
├── engine/terminal/        Aether glue: guest sessions, shortcuts, settings
├── engine/desktop/         Desktop engine (VNC client, resolution/scaling)
├── rootfs/                 Rootfs: download, signature check, extraction, configuration, AUR
├── storage/                Storage management (paths, free space)
├── instance/               Instance metadata and configuration (atomic persistence)
├── backup/                 Backup format: write, verify, restore, swap
├── compat/                 Device compatibility (collect facts, rate them)
├── build-logic/            Gradle convention plugins
├── gradle/libs.versions.toml  central versions
├── third_party/            PRoot (GPL-2.0+), talloc (LGPL-3.0+), Termux terminal (GPLv3/Apache-2.0), Nerd Font (OFL)
├── tools/probe/            aether-probe (C): measures Android limits on the device
├── tools/runtime-e2e/      Host end-to-end test (real Arch rootfs, qemu-user)
├── tools/release/          CI/release scripts: SDK packages, checksums, signing, APK comparison
├── .github/workflows/      CI (android.yml) and draft releases for tags (release.yml)
└── docs/                   Feasibility, risks, decisions, open issues, tests
```

Modules and dependencies in detail: [ARCHITECTURE.md](ARCHITECTURE.md#8-modulstruktur-phase-1).

## Building

Requirements: JDK 21 and an Android SDK with `platforms;android-37.2`, `build-tools;36.0.0`,
`ndk;30.0.16248370` and `cmake;4.1.2` (`tools/release/install-sdk-packages.sh` installs them).
Point to the SDK with `sdk.dir` in `local.properties` or with `ANDROID_HOME`. Details, the
release process and the reproducibility check are in [CONTRIBUTING.md](CONTRIBUTING.md).

```sh
./gradlew assembleDebug          # APK: app/build/outputs/apk/debug/
./gradlew assembleRelease        # unsigned, reproducible release APK
./gradlew test                   # all unit tests (JVM)
./gradlew lint                   # Android Lint (including dependent modules)
./gradlew assembleDebugAndroidTest   # build device tests
./gradlew connectedDebugAndroidTest  # run device tests on a connected ARM64 device
make -C tools/probe test-host        # probe on the host
tools/runtime-e2e/run-host-e2e.sh /path/to/workdir [--devtools] [--terminal]  # real runtime (~6 GB, slow)
```

## Privacy and security

**Permissions** (ADR-026): `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`,
`FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`.

**Network**: the app only goes online when you act (installation) or when programs in the guest do
(pacman, git …). It contains no analytics, ad or crash-reporting libraries. Servers inside the
guest are reachable only via `127.0.0.1` by default; the desktop has no network port at all.

**Security**: PRoot is **not** a sandbox. Linux programs have the same rights as the app. The
threat model, protections, audit findings and remaining risks are in [SECURITY.md](SECURITY.md).
Please report vulnerabilities privately through GitHub ("Report a vulnerability").

## License

GNU General Public License v3.0 or later – see [LICENSE](LICENSE).

Bundled third-party components:

- PRoot (GPL-2.0-or-later)
- talloc (LGPL-3.0-or-later)
- Termux terminal-emulator/-view (GPL-3.0-only, parts Apache-2.0)
- JetBrains Mono Nerd Font (OFL-1.1)
- AndroidX, Compose, Kotlin and Apache Commons (Apache-2.0)
- Bouncy Castle (MIT)

Because of the GPL-3.0-only parts, the app as a whole is distributed under GPL-3.0. The full list
is in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md); origin and patches are in
[third_party/README.md](third_party/README.md); see also ADR-001.
