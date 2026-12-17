# Changelog

All notable changes to Aether Linux are listed here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versions follow
[Semantic Versioning](https://semver.org/). Before a release, the *Unreleased* entries move into a
section `## [X.Y.Z] – YYYY-MM-DD`; the release workflow uses that section as release notes.

No version has been released yet. The app has been tested on a Linux host with qemu-user only,
not on an Android device.

## [Unreleased]

### Added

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

### Fixed

- Four crash causes found in the full review: malformed VNC server data, a failing desktop
  start, uncaught errors in background jobs, and the foreground service start (TESTING.md F-1
  to F-4).
- Security review: guest servers bind to loopback by default, safer backup imports, no terminal
  data in Android logs (SECURITY.md).
