# Aether Linux – User Guide

This guide covers installing the app, setting up Arch Linux ARM, the terminal, the KDE
applications desktop, backups, known limitations and troubleshooting.

> **Status:** Aether Linux has been tested on a Linux host with qemu-user (see
> [TESTING.md](../TESTING.md)). It has **not yet been tested on a real Android device**, including
> the reference device (Amazon Alexa Tablet 12 Pro, Android 16). Whether Android on your device
> allows PRoot is checked by the setup wizard (step 5, "PRoot-Kompatibilität").

The app interface is currently German only (O-19). Labels are quoted in German below, with an
English translation where it helps.

## 1. Install the APK

Requirements:

- Android 10 (API 29) or newer
- a 64-bit ARM CPU (`arm64-v8a`); 32-bit and x86 devices are not supported
- free storage for the rootfs and packages: the wizard computes the requirement per profile
  from the package databases and shows it before downloading anything

Steps:

1. Download the APK and `SHA256SUMS` from the project's GitHub Releases page. Use the signed
   APK (`aether-linux-vX.Y.Z-arm64-v8a.apk`). The file ending in `-unsigned.apk` is for
   reproducibility checks and cannot be installed.
2. Check the checksum before installing:
   ```sh
   sha256sum -c SHA256SUMS --ignore-missing
   ```
   On Android without a shell, compare the SHA-256 shown by a file manager or checksum app with
   the value in `SHA256SUMS`.
3. Open the APK on the device. Android asks you to allow installs from this source once
   ("Install unknown apps"); allow it for the app you opened the file with, install, then switch
   the permission off again if you like.
4. Start Aether Linux. On Android 13+ the app asks for permission to show notifications: this
   is needed for the notification that keeps terminals and the desktop running in the
   background.

Updates: install a newer APK over the old one. Android only accepts it if it is signed with the
same key. Your Linux instances stay in place.

Uninstalling the app **deletes all instances and backups stored inside the app**. Export the
backups you want to keep first (section 6).

## 2. Set up Arch Linux ARM

The setup wizard starts on first launch. It needs no terminal commands. Its 15 steps:

| Step | What happens |
|---|---|
| 1 "Willkommen" | Overview |
| 2–6 | Checks: device (memory, page size, child-process limit, battery optimisation), Android version, CPU architecture, whether PRoot can run, free storage |
| 7 "Installationsprofil" | Choose **Minimal**, **Entwickler** (developer: base-devel, git, Python, Node.js, GCC, Rust, OpenSSH …) or **KDE-Desktop** (KDE applications, see section 4). The storage needed is computed from the package databases |
| 8 "Linux-Benutzer" | Name of your normal Linux user (root is always available) |
| 9–10 | Download of the official Arch Linux ARM rootfs over HTTPS (resumable, with mirror fallback) and OpenPGP signature check |
| 11 | Safe extraction (no paths outside the instance, no device files) |
| 12–13 | pacman keyring, `pacman -Syu`, profile packages |
| 14 | Self-test of the new environment (architecture, pacman, DNS, HTTPS, processes, persistence, users) |
| 15 | Done |

The download is about 800 MB; on the host test the whole minimal install took about 4.5 minutes
with a fast connection. Keep the device on power and the app in the foreground for the first
install.

The wizard saves its progress. If the download or a later step fails you can retry, resume or
reset the install (resetting asks for confirmation first).

If step 5 reports that PRoot cannot run, Android on your device blocks one of the mechanisms
Aether Linux needs (W^X exceptions for the app's library directory or `ptrace`). There is no
safe workaround; please report the device and Android version in an issue together with the
self-test output.

## 3. Use the terminal

Open the **Terminal** section. A Bash session starts as your Linux user; root sessions are
available from the session menu. Under PRoot there is no `sudo` (setuid is ignored), so use a
root session for `pacman`.

Common tasks:

```sh
pacman -Syu                  # update the system (root session)
pacman -S htop neovim        # install packages (root session)
aether-aur-build fetch yay   # AUR helper without sudo, see `aether-aur-build --help`
```

Keyboard shortcuts:

| Shortcut | Action |
|---|---|
| Ctrl+Shift+T / Ctrl+Shift+W | New tab / close tab |
| Ctrl+Tab / Ctrl+Shift+Tab | Next / previous tab |
| Ctrl+Shift+C | Copy selection |
| Ctrl+Shift+V, Shift+Insert | Paste |
| Ctrl+Shift+D / Ctrl+Shift+E | Split side by side / stacked |
| Ctrl+Shift+O | Focus the other pane |
| Ctrl+Plus / Ctrl+Minus / Ctrl+0 | Larger / smaller / default font |

Every other combination (Ctrl+C, Ctrl+D, Ctrl+R, Alt+B …) goes to the program. With a mouse:
the wheel scrolls, right click opens the context menu, middle click pastes, and programs such as
tmux, htop or Neovim receive mouse events. On a touch screen, pinch changes the font size.

"Einstellungen" (settings) → Terminal sets the font (bundled JetBrains Mono Nerd Font or your own TTF/OTF), the
scrollback length and the login shell (bash, zsh or fish).

Sessions keep running when you switch sections or move the app to the background; a
notification shows that Aether Linux is active. **Dateien** (files) lets you browse the guest file system
and import or export files through the Android file picker.

## 4. Install the KDE Plasma desktop

What you get, shown through the app's built-in viewer:

- **KDE Plasma 6** (default): the real KWin window manager and Plasma shell with panel,
  application launcher, task manager, system tray, widgets and KRunner (Alt+Space), plus
  Dolphin, Konsole, Kate and System Settings, in **Breeze Dark**. Plasma runs on a virtual screen
  and KWin is rendered by the CPU (llvmpipe), because Android gives apps no GPU device (ADR-043).
  OpenGL applications can use the GPU through VirGL (see "Graphics" below, ADR-044).
  It has been tested on a Linux host, **not yet on an Android device**.
- **Openbox (simple session, not Plasma)**: the same KDE applications with the Openbox window
  manager and a tint2 taskbar on TigerVNC. Choose it in the desktop settings ("Sitzung") if
  Plasma does not work on your device.

What you do **not** get: Discover and Flatpak (use pacman), GPU acceleration of the compositor
(KWin) and Vulkan.

**Graphics** (*Settings → Desktop → Grafik*), applies at the next session start:

- **Automatisch** (default): software rendering until the graphics self-test (*Desktop tab →
  Grafik-Selbsttest*) has shown that VirGL renders correctly on the GPU and is faster than the CPU.
- **Hardwarebeschleunigung (VirGL)**: OpenGL programs of the session send their commands to a
  VirGL server inside the app, which runs them with Android's GPU driver. If the server does not
  start, the session uses software rendering.
- **Software-Rendering (llvmpipe)**: CPU only; choose this if programs show graphics errors.

Programs started from the app's terminal tabs always use software rendering. VirGL is an
experimental proof of concept and has **not been tested on a device yet**.

Installation:

1. Either choose the **KDE Plasma Desktop** profile in the wizard, or later open **Desktop** →
   "Desktop installieren". The package installation (about 750 MB download) is shown in a terminal.
2. Tap "KDE Plasma 6 starten". On the first start the session compiles two small helper programs
   (a few seconds to a minute) and sets Breeze Dark; then the viewer opens.

The desktop is not reachable from the network: the viewer connects only through a Unix socket
inside the app (mode 0600), with a new random password for every start.

## 5. Use the desktop

- **Mouse and keyboard**: work as on a PC; the German QWERTZ layout is supported.
- **Touch**: choose direct touch or trackpad mode. Long press or two-finger tap = right click,
  two fingers = scroll, pinch = zoom.
- **Toolbar** (top): full screen, keyboard (on-screen keyboard, special-keys bar, key
  combinations such as Alt+Tab or Ctrl+Alt+Del that Android would otherwise intercept), input mode
  (direct touch or trackpad, mouse capture), resolution, zoom, graphics mode, audio, restart and
  stop. In full screen, "Ausblenden" hides it; the small arrow at the top brings it back.
- **Mouse capture**: the pointer stays inside the desktop and moves relatively, as on a PC.
  Ctrl+Alt releases it.
- **Resolution**: follows the app window, with DPI scaling, also after rotating the tablet or in
  split screen (both sessions). You can also pick a fixed resolution, and lower the image quality
  (75 % or 50 % render scale) to save performance. The upper limit and frame rate
  depend on the performance profile ("Einstellungen" → "Leistung"): Battery Saver (1280×800, 15 fps),
  Balanced (default, 1920×1200, 30 fps), Performance (screen resolution, 60 fps). The actual
  savings on a device have not been measured yet.
- **Clipboard** is shared in both directions (text). Android lets the app read its clipboard only
  while the app is in the foreground, so copy in Android first, then switch to Aether Linux.
- **Audio**: switch on "Audio-Brücke" in the desktop settings and restart the desktop. Linux
  programs play through PulseAudio into the app, which plays it as Android media: the volume keys
  and the media volume apply, and Android routes it to the speaker, headphones or Bluetooth (Bluetooth
  adds its own delay). The speaker button in the toolbar mutes Linux audio; unplugging headphones or
  disconnecting Bluetooth mutes it too. Latency on a device has not been measured yet.
- **Microphone** (optional): with audio on, switch on "Mikrofon an Linux weitergeben". Android asks
  for the microphone permission; without it nothing is recorded. Linux programs see the source
  "Android-Mikrofon". Android records only while Aether Linux is in the foreground and shows its
  microphone indicator.
- **Applications**: on the desktop page, "Anwendungen" lists Dolphin, Konsole, Kate, Firefox,
  Chromium, LibreOffice, GIMP, Krita and FileZilla from the official Arch Linux ARM repositories.
  "Installieren" runs `pacman -Syu` for the package (this also updates the rest of the system) and
  shows progress and the pacman log; errors stay visible, and the log is saved in the app. "Entfernen"
  asks first, then runs `pacman -Rns` (your settings in the home folder stay). Dolphin, Konsole and
  Kate belong to the desktop and cannot be removed here. "Starten" opens an installed program in the
  desktop session and starts the desktop first if needed; "Weitere installierte Anwendungen" lists
  every other graphical program found in `.desktop` files. While the desktop runs, the "Anwendungen"
  menu in the toolbar starts programs and shows the last start log.
  Visual Studio Code and Code - OSS are not offered: Arch Linux ARM has no aarch64 package for them,
  and Aether does not install third-party binaries.
- **Stopping**: "Desktop beenden" first asks Plasma to log out, then ends all desktop processes
  after a few seconds. Save your work before stopping.
- **Programs from a terminal tab** (for example `dolphin &`) open in the running desktop.

## 6. Backups and restore

Backups are `.aether-backup.tar.gz` files with a SHA-256 checksum. Open **Linux-Instanzen**,
choose an instance, then "Sicherungen":

- "Sicherung erstellen" – running processes of the instance are stopped first, then the
  rootfs and configuration are archived with file modes, symlinks and timestamps.
- "Sicherung prüfen" – verifies the checksum and archive structure.
- "Sicherung exportieren" – saves the file anywhere through the Android file picker (SD card,
  cloud app, USB drive). **Do this for every backup you want to keep**, because uninstalling the
  app deletes its internal storage.
- "Wiederherstellen" – replaces the instance's rootfs only after the archive has been verified.
  If anything fails, the old state stays.
- "Sicherung importieren" / "Instanz importieren" – adds an exported backup as a new instance.

Imported archives are treated as untrusted: paths outside the instance, device files, duplicate
entries and more data than the backup's manifest declares are rejected. The autostart script and
the LAN setting of an imported backup are not taken over. Still, only import backups from sources you trust (see
[SECURITY.md](../SECURITY.md)).

## 7. Known limitations

PRoot translates system calls; it is not a virtual machine and not a security sandbox.

- No systemd and no init system: services run only if you start them (for example from the
  instance's autostart script).
- No Docker, Podman, Flatpak or Snap (no namespaces or cgroups), no kernel modules.
- No `sudo`/setuid; use a root session. No `strace` or `gdb` attach (PRoot already uses ptrace).
- All Linux users run with the app's Android user ID; there is no real separation between them.
- Linux programs have the same rights as the app: they can read and change all instances and
  backups. Only run software you would trust as an Android app.
- Android may kill processes when more than 32 child processes of **all apps together** run
  (phantom process killer). 32 is Android's default; the app cannot read the value your device
  uses. Android does not block a start: the program starts and is killed shortly after. A Plasma
  session has about 14 processes with "Schlanke Sitzung" on (about 30 without); terminals and the
  programs you open add to this. On Android 14 and later you can switch the limit off in the
  developer options ("Disable child process restrictions"). If Plasma parts or new windows
  disappear, try this, close programs, or use the Openbox session.
- Memory and swap values shown by `free`, `top` or Fastfetch inside Linux are those of the **whole
  device** (all apps), because PRoot shows the real `/proc`. A full swap (zram) is normal on
  Android. The memory used by Aether Linux itself is on the overview ("Linux-Instanz", "Aether-App").
- The slim Plasma session switches off accessibility (screen reader), power management, tray
  proxies for old X11 programs and the Polkit agent. Turn "Schlanke Sitzung" off in the desktop
  settings if you need one of them.
- Ports below 1024 cannot be bound; guest servers listen on `127.0.0.1` by default.
- The compositor is software-rendered; GPU use for OpenGL programs (VirGL) is untested on devices,
  and every frame is copied back from the GPU. 3D programs and video may be slow.
- Only Arch Linux ARM can be installed for now.
- Chromium's sandbox needs kernel features PRoot cannot provide. Aether does not start Chromium
  with the sandbox switched off, so Chromium may not start; the reason is in the start log. Use
  Firefox.
- GTK programs (FileZilla, GIMP, Firefox …) load images through glycin, whose own sandbox (bwrap)
  cannot work under PRoot; glycin detects this and loads images without its sandbox, as designed by
  upstream.
- Installing an application updates the whole system (`pacman -Syu`), because Arch does not support
  partial upgrades. This can take long and needs free storage.
- Not tested on a device yet (see the status note at the top).

## 8. Troubleshooting

| Problem | What to try |
|---|---|
| The wizard stops at "PRoot-Kompatibilität" | Android blocks a required mechanism on this device. There is no workaround; please open an issue with device, Android version and the check details |
| Download fails or is slow | Check the connection and retry; the download resumes and switches mirrors automatically |
| "Signatur ungültig" (invalid signature) | The download was damaged or the Arch Linux ARM key changed. Retry once; if it persists, do not continue and open an issue |
| Not enough storage | Free space on the device; the wizard shows the requirement per profile |
| `pacman` reports a locked database | Another pacman is still running or crashed. Stop the instance, start it again; if needed remove `/var/lib/pacman/db.lck` in a root session |
| Name resolution fails in the guest | Set custom DNS servers in the instance configuration |
| A program opened in the desktop closes again at once, or the desktop ends with "Signal 9" | Probably Android's phantom process killer (see Known limitations). The overview lists "Prozesse der App" and "Erkannte Beendigungen". Close programs or terminals, keep "Schlanke Sitzung" on, use the Battery Saver profile, or on Android 14+ switch off "Disable child process restrictions" in the developer options |
| Processes disappear, terminal ends with "killed" | Probably the phantom process limit or battery optimisation. Allow unrestricted battery use for the app, run fewer processes in parallel; on some devices the developer option "Disable child process restrictions" helps |
| Desktop stays black or does not start | Check "Desktop-Pakete installiert" in the Desktop section and reinstall if needed; try the Battery Saver profile for a lower resolution |
| `konsole`/`dolphin`/`kate` typed in a terminal tab does not open a window | Start the desktop first, then open a **new** terminal tab (it picks up `DISPLAY` and the session's D-Bus); in an already open tab run `. /etc/profile.d/aether-desktop.sh`. The window appears in the desktop viewer |
| Keyboard shortcut does not reach the program | Some combinations (e.g. Meta/Alt+Tab) are taken by Android or the device UI before the app sees them |

The self-test (Linux-Instanzen → instance → "Selbsttest") checks the most important functions and
its result can be shared as text for a bug report.

For bug reports, export a **diagnostics report**: "Einstellungen" → "Diagnosebericht" →
"Diagnosebericht exportieren …". It saves a text file (via the Android file picker) with the app
and Android version, the compatibility check, setup and desktop logs, crash reports and the app's
own Android log. While the desktop is running, the report also contains a desktop diagnosis
with a launch test of xterm, Konsole, Dolphin, Kate and `qtdiag6` (their windows open and close
briefly; this takes up to a few minutes). Instance configuration (environment variables, autostart script) is not included,
and values after `password=` or `token:` are redacted. Read it before sharing. No ADB is needed;
if the app crashed, open it again and export the report – the crash is stored. Aether Linux collects no data on its own;
nothing is sent anywhere unless you share it yourself.
