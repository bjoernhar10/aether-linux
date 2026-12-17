# Sicherheit von Aether Linux

Dieses Dokument beschreibt das Sicherheitsmodell von Aether Linux, die umgesetzten
Schutzmaßnahmen, die Ergebnisse der Sicherheitsüberprüfung vom Dezember 2026 und – ausdrücklich –
die **verbleibenden Risiken**. Entscheidungsgrundlage: [ADR-040](docs/DECISIONS.md).

## Sicherheitslücken melden

Bitte melde Schwachstellen **nicht** in einem öffentlichen Issue, sondern vertraulich über
GitHub: Reiter **Security → „Report a vulnerability“** dieses Repositorys (GitHub Private
Vulnerability Reporting). Hilfreich sind betroffene Version/Commit, Gerät und Android-Version,
Schritte zur Reproduktion und die erwartete Auswirkung. Unterstützt wird jeweils der aktuelle
Stand des Standardzweigs; ältere Builds erhalten keine Korrekturen.

## Kurzfassung

- Aether Linux braucht **kein Root, kein ADB und kein Termux** und umgeht keine
  Android-Schutzmechanismen. Die App läuft als gewöhnliche App (`untrusted_app`) in ihrer
  eigenen Android-Sandbox.
- **PRoot ist keine Sicherheits-Sandbox.** Linux-Programme im Gast laufen mit der Android-UID
  der App und können alles, was die App kann: alle Instanzen, Sicherungen und App-Dateien lesen
  und ändern und das Netzwerk nutzen. Führe nur Linux-Software aus, der du auch eine
  Android-App mit denselben Rechten anvertrauen würdest.
- Keine Telemetrie, keine Werbung, keine Cloud-Dienste, keine fest eingebauten Zugangsdaten.
  Netzwerkzugriffe gibt es nur auf Nutzeraktion (RootFS-Download) und durch Programme im Gast
  (pacman, git …).
- Keine offenen Netzwerkdienste: Der Desktop (VNC) hat **keinen TCP-Port**; Server im Gast
  werden standardmäßig an `127.0.0.1`/`::1` gebunden.

## Bedrohungsmodell

| Akteur / Eingabe | Vertrauen | Schutzziel |
|---|---|---|
| Nutzerin/Nutzer des Geräts | vertrauenswürdig | – |
| Android, Kernel, SELinux-Richtlinie | vertrauenswürdig (Basis) | wird nicht umgangen |
| Andere Apps auf dem Gerät | **nicht** vertrauenswürdig | dürfen weder App-Daten noch Desktop/VNC erreichen |
| Geräte im selben Netz (WLAN) | **nicht** vertrauenswürdig | dürfen keinen Dienst der App oder des Gasts erreichen (Standard) |
| Download-Spiegelserver, Netzwerkpfad | **nicht** vertrauenswürdig | RootFS wird kryptografisch geprüft, bevor es entpackt wird |
| Importierte Sicherungsdateien | **nicht** vertrauenswürdig | dürfen nicht außerhalb des Ziels schreiben, keine Speicherflutung, keinen Autostart ungefragt aktivieren |
| AUR-Pakete | **nicht** vertrauenswürdig | werden nicht vor der Prüfung durch den Nutzer ausgeführt |
| Linux-Programme im Gast | so vertrauenswürdig wie ihre Quelle | **keine** Isolation gegenüber der App (siehe Risiko R-01) |

Außerhalb des Modells: ein kompromittiertes Android/Fire OS, Angreifer mit physischem Zugriff auf
ein entsperrtes Gerät, Root-Apps oder per ADB angeschlossene Rechner.

## Maßnahmen nach Bereich

### Android-App-Sandbox und Berechtigungen
- Berechtigungen: nur `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`. Keine Speicher-, Standort-, Kamera-
  oder Mikrofonberechtigung; Dateiaustausch nur über das Storage Access Framework (vom Nutzer
  gewählte Datei). Die App zeigt die tatsächlich angeforderten Berechtigungen unter
  *Einstellungen → Über Aether Linux*.
- Einzige exportierte Komponente: die Launcher-Activity. Der Foreground Service ist
  `exported="false"`; es gibt keine Content Provider, Broadcast Receiver oder Deep Links.
- `allowBackup="false"` sowie Ausschluss aller Domänen in `data_extraction_rules.xml` und
  `backup_rules.xml`: keine Cloud-Sicherung und keine Gerät-zu-Gerät-Übertragung der App-Daten.
- Alle Daten liegen im internen App-Speicher (`filesDir`, `cacheDir`), nicht im gemeinsamen
  Speicher. Kein `usesCleartextTraffic`; Klartext-HTTP ist mit targetSdk 36 gesperrt.

### SELinux-Kompatibilität
- Ausführbare Programme werden **nur** aus `nativeLibraryDir` gestartet (`lib*.so`, mit
  `useLegacyPackaging` entpackt). Android verbietet `execve()` aus App-Daten seit targetSdk 29
  (W^X); Gast-Programme werden vom PRoot-Loader per `mmap` geladen, nicht per `execve`.
- Hardlinks (`link()` ist für Apps verboten) werden über `--link2symlink` nachgebildet bzw. beim
  Entpacken als Kopie angelegt. `/sys/fs/selinux` wird im Gast durch ein leeres Verzeichnis
  verdeckt, damit Programme keine SELinux-Kontexte zu setzen versuchen.
- Für Apps gesperrte `/proc`-Dateien (z. B. `/proc/stat`) werden nicht umgangen. Nur wenn sie
  unlesbar sind, bindet die App eine als *Ersatzdatei* gekennzeichnete Datei ein.
- setuid/setgid/sticky-Bits werden beim Entpacken entfernt; `sudo`/setuid wirken im Gast nicht.

### PRoot-Konfiguration
- Jeder Gast-Prozess startet über `env -i` mit minimaler, fester Umgebung. Die Android-Umgebung
  wird nicht vererbt (`inheritEnvironment = false`). Variablennamen werden geprüft
  (`[A-Za-z_][A-Za-z0-9_]*`), damit `env` keinen Namen als Option oder Programm deutet.
- Gebunden werden nur `/dev`, `/proc`, `/sys` (was die App selbst lesen darf), ein
  `/dev/shm`-Verzeichnis der Instanz, `/dev/fd`/`std*` und Sitzungsverzeichnisse (Desktop).
  **Kein** gemeinsamer Speicher (`/sdcard`) und keine anderen App-Verzeichnisse.
- `--kill-on-exit`: Endet PRoot, beendet der Kernel alle Gast-Prozesse (`PTRACE_O_EXITKILL`).
- `--loopback-bind` (eigener Patch 0002, [third_party/README.md](third_party/README.md)): jedes
  `bind()` auf IPv4/IPv6 wird auf `127.0.0.1`/`::1` gezwungen. Das gilt seit ADR-040 für **alle**
  Prozesse (Terminal, Autostart, Einrichtung, Desktop). Pro Instanz lässt sich unter
  *Konfiguration → „Server im lokalen Netz erreichbar machen“* eine LAN-Freigabe einschalten, mit
  deutlichem Warnhinweis; die Desktop-Sitzung bleibt auch dann Loopback-only.

### Native Programme
- `libproot.so`, `libproot-loader.so`, `libaetherprobe.so` und `libtermux.so` werden aus dem
  Quelltext in diesem Repository mit dem NDK gebaut (keine vorkompilierten Binärdateien).
- Härtung: PIE, `-z noexecstack`, 16-KB-Seiten, NDK-Standard `-fstack-protector-strong` und
  `_FORTIFY_SOURCE=2`. `libtermux.so` lief bisher wie upstream ohne Stack-Schutz; das ist
  behoben (S-11). Der Loader ist freestanding/statisch und hat technisch bedingt keinen
  Stack-Schutz (er läuft vor jeder libc).

### Dateisystemzugriffe, Symlinks und Path Traversal
- Die Dateiverwaltung (`GuestFileSystem`) löst Gastpfade wie der Gast auf: Symlinks gelten
  relativ zum RootFS (chroot-Semantik), `..` endet an der RootFS-Wurzel. Schreibende Operationen
  folgen keinem Symlink am Ende (`NOFOLLOW_LINKS`), überschreiben nichts und schreiben über eine
  Teildatei mit atomarem Umbenennen. Dateinamen werden geprüft (kein `/`, keine Steuerzeichen,
  max. 255 Byte).

### RootFS-Downloads
- Nur HTTPS, auch nach Weiterleitungen (eigene Weiterleitungsbehandlung). TLS-Prüfung durch die
  Plattform, keine eigenen TrustManager.
- OpenPGP-Signatur (`.sig`) gegen **einen gepinnten Schlüssel** (Arch Linux ARM Build System,
  Fingerprint `68B3 537F 39A3 13B3 E574 D067 7719 3F15 2BDB E6A6`), geprüft **vor** dem
  Entpacken. Abgelehnt werden: fremde Schlüssel, widerrufene Schlüssel, andere Signaturtypen als
  Binärdokument, MD5/SHA-1/RIPEMD-160, mehrere Signaturen.
- Größengrenzen (S-08): RootFS höchstens 4 GiB, Signaturdatei höchstens 64 KiB.

### Archivextraktion
- Kein Eintrag landet außerhalb des Ziels: Normalisierung, `..` wird abgelehnt, kein Schreiben
  durch zuvor angelegte Symlinks (jedes Elternverzeichnis wird ohne Symlink-Folgen geprüft),
  Dateien werden mit `CREATE_NEW` + `NOFOLLOW_LINKS` angelegt (S-09). Relative Symlinks, die
  das RootFS verlassen, werden verworfen; Hardlinks nur auf vorhandene reguläre Dateien im
  RootFS. Gerätedateien/FIFOs werden übersprungen.
- Abgelehnte Einträge brechen die Installation ab. Entpackt wird in ein Staging-Verzeichnis;
  erst danach folgen das atomare Verschieben und der Abschlussmarker.

### Sicherungen und Importe
- Gleiche Pfadregeln wie bei der Installation, dazu: Ziel muss neu sein, keine doppelten
  Einträge, nur Dateien/Verzeichnisse/Symlinks, Metadaten höchstens `MAX_METADATA_BYTES`.
- Das Manifest ist eine **Obergrenze** (S-02): Mehr Einträge oder Daten als angegeben brechen
  sofort ab. Vorher war nur die Gesamt-Prüfsumme am Ende maßgeblich, und ein manipuliertes Archiv
  konnte den Speicher trotz Platzprüfung füllen.
- Externe Sicherungen (Import und Wiederherstellung aus einer Datei) übernehmen **kein**
  Autostart-Skript und **keine** LAN-Freigabe (S-03). Ein ungültiger Standardbenutzer wird
  verworfen. Die Meldung nach dem Import nennt, was nicht übernommen wurde.
- SHA-256 erkennt Beschädigung, **nicht** Manipulation (siehe R-05).

### Linux-Prozessmanagement
- Signale gehen nur an Prozesse, die über `/proc` als Teil der Instanz erkannt wurden (PRoot mit
  `--rootfs=` der Instanz und deren Nachfahren). Schutz vor PID-Wiederverwendung über die
  Startzeit. Android lässt ohnehin nur Signale an Prozesse derselben UID zu.
- Prozessstarts sind während Sicherung, Wiederherstellung und Löschen gesperrt.

### Command Injection
- Gast-Befehle werden als argv-Liste übergeben, nicht über eine Host-Shell. Wo Skripte erzeugt
  werden, stammen alle eingesetzten Werte aus geprüften Mustern: Benutzername
  `[a-z_][a-z0-9_-]{0,31}`, Paketname `[a-z0-9@_+][a-z0-9@._+-]{0,99}`, Hostname, Locale,
  Zeitzone, DNS-Adressen (IP-Parser), Login-Shell aus fester Liste.
- AUR (S-04, S-05): `aether-aur-build fetch` liest die `.SRCINFO` des AUR-Repositorys, statt
  `makepkg --printsrcinfo` auszuführen. Das hätte den noch ungeprüften PKGBUILD bereits
  ausgeführt. Abhängigkeitsnamen aus dem AUR werden gegen das Paketnamen-Muster geprüft und nach
  `--` an pacman übergeben (vorher Options-Injektion als Gast-root möglich).
- Das Autostart-Skript ist absichtlich beliebiger Code des Nutzers. Es läuft nur im Gast und wird
  aus fremden Sicherungen nicht übernommen.

### Netzwerkports und VNC
- **Xvnc**: `-rfbport -1` (kein TCP-Port), Unix-Socket `vnc.sock` mit Modus `0600` im privaten
  Display-Verzeichnis (`0700`), `-nolisten tcp -nolisten local` (auch kein abstrakter
  X11-Socket), `-SecurityTypes VncAuth` mit **zufälligem Passwort pro Sitzung**
  (`SecureRandom`). Die Passwortdatei (`0600`) wird beim Stoppen gelöscht; das Passwort liegt
  nur im Speicher der App. Die App verbindet sich über `LocalSocket` (Dateisystem-Namespace).
- **X11** zusätzlich mit `xauth`-Cookie (`mcookie`); **PulseAudio** nur über Unix-Socket mit
  Cookie, kein TCP-Modul; **D-Bus** als Sitzungsbus über Unix-Socket.
- Gast-Server: standardmäßig Loopback (siehe PRoot). Ports < 1024 werden auf höhere umgelegt
  (`-p`), weil Apps sie nicht binden dürfen.

### Passwörter und Zugangsdaten
- Keine fest eingebauten Zugangsdaten, API-Schlüssel oder Tokens im Code oder in Ressourcen.
- Gast-Benutzer werden ohne Passwort angelegt (gesperrtes Konto, `useradd`-Standard). Unter
  PRoot gibt es keine echte Rechtetrennung, ein Passwort würde nichts schützen.
- Das VNC-Passwort wird nie protokolliert oder angezeigt.

### Protokolle
- Keine sensiblen Daten in Logs (S-07): Die Termux-Terminal-Engine protokollierte unbekannte
  Escape-Sequenzen samt Inhalt (z. B. OSC-52-Zwischenablage, DCS-Strings) ins Android-Log. Jetzt
  gelangt nur noch der feste Meldungstext ohne Terminaldaten dorthin (`TerminalLog`), bei
  Ausnahmen nur der Typ. Info-, Debug- und Verbose-Meldungen werden verworfen.
- Gast-Ausgaben (Installation, Desktop) werden nur in der App angezeigt und lokal gespeichert
  (Einrichtungsprotokoll, auf 200 Zeilen gekürzt), nie übertragen.

### Diagnosebericht (0.1.0-alpha.1)
- Absturzberichte (höchstens 5) und Fehler aus Hintergrundaufgaben (`errors.log`, höchstens
  64 KB) werden nur lokal im App-Speicher (`files/diagnostics`) abgelegt.
- Der Bericht entsteht nur auf Nutzeraktion und wird über den Android-Dateidialog gespeichert,
  nie gesendet. Enthalten: App-/Geräte-/Android-Daten, Kompatibilitätsprüfung, Installations- und
  Desktop-Protokolle, Absturzberichte, eigenes `logcat` (Android zeigt Apps nur ihre eigenen
  Einträge). Nicht enthalten: Instanz-Konfiguration (Umgebungsvariablen, Autostart-Skript),
  Gast-Dateien, Seriennummern, Konten. Werte hinter `password=`, `token:` u. Ä. werden geschwärzt
  (`DiagnosticsReport.redact`). Linux-Benutzernamen und Instanznamen sind enthalten.

### Telemetrie und Cloud
- Keine Analyse-, Crash-Reporting- oder Werbe-SDKs (ADR-007); siehe
  [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) für die vollständige Liste.
- Einzige feste Fremd-Endpunkte: die Arch-Linux-ARM-Spiegelserver (RootFS) und – **nur** wenn
  Android keinen DNS-Server meldet – die Fallback-Resolver Quad9 (`9.9.9.9`) und Cloudflare
  (`1.1.1.1`) in `/etc/resolv.conf` (ADR-020). Eigene DNS-Server lassen sich pro Instanz
  festlegen. Programme im Gast (pacman, git, AUR) kontaktieren ihre üblichen Server.

### Drittanbieter-Abhängigkeiten
- 116 Laufzeit-Bibliotheken (`releaseRuntimeClasspath`) plus Quellcode in `third_party/`; alle
  mit Lizenz in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md). Versionen zentral in
  `gradle/libs.versions.toml` (Stand 2026-12-16). BouncyCastle und Commons Compress verarbeiten
  nicht vertrauenswürdige Daten (Signaturen, Archive) und sollten bei Sicherheitsupdates zeitnah
  aktualisiert werden.

### Build, Signatur und Geheimnisse (ADR-042)
- Im Repository liegen **keine** privaten Schlüssel, Keystores, Passwörter oder Tokens.
  `.gitignore` schließt `*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `*.pem`, `*.key`,
  `keystore.properties`, `signing/` und `.env*` aus. Geprüft am 2026-12-17: Arbeitsbaum und
  gesamte Git-Historie enthalten keine solchen Dateien und keine Schlüssel-/Token-Muster
  (TESTING.md, Abschnitt Veröffentlichung).
- Die Release-Signatur ist optional und läuft nur in GitHub Actions mit den Secrets
  `AETHER_KEYSTORE_BASE64`, `AETHER_KEYSTORE_PASSWORD`, `AETHER_KEY_ALIAS`,
  `AETHER_KEY_PASSWORD`. Der Keystore wird nur für den Signierschritt in `$RUNNER_TEMP`
  geschrieben (Modus 0600) und danach gelöscht; Passwörter gehen über Umgebungsvariablen an
  `apksigner`, nie über die Kommandozeile oder ins Log. Secrets stehen nur diesem einen Schritt
  zur Verfügung, nicht den Build- und Testschritten.
- Workflows haben standardmäßig nur Leserechte (`contents: read`); nur der Job, der den
  Release-**Entwurf** anlegt, darf schreiben. Es wird nichts automatisch veröffentlicht.
  Pull Requests aus Forks erhalten keine Secrets (GitHub-Standard für `pull_request`).
- Lieferkette: Actions sind auf Commit-SHAs festgelegt, `gradle/actions/wrapper-validation`
  prüft `gradle-wrapper.jar`, die Gradle-Distribution ist per SHA-256 festgelegt (O-17),
  Release-Builds laufen ohne Gradle-Cache. Die APK ist reproduzierbar, sodass Dritte eine
  Veröffentlichung aus dem Tag nachbauen und vergleichen können.
- Jede Veröffentlichung enthält `SHA256SUMS`. Die Prüfsumme schützt vor beschädigten Downloads;
  gegen Manipulation schützt die APK-Signatur (Android akzeptiert Updates nur mit demselben
  Schlüssel).

## Sicherheitsüberprüfung Dezember 2026 – Befunde

| Nr. | Bereich | Befund | Schwere | Status |
|---|---|---|---|---|
| S-01 | Netzwerk | Server, die im Terminal oder Autostart gestartet wurden (z. B. `python -m http.server`), lauschten auf `0.0.0.0` und waren aus dem WLAN erreichbar. Nur der Desktop war auf Loopback beschränkt | hoch | behoben: Loopback für alle, LAN nur per Opt-in |
| S-02 | Backup-Import | Manifestangaben (Einträge/Bytes) wurden erst am Ende geprüft – ein präpariertes Archiv konnte trotz Platzprüfung den Speicher füllen | mittel | behoben |
| S-03 | Backup-Import | Fremde Sicherung brachte Autostart-Skript (läuft beim Starten der Instanz), LAN-Freigabe und ungeprüften Standardbenutzer mit | mittel | behoben |
| S-04 | AUR | `makepkg --printsrcinfo` führte den PKGBUILD vor der Prüfung durch den Nutzer aus | mittel | behoben |
| S-05 | AUR / Command Injection | Abhängigkeitsnamen aus fremder `.SRCINFO` gingen ungeprüft als Argumente an `pacman` (Options-Injektion als Gast-root) | mittel | behoben |
| S-06 | PRoot | Variablennamen für `env -i` wurden im Kommandoaufbau nicht geprüft (Instanzkonfiguration prüfte bereits; zweite Verteidigungslinie) | niedrig | behoben |
| S-07 | Logs | Terminal-Inhalte (OSC/DCS/Sixel-Daten) im Android-Log | mittel | behoben |
| S-08 | Download | Download- und Signaturgröße unbegrenzt (Speicherflutung durch bösartigen Spiegel) | niedrig | behoben |
| S-09 | Extraktion | Reguläre Dateien wurden mit Standardoptionen geöffnet (Schutz bestand über vorheriges Löschen; jetzt zusätzlich `CREATE_NEW`/`NOFOLLOW_LINKS`) | niedrig | behoben |
| S-10 | Lizenzen | Lizenztexte der Fremdkomponenten lagen der APK nicht bei (GPL/LGPL/Apache/OFL verlangen das) | Compliance | behoben: `assets/licenses`, Liste in „Über“ |
| S-11 | Native | `libtermux.so` ohne Stack-Schutz | niedrig | behoben |

Ohne Befund geprüft: Manifest und Berechtigungen, Backup-Regeln, exportierte Komponenten,
VNC-/X11-/Audio-Sockets, Passwortgenerierung, HTTPS-Erzwingung, Signaturprüfung, Pfad- und
Symlink-Regeln von Extraktion, Sicherung und Dateiverwaltung, Eingabeprüfung (Benutzer, Pakete,
Hostname, DNS, Locale, Zeitzone), Prozess-Signale, Speicherorte, fest eingebaute Zugangsdaten
(keine gefunden), Telemetrie (keine).

## Verbleibende Risiken

| Nr. | Risiko | Einordnung / Empfehlung |
|---|---|---|
| R-01 | **PRoot ist keine Sandbox.** PRoot übersetzt Pfade per `ptrace`; Gast-Prozesse haben die App-UID und dieselben SELinux-Rechte. Ein bösartiges Programm kann die Pfadübersetzung umgehen (z. B. über Wettläufe zwischen Prüfung und Systemaufruf in Mehrthread-Programmen oder nicht abgefangene Systemaufrufe) und dann alle App-Daten lesen und ändern: andere Instanzen, Sicherungen, VNC-Passwortdatei, Einstellungen | Grundsätzlich, nicht behebbar ohne Kernel-Isolation (Namespaces/VM), die Android Apps nicht gibt. Nur vertrauenswürdige Software ausführen; sensible Arbeit in getrennten Instanzen hilft **nicht** gegen bösartigen Code |
| R-02 | Keine Rechtetrennung im Gast: „root“ und alle Benutzer sind dieselbe Android-UID; Dateirechte im Gast sind Darstellung | Benutzerkonten im Gast sind Komfort, keine Sicherheitsgrenze |
| R-03 | Loopback ist geräteweit: Andere Android-Apps mit `INTERNET` können Gast-Server auf `127.0.0.1` erreichen (z. B. Jupyter, Webserver ohne Passwort). VNC/X11/Audio sind nicht betroffen (Unix-Sockets) | Dienste im Gast mit eigener Authentifizierung betreiben oder auf Unix-Sockets legen |
| R-04 | Mit `--loopback-bind` scheitern Programme, die **ausgehende** Sockets ausdrücklich an `0.0.0.0` binden (selten, z. B. `dig`). LAN-Freigabe der Instanz behebt das, öffnet aber Server ins WLAN | Bewusste Abwägung zugunsten „keine offenen Dienste“ |
| R-05 | Sicherungen sind **nicht verschlüsselt und nicht signiert**. SHA-256 erkennt Beschädigung, aber wer die Datei ändern kann, kann auch die Prüfsumme neu berechnen. Eine importierte Sicherung ist ein vollständiges Linux-System – also beliebiger Code (z. B. in `.bashrc`) | Nur eigene oder vertrauenswürdige Sicherungen importieren; Sicherungen enthalten private Daten (SSH-Schlüssel, Verlauf) im Klartext – Ablageort entsprechend wählen |
| R-06 | Kein Schutz vor **Rollback** auf ein älteres, korrekt signiertes RootFS (die Signatur sagt nichts über Aktualität); Ablaufdatum des Schlüssels wird nicht ausgewertet | Nach der Installation aktualisiert `pacman -Syu` (Teil der Einrichtung); pacman prüft Paket-Signaturen mit dem Arch-Linux-ARM-Keyring |
| R-07 | Vertrauen in Arch Linux ARM und AUR: Pakete sind so sicher wie ihre Herkunft; AUR-Pakete sind ungeprüfte Fremdskripte | PKGBUILD vor dem Bauen lesen (die App weist darauf hin) |
| R-08 | VNC-Authentifizierung nutzt protokollbedingt DES mit 8-Zeichen-Passwort. Erreichbar ist der Socket aber nur für Prozesse mit der App-UID (Modus `0600`, privates Verzeichnis) – die ohnehin alles können (R-01) | Akzeptiert; kein Netzwerkpfad |
| R-09 | Die Terminal-Engine (Java) verarbeitet Ausgaben von Gast-Programmen im App-Prozess. Speicherfehler sind in Java nicht zu erwarten, Hänger durch extreme Sequenzen (z. B. Sixel) sind möglich | Nur Verfügbarkeit betroffen |
| R-10 | Wettläufe (TOCTOU) zwischen Dateiverwaltung/Entpacken und gleichzeitig laufenden Gast-Prozessen | Kein Rechtegewinn, da der Gast dieselbe UID hat (R-01) |
| R-11 | Fallback-DNS (Quad9/Cloudflare), wenn Android keinen DNS meldet | Eigene DNS-Server in der Instanzkonfiguration eintragen |
| R-12 | Auf dem Zielgerät (Fire OS / Android 16) sind SELinux-Verhalten, `--loopback-bind` und die Härtung **nicht** geprüft; geprüft wurde auf einem Linux-Host mit PRoot + qemu-user (TESTLOG T-40) | Gerätetest offen (O-16, O-54) |
| R-13 | Daten im Ruhezustand schützt nur die Android-Dateiverschlüsselung (FBE); die App verschlüsselt nicht zusätzlich | Gerätesperre verwenden |

## Hinweise für Nutzer

1. Installiere nur Software aus Quellen, denen du vertraust – PRoot schützt die App nicht vor ihr.
2. Lass „Server im lokalen Netz erreichbar machen“ aus, außer du brauchst es bewusst und nur in
   vertrauenswürdigen Netzen.
3. Behandle Sicherungsdateien wie private Schlüssel: sie enthalten dein komplettes Linux-System.
4. Prüfe AUR-PKGBUILDs vor dem Bauen.
