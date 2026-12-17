# Runtime-Ende-zu-Ende-Test (Host)

`run-host-e2e.sh` prüft die **echte** Runtime-Kette ohne Android-Gerät:

1. baut `libproot.so` und `libproot-loader.so` aus `third_party/` für den Host,
2. lädt `ArchLinuxARM-aarch64-latest.tar.gz` und `.sig` über HTTPS von einem
   offiziellen Spiegel (`RootfsInstaller`, Fortsetzung per Range),
3. prüft die OpenPGP-Signatur gegen den fest hinterlegten Build-Schlüssel
   `68B3 537F 39A3 13B3 E574 D067 7719 3F15 2BDB E6A6`,
4. entpackt sicher (`RootfsExtractor`), konfiguriert pacman/DNS/Spiegel,
5. führt die Ersteinrichtung (`ArchBootstrap`: Keyring, `pacman -Syu`,
   Benutzer `aether`) und den `RuntimeSelfTest` aus,
6. startet einen neuen PRoot-Prozess und prüft die Persistenz,
7. optional (`--devtools`): installiert git, python, nodejs, gcc, rust,
   openssh, make und kompiliert/startet Testprogramme als `aether`,
8. optional (`--terminal`): Terminal-E2E (`engine/terminal`, `GuestPtyEndToEndTest`):
   `termux.c` wird für den Host gebaut und öffnet ein echtes PTY, darin PRoot; der
   Termux-Emulator wertet die Ausgabe aus. Geprüft: Farben (256/True Color), UTF-8 und
   breite Zeichen, Resize, htop, tmux, Neovim, zsh, fish (fehlende Pakete werden mit
   pacman installiert). Bericht: `<arbeitsverzeichnis>/e2e/terminal-report.md`.
9. optional (`--desktop`): Desktop-E2E (`engine/desktop`, `DesktopEndToEndTest`):
   installiert fehlende Desktop- und Audio-Pakete, startet die echte `DesktopSession`
   (TigerVNC über Unix-Socket, PRoot `--loopback-bind`) und prüft mit dem RFB-Client der App
   Sicherheit (Socket-Rechte, Passwort, kein TCP), Bild, Größenänderung, deutsche Tastatur,
   Zwischenablage in beide Richtungen, Audio-Brücke und dass der Stopp alle Prozesse beendet.
   Bericht und Screenshots: `<arbeitsverzeichnis>/e2e/desktop-report.md`, `desktop-*.png`.
10. optional (`--instance`): Instanz-E2E (`runtime/linux`, `InstanceBackupEndToEndTest`):
   erkennt Distribution und Architektur, findet und beendet Gastprozesse (inkl. per
   `setsid` abgelöstem Daemon), sichert die echte Instanz, prüft das Archiv, stellt es in
   eine Kopie wieder her, vergleicht beide Bäume vollständig und startet Befehle in der
   Kopie. Braucht freien Platz für Archiv und Kopie (ca. das Doppelte der Instanz); beides
   wird danach gelöscht. Bericht: `<arbeitsverzeichnis>/e2e/instance-report.md`.

Ergebnis: `<arbeitsverzeichnis>/e2e/report.md`. Ein erneuter Lauf verwendet
die vorhandene Installation weiter (Persistenztest über Läufe hinweg).

## Grenzen

Auf x86_64 laufen die Gastprogramme über `qemu-aarch64-static`. Der Test
beweist damit die Korrektheit von Installer, Signaturprüfung, Extraktion,
pacman-Konfiguration, PRoot-Pfadübersetzung und Selbsttest – **nicht** das
Verhalten unter Android 16 (SELinux, seccomp, W^X, Phantom-Prozess-Limit).
Dafür ist ein Test auf dem Zielgerät nötig (siehe `docs/OPEN-ISSUES.md`).

Hinter einem TLS-abfangenden Proxy: `AETHER_E2E_CABUNDLE=/pfad/ca.crt` wird nur
im Test über `/etc/ssl/certs/ca-certificates.crt` des Gastes gebunden. Die Datei
muss **alle** CAs enthalten, die der Gast braucht (z. B. dessen
`/etc/ca-certificates/extracted/tls-ca-bundle.pem` plus die Proxy-CA), sonst
scheitern nicht abgefangene Hosts bzw. abgefangene Hosts.
`AETHER_E2E_DNSHOST` wählt den DNS-Prüfnamen, falls der Host-Resolver
`archlinuxarm.org` nicht auflöst.
