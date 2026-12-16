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
| O-12 | Wie verhält sich pacman ≥ 7 (Sandbox/Landlock, Download-User) unter PRoot-Fake-Root – reicht `DisableSandbox`? | Test | 3 |
| O-13 | Arch-Linux-ARM-Signaturschlüssel: verlässliche Bezugsquelle und Rotation? | Recherche | 3 |
| O-14 | Amazon-Gerätespezifikationsseite ließ sich in Phase 0 nur über Suchmaschinen-Auszüge lesen (dynamische Seite); RAM-Varianten (12/16 GB?) noch zu bestätigen | Erneuter Abruf / Gerät | 1 |
| O-15 | PRoot-Termux-Fork konnte in Phase 0 nicht gebaut werden (Build fremden Codes in der Umgebung nicht freigegeben); Build-Fähigkeit mit NDK ist ungeprüft | Phase-2-CI | 2 |
| O-16 | Kein Test auf echtem Gerät oder Emulator: Die Build-Umgebung hat keine Hardware-Virtualisierung (kein `/dev/kvm`), ARM64-Images laufen dort nicht. `NativeProbeInstrumentedTest` und die UI sind nur kompiliert, nicht ausgeführt | Tablet / CI mit Gerät | 1 (Gate G1) |
| O-17 | Gradle-Wrapper ohne `distributionSha256Sum`: Die Prüfsumme ließ sich in der Umgebung nicht aus offizieller Quelle laden (Host gesperrt). Die CI prüft den Wrapper-JAR über `gradle/actions` | Prüfsumme von gradle.org eintragen | 1 |
| O-18 | Status der Kindprozess-Beschränkung ist über öffentliche APIs nicht auslesbar; die App zeigt nur einen Hinweis. Später ggf. indirekte Erkennung (Prozess wird unerwartet mit SIGKILL beendet) | Phase 4 | 4 |
| O-19 | UI nur in Deutsch; Englisch als Standardsprache + Übersetzungen fehlen | Phase 7 | 7 |
| O-20 | ~~CI-Workflow noch nie auf GitHub gelaufen~~ – **erledigt**: erster Lauf auf `eaf3598` (push + pull_request) erfolgreich, siehe TESTLOG T-18 | – | 1 |
