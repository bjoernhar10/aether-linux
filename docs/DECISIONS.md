# Architekturentscheidungen (ADR-Log)

Format: Kontext → Entscheidung → Konsequenzen. Status: *angenommen*, *vorläufig* (bis Gerätemessung), *ersetzt*.

## ADR-001 – Lizenz GPL-3.0-or-later
**Status:** angenommen · Das Repository enthielt bereits eine GPLv3-`LICENSE`.
Geplante Fremdkomponenten sind kompatibel: PRoot (GPL-2.0-or-later), talloc (LGPL-3.0),
Termux:X11-Servercode (GPL-3.0), Termux terminal-view/terminal-emulator (Apache-2.0, mit
GPLv3 kompatibel). Proprietäre SDKs sind ausgeschlossen.

## ADR-002 – targetSdk 36, Binaries als `lib*.so` in der APK
**Status:** vorläufig (Gate G1)
**Kontext:** targetSdk ≥ 29 verbietet `execve()` aus dem Datenverzeichnis; `mmap(PROT_EXEC)`
und `execve()` aus `nativeLibraryDir` bleiben erlaubt.
**Entscheidung:** targetSdk 36 (Android 16), minSdk 29. PRoot, Loader und Hilfsprogramme
werden als `lib*.so` in `jniLibs/arm64-v8a` ausgeliefert und nach `nativeLibraryDir` extrahiert.
**Konsequenzen:** Modernes Plattformverhalten, store-fähig. Abhängigkeit von R-01.
Notfall-Variante targetSdk 28 (A-4) bleibt dokumentiert, wird aber nicht gebaut.

## ADR-003 – PRoot als erstes Backend hinter `RuntimeBackend`-Interface
**Status:** angenommen
**Entscheidung:** PRoot (Termux-Fork, wegen Android-Anpassungen: `--link2symlink`,
`--sysvipc`, Loader-Handling) wird selbst mit dem NDK gebaut – **ohne** Laufzeitabhängigkeit
von Termux. Der Zugriff erfolgt nur über ein Interface, damit ein QEMU- oder
Namespace-Backend nachgerüstet werden kann.

## ADR-004 – Offizielles Arch-Linux-ARM-aarch64-Tarball, signaturgeprüft
**Status:** angenommen
**Entscheidung:** Quelle ist `ArchLinuxARM-aarch64-latest.tar.gz` von archlinuxarm.org.
Prüfung über GPG-Signatur gegen einen in der App gepinnten Schlüssel (nicht nur MD5).
Download nur auf ausdrückliche Nutzeraktion. Keine eigenen vorgefertigten Images im ersten Schritt.

## ADR-005 – Desktop: verschachteltes `kwin_wayland` in App-eigenem X11-Server, llvmpipe zuerst
**Status:** vorläufig (Gate G5)
**Kontext:** Plasma ≥ 6.8 ist Wayland-only; kein DRM/KMS, kein `/dev/dri`, kein logind;
Mali-GPU ohne freien Treiberzugang.
**Entscheidung:** Ein X11-Server in der App rendert in eine Android-`Surface`; darin läuft
`kwin_wayland --x11-display` als Fenster; Plasma und Apps sind Wayland-Clients, X11-Apps
laufen über Xwayland. Rendering zunächst mit Mesa llvmpipe.
**Alternativen:** KWin `--virtual` + KRdp/VNC; eigener Wayland-Host (langfristig).

## ADR-006 – Hintergrundbetrieb über Foreground Service `specialUse`
**Status:** angenommen
`dataSync`/`mediaProcessing` haben seit Android 15 Zeitlimits. `specialUse` mit Begründung
(„Ausführung einer vom Nutzer gestarteten Linux-Sitzung“) passt. Kein Autostart beim Booten.

## ADR-007 – Keine Telemetrie, keine Netzwerkzugriffe ohne Nutzeraktion
**Status:** angenommen
Keine Analytics-, Crash-Reporting- oder Werbe-SDKs. Diagnosedaten (Probe, Logs) werden nur
lokal angezeigt und können vom Nutzer aktiv geteilt werden.

## ADR-008 – Projektinitialisierung „Docs + Probe zuerst“, Gradle-Projekt in Phase 1
**Status:** angenommen
**Kontext:** In der Phase-0-Umgebung sind Android SDK/NDK nicht verfügbar (Download-Hosts
nicht erreichbar); ein ungetestetes Gradle-Gerüst einzuchecken wäre unseriös.
**Entscheidung:** Phase 0 liefert Dokumentation und das nativ testbare Prüfprogramm.
Das Android-Projekt wird in Phase 1 mit CI (GitHub Actions, dort SDK/NDK verfügbar) angelegt,
sodass es ab dem ersten Commit gebaut und geprüft wird.

## ADR-009 – Nur arm64-v8a
**Status:** angenommen
Zielhardware ist AArch64-only; Arch ARM `aarch64`. Keine x86- oder armeabi-v7a-Builds.

## ADR-010 – Kein systemd als Init; eigener Sitzungsstarter
**Status:** angenommen
systemd kann unter PRoot nicht als PID 1 laufen. Aether startet `dbus-daemon --session`,
PipeWire/WirePlumber und die Desktop-Sitzung direkt.
