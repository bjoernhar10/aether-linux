# Changelog

All notable changes to Aether Linux are listed here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versions follow
[Semantic Versioning](https://semver.org/). Before a release, the *Unreleased* entries move into a
section `## [X.Y.Z] – YYYY-MM-DD`; the release workflow uses that section as release notes.

No version has been published yet. The app has been tested on a Linux host with qemu-user only,
not on an Android device.

## [Unreleased]

## [0.2.0-alpha.1] – 2026-12-18

Test build: audio and application management. Tested on a Linux host under qemu-user only, **not
on an Android device**. Background: [ADR-047](docs/DECISIONS.md).

### Added

- **Audio bridge** rewritten for low latency: PulseAudio pipe sink → private FIFO → Android
  AudioTrack in low-latency mode; the buffer starts at 20 ms and grows only after underruns (max.
  200 ms); excess audio is dropped instead of queued. Plays as Android media: volume keys, speaker,
  wired headphones and Bluetooth through Android. Mute keeps programs running. Unplugging
  headphones or disconnecting Bluetooth mutes Linux audio.
- **Optional microphone**: Android microphone as the PulseAudio source "Android-Mikrofon", only
  after a separate setting and the Android microphone permission (asked when switched on).
- **Applications**: install and remove Dolphin, Konsole, Kate, Firefox, Chromium, LibreOffice,
  GIMP, Krita and FileZilla from the official Arch Linux ARM repositories, only on request, with
  progress, pacman log, error reason, saved log and a confirmation before removal. Availability for
  aarch64 is checked at runtime.
- **Start programs from the app**: all graphical programs from the guest's `.desktop` files can be
  started from the desktop page or the viewer toolbar; they run in the desktop session with its
  display, D-Bus, audio and graphics environment. If the desktop is not running, it starts first.

### Not included

- Visual Studio Code / Code - OSS: no aarch64 package in Arch Linux ARM; no third-party binaries.
- Chromium is not started with its sandbox disabled; it may not run under PRoot.

## [0.1.0-alpha.6] – 2026-12-18

Test build: performance and stability. Tested on a Linux host under qemu-user only, **not on an
Android device**. Background: [ADR-046](docs/DECISIONS.md).

### Added

- **Slim Plasma session** (default on): no accessibility bus, kaccess, PowerDevil, tray proxies or
  Polkit agent, and unused kded modules off. An idle Plasma session drops from 29 to 14 Linux
  processes (host measurement), well below Android's phantom process limit.
- **Desktop effects** setting (off / reduced / full) and **file indexing** switch (Baloo, off by
  default).
- Performance profiles now also set effects and render scale: Battery Saver (75 % render scale,
  no effects), Balanced (reduced effects), Performance (all effects).
- **Resource overview**: device RAM and swap (labelled as whole device), the app's own memory,
  Linux processes and memory by group (desktop, terminal/autostart, orphaned), processes of the
  app, kernel process limit, `oom_score_adj`, desktop backend, renderer, resolution, and detected
  terminations (desktop events and Android's exit reasons for the app). Also in the diagnostics
  report, with a process list.
- After the desktop ends, leftover desktop processes are stopped; terminals keep running.

### Changed

- A desktop that is not ready after 5 minutes now fails and is stopped instead of staying in
  "Starting" forever. A session killed by a signal is reported as such (signal 9: possibly Android).
- The viewer reconnects automatically at most 6 times in a row, then offers a button.
- The memory tile shows the Linux instance; device memory is labelled separately. The process limit
  is no longer described as "system-wide": it is Android's default for child processes of all apps.

## [0.1.0-alpha.5] – 2026-12-18

Test build: reworked desktop viewer. Tested on a Linux host under qemu-user only, **not on an
Android device**. Background: [ADR-045](docs/DECISIONS.md).

### Added

- **Viewer toolbar**: full screen, keyboard (on-screen keyboard, special-keys bar, Linux key
  combinations such as Super, Alt+Tab, Alt+F4, Ctrl+Alt+T, Ctrl+Alt+Del), input mode (direct or
  trackpad, mouse capture), resolution, zoom, graphics mode, audio, restart and stop. It can be
  hidden in full screen.
- **Special-keys bar**: sticky Ctrl/Alt/Super/Shift, Esc, Tab, arrows, Home/End/Page keys,
  Insert/Delete, F1–F12, Print.
- **Plasma session**: the resolution now follows the app window (rotation, split screen) without a
  restart, and the clipboard is shared in both directions (via Klipper).
- **Shared memory** between the Plasma bridge and the app: frames no longer pass through the socket.
- Manual resolution (1280×800 to 2560×1600) and image quality (100/75/50 % render scale) in the
  desktop settings.
- Mouse capture (Android pointer capture) for relative mouse movement; Ctrl+Alt releases it.
- Horizontal scrolling with two fingers; automatic reconnection after app switches.

### Changed

- Mouse movements are merged and delivered unbuffered for lower input latency.

## [0.1.0-alpha.4] – 2026-12-18

Test build: GPU acceleration for Linux applications (proof of concept). Tested on a Linux host
under qemu-user only, **not on an Android device**; whether it accelerates anything on the tablet
is unknown. Background: [ADR-044](docs/DECISIONS.md).

### Added

- **VirGL server** (`libaethervirgl.so`): virglrenderer 1.3.0 with its vtest server, built for
  Android against the system's OpenGL ES driver. Guest Mesa (`GALLIUM_DRIVER=virpipe`) sends its
  OpenGL commands over a private Unix socket; the server runs them on the GPU in its own process.
- **GPU device analysis** (`libaethergpuinfo.so`): SoC properties, GPU device nodes, vendor driver
  files, EGL, OpenGL ES (vendor, renderer, version, extensions, render test), Vulkan (devices,
  driver, extensions) and AHardwareBuffer. Included in the diagnostics report.
- **Graphics setting** (desktop settings): Automatic / Hardware acceleration (VirGL) / Software
  rendering (llvmpipe). If the VirGL server does not start, the session falls back to llvmpipe.
- **Graphics self-test** (desktop tab): renders a test image in the guest with VirGL and with
  llvmpipe, checks the pixels and measures the time. "Automatic" uses VirGL only after the
  self-test proved correct rendering on a hardware driver that is faster than llvmpipe. A
  renderer name alone never counts.

### Not included

- KWin compositing stays on llvmpipe (it needs a dma-buf importing EGL device); only OpenGL
  clients are accelerated. No Vulkan in the guest (Venus/Zink are not usable, see ADR-044).

## [0.1.0-alpha.3] – 2026-12-18

Test build: the real KDE Plasma 6 desktop. Tested on a Linux host under qemu-user only, **not on
an Android device**. Background: [ADR-043](docs/DECISIONS.md).

### Added

- **KDE Plasma 6 session** (new default): KWin 6.8 on a virtual Wayland output with Xwayland,
  `startplasma-wayland` without systemd, the Plasma shell with panel, application launcher, task
  manager, system tray, widgets and KRunner, plus Dolphin, Konsole, Kate and System Settings.
  Rendering is done in software (Mesa llvmpipe). KWin only offers this software path when
  `/dev/udmabuf` exists, which Android does not give apps; a small preload library
  (`libaether-udmabuf.so`, KWin and Xwayland only) emulates it with the memfd KWin allocates.
- `aether-plasma-bridge`: serves KWin's screen (`org.kde.KWin.ScreenShot2`) and forwards input
  (`org.kde.KWin.EIS.RemoteDesktop`, libei) as RFB on the same private Unix socket, so the app's
  existing viewer works unchanged. Both helpers ship as source and are compiled inside the guest.
- Session choice in the desktop settings: "KDE Plasma 6" or "Openbox (einfache Sitzung, kein
  Plasma)". The Openbox session is unchanged.
- First-start defaults for a tablet: Breeze Dark, single click, no screen locker, no splash screen,
  no power-saving actions, keyboard layout from the app.

### Changed

- The KDE desktop profile now installs `plasma-desktop`, `plasma-workspace`, `kwin`,
  `xorg-xwayland`, `plasma-integration`, `milou`, `krunner`, `libei` (plus `gcc` and `pkgconf` for
  the desktop install button). Download about 757 MB, about 3.7 GB installed (computed from the
  package databases).
- The Openbox session defaults to Breeze Dark as well.
- Stopping the desktop asks Plasma to log out first; the app waits up to 40 s.

### Known limitations

- Not tested on Android. No clipboard and no live resizing in the Plasma session (the size applies
  from the next start).
- About 30 processes: close to Android's phantom process limit of 32.
- KWin's Xwayland also listens on abstract Unix sockets (`@/tmp/.X11-unix/X0`), protected by the X
  cookie (see ADR-043).

## [0.1.0-alpha.2] – 2026-12-17

Test build after the first feedback from the reference tablet. Analysis:
[docs/DESKTOP-ANALYSE.md](docs/DESKTOP-ANALYSE.md).

### Fixed

- Graphical programs started from a terminal tab (`konsole`, `dolphin`, `kate`) failed: each tab
  is its own PRoot process tree without `DISPLAY`, X cookie or D-Bus address of the desktop
  session (Qt aborted, or "Authorization required"). The desktop session now publishes its
  environment to `~/.local/state/aether-desktop/env` (0600, removed when the session ends), and
  `/etc/profile.d/aether-desktop.sh` loads it in login shells opened afterwards.

### Added

- Desktop diagnosis in the diagnostics report (while the desktop runs): session environment,
  processes and count (phantom limit), X11 sockets, X server and D-Bus state, Qt platform
  plugins, missing shared libraries, session and Xvnc logs, and a launch test of xterm, Konsole,
  Dolphin, Kate and `qtdiag6` with their real output.

## [0.1.0-alpha.1] – 2026-12-17

First alpha for testing on the reference tablet. **Never run on an Android device yet**; every
device-dependent feature is unconfirmed. Details, known issues and checksums:
[docs/releases/0.1.0-alpha.1.md](docs/releases/0.1.0-alpha.1.md); test plan without ADB:
[docs/HARDWARE-TESTPLAN.md](docs/HARDWARE-TESTPLAN.md).

### Added

- Diagnostics report (Settings → Diagnosebericht): exports app and device data, compatibility
  check, setup and desktop logs, crash reports and the app's own log to a text file through the
  Android file picker, without ADB. Secrets after `password=`/`token:` are redacted; instance
  configuration is not included.
- Local crash reports (last 5) and a bounded log of background errors.
- Reproducible build: native libraries are free of absolute build paths, no encrypted
  dependency block in the APK, Gradle distribution pinned by SHA-256.
- GitHub Actions: CI on every push and pull request (unit tests, lint, debug and unsigned
  release APK for arm64-v8a, artifacts with `SHA256SUMS`); release workflow for `v*` tags with
  optional signing through GitHub Secrets and a draft release.
- Documentation: user guide (`docs/USER-GUIDE.md`), `CONTRIBUTING.md`, this changelog.
- Performance profiles Battery Saver, Balanced (default) and Performance for desktop resolution,
  frame rate, KDE animations and terminal scrollback (ADR-041).
- Setup wizard with 15 steps and the profiles Minimal, Developer and KDE desktop; storage
  requirement from the package databases (ADR-038, ADR-039).
- Interface with six sections (overview, terminal, desktop, Linux instances, files, settings),
  adaptive navigation and a file manager for the guest file system (ADR-036, ADR-037).
- Instance management: several instances, configuration, start/stop, backups with
  verification, export, import and restore (ADR-033 to ADR-035).
- Desktop: KDE applications (Dolphin, Konsole, Kate, System Settings) on Openbox with tint2,
  TigerVNC over a Unix socket, built-in VNC client, clipboard and optional audio (ADR-030,
  ADR-032). The Plasma shell and KWin do not run under PRoot.
- Terminal based on the Termux terminal engine: tabs, split panes, mouse, 256 colours and true
  colour, physical keyboard including German QWERTZ.
- Linux runtime: PRoot and talloc built from source with the NDK, official Arch Linux ARM rootfs
  with OpenPGP signature check, pacman setup, users, AUR helper without sudo.

### Removed

- Unused code: logger interface, an unused icon, legacy install entry point and other unused
  functions and fields.

### Fixed

- Four crash causes found in the full review: malformed VNC server data, a failing desktop
  start, uncaught errors in background jobs, and the foreground service start (TESTING.md F-1
  to F-4).
- Security review: guest servers bind to loopback by default, safer backup imports, no terminal
  data in Android logs (SECURITY.md).
