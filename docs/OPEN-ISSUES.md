# Offene Probleme und Fragen

| ID | Frage / Problem | Klärung durch | Phase |
|---|---|---|---|
| O-01 | Bietet das Alexa Tablet 12 Pro in den Entwickleroptionen „Beschränkungen für untergeordnete Prozesse deaktivieren“? Falls nein: Ist ein optionaler, gerätelokaler Weg (Wireless Debugging aus der App heraus) mit dem Ziel „kein ADB“ vereinbar? | Gerätetest, Projektentscheidung | 1 |
| O-02 | Tatsächliche Seitengröße des Geräts (4 KB oder 16 KB)? | `aether-probe` (`page_size`) | 1 |
| O-03 | Welche Syscalls blockiert der App-seccomp-Filter auf Android 16 tatsächlich (SIGSYS vs. ENOSYS)? | `aether-probe` (`syscall_*`) | 1 |
| O-04 | Sind Hardlinks im Datenverzeichnis wirklich verweigert (Erwartung) und wie reagiert `link()` (EACCES/EPERM)? | `aether-probe` (`fs_hardlink`) | 1 |
| O-05 | Läuft `kwin_wayland --x11-display` mit llvmpipe performant genug in einem App-X11-Server? Alternativ KWin `--virtual` + KRdp? | Prototyp | 5 |
| O-06 | Welche Tastenkürzel fängt Android 16 / Amazon-UI vor der App ab (Meta, Alt+Tab, Meta+Leertaste)? Gibt es eine für Drittanbieter-Apps zulässige API, sie zu erhalten? | Gerätetest, Doku-Recherche | 5 |
| O-07 | virglrenderer mit Android-GLES auf Mali-G720: Stabilität und GL-Version? | Prototyp | 6 |
| O-08 | Vertriebsweg: Sind Google-Play-/Amazon-Appstore-Richtlinien (Codeausführung, `specialUse`-FGS) erfüllbar, oder ausschließlich GitHub/F-Droid? | Richtlinienprüfung | 7 |
| O-09 | Paketname / App-ID final festlegen (Platzhalter `org.aetherlinux`) – Domain verfügbar? | Projektentscheidung | 1 |
| O-10 | ~~UI-Technik~~ **entschieden:** Jetpack Compose + Material 3. Terminal- und Desktop-Ansicht werden später per `AndroidView` (View/SurfaceView) eingebettet. | – | erledigt |
| O-11 | Wie viele Prozesse umfasst eine minimale Plasma-Sitzung unter PRoot real, und wie weit lässt sie sich verschlanken? | Messung | 5 |
| O-12 | ~~pacman ≥ 7 unter PRoot~~ – **geklärt (Host/qemu):** pacman 7.1.0 läuft mit `DisableSandboxFilesystem`, `DisableSandboxSyscalls`, ohne `CheckSpace` und ohne `DownloadUser` (ADR-020, TESTLOG T-24). Auf dem Gerät zu bestätigen | Gerätetest | 2 |
| O-13 | Arch-Linux-ARM-Signaturschlüssel: **geklärt** – `68B3537F…2BDBE6A6` signiert den Tarball und steht als `archlinuxarm-trusted` im Paket `archlinuxarm-keyring` (ADR-018). **Offen:** Rotation – ein neuer Schlüssel erfordert ein App-Update; die App meldet dann „Signatur ungültig“ statt still zu akzeptieren | App-Update-Prozess | 7 |
| O-14 | Amazon-Gerätespezifikationsseite ließ sich in Phase 0 nur über Suchmaschinen-Auszüge lesen (dynamische Seite); RAM-Varianten (12/16 GB?) noch zu bestätigen | Erneuter Abruf / Gerät | 1 |
| O-15 | ~~PRoot-Build mit NDK ungeprüft~~ – **erledigt:** PRoot + talloc bauen mit NDK r30 (arm64, 16 KB) und auf dem Host (TESTLOG T-20) | – | erledigt |
| O-16 | Kein Test auf echtem Gerät oder Emulator: Die Build-Umgebung hat keine Hardware-Virtualisierung (kein `/dev/kvm`), ARM64-Images laufen dort nicht. `NativeProbeInstrumentedTest` und die UI sind nur kompiliert, nicht ausgeführt | Tablet / CI mit Gerät | 1 (Gate G1) |
| O-17 | Gradle-Wrapper ohne `distributionSha256Sum`: Die Prüfsumme ließ sich in der Umgebung nicht aus offizieller Quelle laden (Host gesperrt). Die CI prüft den Wrapper-JAR über `gradle/actions` | Prüfsumme von gradle.org eintragen | 1 |
| O-18 | Status der Kindprozess-Beschränkung ist über öffentliche APIs nicht auslesbar; die App zeigt nur einen Hinweis. Später ggf. indirekte Erkennung (Prozess wird unerwartet mit SIGKILL beendet) | Phase 4 | 4 |
| O-19 | UI nur in Deutsch; Englisch als Standardsprache + Übersetzungen fehlen | Phase 7 | 7 |
| O-20 | ~~CI-Workflow noch nie auf GitHub gelaufen~~ – **erledigt**: erster Lauf auf `eaf3598` (push + pull_request) erfolgreich, siehe TESTLOG T-18 | – | 1 |
| O-21 | **Haupt-Blocker-Kandidat:** Ob Android 16 auf dem Tablet PRoot zulässt (ptrace auf eigene Kinder, `execve` von `libproot-loader.so` aus `nativeLibraryDir`, `mmap PROT_EXEC` der Gast-Binaries, seccomp-Filter der App), ist **nicht auf dem Gerät geprüft**. Hier wurde nur Host + qemu-user getestet; qemu-user kann ptrace nicht emulieren, daher lief das ARM64-`libproot.so` selbst nie. Falls blockiert: konkrete Fehlermeldung aus dem App-Protokoll/Selbsttest in TESTLOG eintragen | Gerätetest | 2 (Gate G2) |
| O-22 | Phantom-Prozess-Limit (32): Paketbauten (`makepkg`, `cargo`, `gcc -j`) erzeugen leicht mehr Prozesse; Android kann dann Prozesse mit SIGKILL beenden. Die App zeigt die Anzahl an, kann das Limit aber nicht aufheben | Gerätetest, ggf. Entwickleroption | 4 |
| O-23 | Release-Build mit R8: BouncyCastle/commons-compress werden verkleinert; Signaturprüfung und Entpacken sind im minifizierten APK **nicht** getestet (kein Gerät) | Gerätetest des Release-APKs | 2 |
| O-24 | Instanz-Speicher: 2,1 GB nach dem Entpacken; gemessen (Host) 2,6 GB nach `-Syu`, Entfernen der Kernel-Pakete und Installation der Entwicklerwerkzeuge inkl. pacman-Cache. Die App leert den Paket-Cache (`pacman -Scc`) noch nicht automatisch. Hardlinks werden kopiert (Android/SELinux) – das kostet Platz | Messung auf dem Gerät | 4 |
| O-25 | DNS-Ausweichserver (9.9.9.9/1.1.1.1), falls Android keine DNS-Server meldet: Datenschutz-Einstellung (abschaltbar/wählbar) fehlt noch; Private DNS (DoT) von Android wird im Gast nicht genutzt | Einstellungen | 4 |
| O-26 | ~~Terminal: kein Maus-Reporting, Textauswahl nur als „Bildschirm kopieren“~~ – **erledigt in Phase 3** (Termux-Engine, ADR-027): Maus-Reporting (X10/SGR), Rad, Rechtsklick-Menü, Mittelklick-Einfügen, Auswahl per Langdruck. Mit echter Maus auf dem Tablet noch nicht geprüft (O-30) | Gerätetest | 3 |
| O-27 | ~~Terminal: breite Zeichen belegen eine Zelle~~ – **erledigt in Phase 3**: `WcWidth` der Termux-Engine, Host-E2E prüft „日本“ = 4 Spalten (TESTLOG T-30) | – | erledigt |
| O-28 | `gdb`/`strace` im Gast: ptrace ist durch PRoot belegt; `strace` geht gar nicht, `gdb` nur eingeschränkt | dokumentiert (ADR-023) | – |
| O-29 | AUR: keine rekursive Auflösung von AUR-Abhängigkeiten, keine App-Oberfläche dafür (nur `aether-aur-build` im Terminal) | Phase 4 | 4 |
| O-30 | Terminal auf dem Gerät ungeprüft (kein Gerät/Emulator, O-16): deutsches QWERTZ mit der Tastatur-Hülle des Tablets (Belegung, AltGr, Tottasten), Eingabelatenz, dass die Bildschirmtastatur bei angeschlossener Tastatur wirklich ausbleibt (Amazon-Fire-OS-Eigenheiten), Maus/Touchpad. Host-E2E (T-30) prüft PTY, Emulator, Tastenkodierung und Gast-Programme, nicht die Android-Eingabekette | Gerätetest | 3 (Gate G3T) |
| O-31 | Meta-/Windows-Taste und System-Kürzel (Alt+Tab, Meta+…) fängt Android vor der App ab (vgl. O-06); im Terminal deshalb keine Kürzel auf Meta. Ob Fire OS zusätzlich Strg+Umschalt+… belegt, ist offen | Gerätetest | 3 |
| O-32 | Sitzungen leben im App-Prozess: Beendet Android den Prozess trotz Foreground Service (Speicherdruck, Phantom-Limit O-22), sind Sitzungen weg – es gibt kein Wiederverbinden. Für dauerhafte Sitzungen `tmux` im Gast benutzen (läuft aber ebenfalls nur so lange wie PRoot) | Phase 4 | 4 |
| O-33 | Host-E2E unter qemu-user: tmux zeigt als Fensternamen `qemu-aarch64-static` (Prozessname des Emulators im Host-Test). Auf dem Gerät läuft kein qemu, erwartet wird der Shell-Name – zu bestätigen | Gerätetest | 3 |
