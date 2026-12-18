# Hardware-Testplan – Amazon Alexa Tablet 12 Pro (ohne ADB)

Für Version **0.1.0-alpha.1**. Ziel: nachweisen, was auf dem echten Gerät funktioniert. Alles
geht ohne ADB, ohne Root und ohne PC (ein PC hilft nur beim Prüfsummenvergleich).

**Grundregeln**

- Tests in der angegebenen Reihenfolge; jeder Block setzt den vorherigen voraus. Schlägt ein
  **Abbruchkriterium** fehl, die folgenden Blöcke überspringen.
- Nach **jedem** Fehlschlag: *Einstellungen → Diagnosebericht → Diagnosebericht exportieren …*,
  Datei z. B. unter *Download* speichern und notieren, welcher Test (Nummer) betroffen war.
  Stürzt die App ab, nach dem Neustart ebenso exportieren – der Absturz steht dann im Bericht.
- Ergebnis jeder Zeile: **OK**, **FEHLER** (mit kurzer Beschreibung) oder **n. a.**
- Zeiten mit der Stoppuhr des Tablets messen, Akkustand aus der Statusleiste ablesen.

**Ausstattung:** Tablet geladen (≥ 80 %) und am Netzteil für Block A–C, WLAN, Bluetooth- oder
USB-Tastatur mit deutschem Layout, Maus oder Touchpad, mindestens 10 GB freier Speicher.

Gerätedaten notieren: Modell, Fire-OS-/Android-Version (*Einstellungen → Geräteoptionen → Info*),
freier Speicher, Tastatur- und Mausmodell.

## A – APK-Installation

| Nr. | Schritt | Erwartet |
|---|---|---|
| A1 | SHA-256 der APK prüfen (siehe [Release-Dokument](releases/0.1.0-alpha.1.md)) | Wert stimmt exakt |
| A2 | Unbekannte Quellen für die Datei-App erlauben, APK öffnen, installieren | „App installiert“ |
| A3 | App öffnen | Startbildschirm/Assistent erscheint, kein Absturz |
| A4 | Benachrichtigungen erlauben | Systemdialog erscheint einmal |
| A5 | *Einstellungen → Kompatibilität → Prüfung starten* | Liste mit Ergebnissen; Screenshot machen |
| A6 | *Einstellungen → Runtime-Diagnose → Testprogramm ausführen* | „execve aus nativeLibraryDir: Exit-Code 0“ |
| A7 | *Einstellungen → Diagnosebericht → exportieren* nach *Download* | Datei entsteht, enthält „Android: 16“ und Abschnitt „Android-Log der App“ mit Zeilen |

**Abbruchkriterium:** A6 schlägt fehl → Android verhindert die PRoot-Ausführung. Diagnosebericht
und Screenshot von A5/A6 sind dann das wichtigste Ergebnis (konkreter Blocker).

## B – Arch Linux ARM einrichten

| Nr. | Schritt | Erwartet |
|---|---|---|
| B1 | Assistent: Schritte 2–6 durchgehen | Prüfungen grün oder gelb mit Begründung, „PRoot-Kompatibilität“ grün |
| B2 | Profil **Minimal**, Benutzername z. B. `test`, Installation starten; Zeit messen | Download mit Fortschritt und Geschwindigkeit |
| B3 | Während des Downloads App 1 Minute in den Hintergrund, zurückkehren | Download läuft weiter, Benachrichtigung sichtbar |
| B4 | Installation abwarten | Alle 15 Schritte grün, Selbsttest bestanden; Gesamtzeit notieren (Host-Referenz 4 min 26 s) |
| B5 | *Linux-Instanzen → Instanz → Selbsttest* | 9/9 Punkte bestanden |
| B6 | App über „Zuletzt verwendet“ wegwischen, neu öffnen | Instanz „bereit“, nichts geht verloren |
| B7 | (Fehlerfall-Test) Neue Instanz anlegen, während des Downloads WLAN aus, nach 30 s wieder an, „Fortsetzen“ | Download setzt fort statt neu zu beginnen; danach Instanz löschen (mit Bestätigung) |

**Abbruchkriterium:** B4 scheitert dauerhaft → Diagnosebericht exportieren, Testende.

## C – pacman und Terminal

| Nr. | Schritt (im Terminal) | Erwartet |
|---|---|---|
| C1 | Root-Terminal öffnen: `uname -m; cat /etc/os-release \| head -2` | `aarch64`, „Arch Linux ARM“ |
| C2 | `time pacman -Syu --noconfirm` | ohne Fehler; Zeit notieren |
| C3 | `pacman -S --noconfirm htop neovim tmux git python` | installiert |
| C4 | `htop` (F10 beendet), `nvim` mit Umlauten `äöüß` tippen und speichern (`:wq`) | Darstellung korrekt |
| C5 | `tmux`, dann Strg+B, `%` (Teilen), Strg+B, Pfeiltaste | Fenster geteilt, Wechsel klappt |
| C6 | `curl -sI https://archlinux.org \| head -1` | `HTTP/2 200` |
| C7 | `git clone https://github.com/bjoernhar10/aether-linux.git /tmp/a && ls /tmp/a` | Dateien gelistet |
| C8 | Benutzer-Terminal (nicht root): `whoami; touch ~/x && ls -l ~/x` | `test`, Datei angelegt |
| C9 | `for i in $(seq 40); do sleep 600 & done; jobs \| wc -l`, nach 2 min `jobs \| wc -l`, dann `kill %{1..40}` | Zählen, ob Prozesse verschwinden (Phantom-Prozess-Limit, K-3) – Ergebnis notieren |
| C10 | Bildschirmtastatur: Tastatur trennen, ins Terminal tippen | Bildschirmtastatur erscheint, Eingabe kommt an |

## D – Physische Tastatur

| Nr. | Schritt | Erwartet |
|---|---|---|
| D1 | Im Terminal `cat -v` starten und nacheinander drücken: Esc, Tab, F1, F12, Pfeile, Pos1, Ende, Bild↑, Bild↓, Entf | Jede Taste erzeugt eine Escape-Sequenz (z. B. `^[[A`), nichts wird von Android abgefangen |
| D2 | Strg+C, Strg+D, Strg+R, Strg+L in der Bash | Abbruch, Logout bzw. neue Sitzung, Suche, Bildschirm leeren |
| D3 | AltGr: `@ € { } [ ] \ \| ~`; tote Tasten: `^ e` → `ê`, `´ e` → `é` | Zeichen erscheinen korrekt |
| D4 | Strg+Umschalt+T / W, Strg+Tab, Strg+Umschalt+C / V, Strg+Plus/Minus/0 | Tabs, Kopieren/Einfügen, Schriftgröße |
| D5 | Strg+Alt+1 … 6 | Wechsel der App-Bereiche |
| D6 | Meta/Windows-Taste, Alt+Tab, Meta+Leertaste im Terminal | Notieren, welche Kürzel Fire OS abfängt (O-06) |
| D7 | Tastatur während einer laufenden Sitzung trennen und wieder verbinden | Sitzung bleibt erhalten, kein Neustart der App |

## E – KDE-Anwendungen (Desktop)

Hinweis: Die vollständige **Plasma-Shell und KWin laufen unter PRoot nicht** (ADR-032). Getestet
wird der Desktop aus Openbox, tint2 und KDE-Anwendungen.

| Nr. | Schritt | Erwartet |
|---|---|---|
| E1 | *Desktop → Desktop installieren*; Zeit und Download-Größe notieren | Pakete installiert, „Desktop-Pakete installiert“ |
| E2 | *Desktop starten*; Zeit bis zum ersten Bild messen | Openbox-Desktop mit tint2-Leiste |
| E3 | Dolphin, Konsole, Kate und Systemeinstellungen aus dem Menü „Aether Linux“ (Klick auf den Desktop-Hintergrund) bzw. der tint2-Leiste öffnen; Strg+Alt+T öffnet Konsole | Fenster erscheinen, Breeze-Stil |
| E4 | In Kate Text mit `äöüß@€{}` tippen, speichern, in Dolphin die Datei finden | korrekt |
| E5 | Text in einer Android-App kopieren, in Kate einfügen; umgekehrt | Zwischenablage in beide Richtungen |
| E6 | Fenster drehen (Hoch-/Querformat), Split-Screen mit einer zweiten App | Auflösung passt sich an, Desktop bleibt bedienbar |
| E7 | „Vollbild“ / „Vollbild beenden“ in der Desktop-Leiste | Systemleisten verschwinden/erscheinen |
| E8 | Profil „Akku sparen“, Desktop neu starten; dann „Leistung“ | Auflösung/Bildrate ändern sich sichtbar |
| E9 | *Einstellungen → Desktop → Audio-Brücke* einschalten, Desktop neu starten, in Konsole `paplay /usr/share/sounds/freedesktop/stereo/bell.oga` (ggf. `pacman -S sound-theme-freedesktop`) | Ton aus dem Tablet |
| E10 | „Beenden“ in der Desktop-Leiste | Desktop weg; Instanzansicht zeigt keine Desktop-Prozesse mehr |
| E11 | Ab 0.1.0-alpha.2: Desktop starten, **danach** einen neuen Terminal-Tab öffnen, `echo $DISPLAY`, dann `konsole &`, `dolphin &`, `kate &` | `:1`; die Fenster erscheinen im Desktop ([DESKTOP-ANALYSE.md](DESKTOP-ANALYSE.md) §3) |
| E12 | Dieselben Programme aus dem Menü „Aether Linux“ und der tint2-Leiste starten; Zeit bis zum Fenster notieren | Fenster erscheinen – falls nicht: E13 |
| E13 | Bei laufendem Desktop: *Einstellungen → Diagnosebericht exportieren* (dauert bis zu einige Minuten; Fenster öffnen und schließen sich kurz) | Abschnitt „Desktop-Diagnose“ mit Starttest für xterm, Konsole, Dolphin, Kate, qtdiag6 – **Bericht bitte zurückschicken** |
| E14 | Optional vorher als root `pacman -S xterm xorg-xwininfo`, dann E13 wiederholen | Starttest prüft auch Fenster und xterm (trennt X11- von Qt-Fehlern) |
| E15 | Ab 0.1.0-alpha.3: *Desktop → Pakete aktualisieren* (lädt Plasma, ≈ 750 MB), dann „KDE Plasma 6 starten“; Zeit bis zum Bild notieren | Plasma-Desktop in Breeze Dark mit Leiste unten. Falls nicht: Fehlertext, dann E13 (Abschnitt „Plasma-Brücke“ und Protokolle) |
| E16 | Startmenü antippen, „Konsole“ suchen und starten; Alt+Leertaste (KRunner), „dolphin“ | Fenster erscheinen mit Taskleisteneintrag |
| E17 | Fenster verschieben, maximieren, minimieren, über die Taskleiste wiederholen; zwei Fenster gleichzeitig | Fensterverwaltung wie am PC |
| E18 | In Konsole `äöüß€@{}` tippen (Hardware-Tastatur, Layout de) | Zeichen erscheinen korrekt |
| E19 | Systemeinstellungen öffnen; ein Widget auf den Desktop ziehen; Uhr/Systemabschnitt antippen | Funktioniert, keine Abstürze |
| E20 | Bei laufendem Plasma die Prozesszahl in der Desktop-Diagnose (E13) ablesen; 10 min benutzen | Keine verschwundenen Plasma-Teile. Falls doch: Entwickleroptionen → „Einschränkungen für untergeordnete Prozesse deaktivieren“, erneut testen |
| E21 | „Beenden“ in der Desktop-Leiste; Zeit bis „Beendet“ notieren | Höchstens 40 s, danach keine Desktop-Prozesse |
| E22 | *Einstellungen → Desktop → Sitzung: Openbox*, starten | Openbox-Sitzung wie in alpha.2 (Rückfall bleibt nutzbar) |

### GPU (0.1.0-alpha.4, ADR-044)

| Nr. | Schritt | Erwartet |
|---|---|---|
| E23 | *Desktop → Grafik-Selbsttest → Selbsttest starten* (Desktop beendet) | Nach einigen Minuten Bericht: GPU-Name laut Android, Rendertest „ok“, VirGL- und llvmpipe-Zeile mit ms/Bild und „Ergebnis: …“ – Text vollständig notieren |
| E24 | *Einstellungen → Diagnose exportieren*, Abschnitt „GPU“ | Vollständige Geräteanalyse (EGL-, GLES-, Vulkan-Erweiterungen, `/dev/mali0` bzw. `/dev/kgsl-3d0`) – Bericht zurückschicken |
| E25 | *Einstellungen → Desktop → Grafik: Hardwarebeschleunigung*, Plasma starten; in Konsole `pacman -S --needed mesa-utils glmark2`, dann `eglinfo -B \| grep -i renderer` und `glmark2 -b build -b texture -b shading` | Renderer `virgl (<GPU-Name>)`; glmark2-Punktzahl notieren |
| E26 | Wie E25 mit *Grafik: Software-Rendering* | Renderer llvmpipe; Punktzahl zum Vergleich |
| E27 | Mit Hardwarebeschleunigung 10 min Plasma bedienen (Startmenü, Dolphin, Kate, Systemeinstellungen) | Keine Grafikfehler oder Abstürze; sonst „Software-Rendering“ wählen und Diagnose schicken |

### Desktop-Viewer (0.1.0-alpha.5, ADR-045)

| Nr. | Schritt | Erwartet |
|---|---|---|
| E28 | Plasma läuft; Tablet drehen, dann App im Split-Screen neben einer anderen App | Desktop passt sich jeweils ohne Neustart an (Auflösung in der Leiste ändert sich), keine Verzerrung |
| E29 | Leiste → Auflösung → 1920×1200, dann „An Fenster anpassen“ | Desktop wechselt auf 1920×1200 und zurück |
| E30 | Leiste → Vollbild, „Ausblenden“, Pfeil oben antippen | Systemleisten weg, Leiste ein-/ausblendbar |
| E31 | Text in Android kopieren, zur App wechseln, in Kate einfügen; in Kate Text kopieren, in einer Android-App einfügen (auch mit äöüß€) | Beide Richtungen, Umlaute korrekt |
| E32 | Leiste → Eingabe → „Maus fangen“; Maus bewegen, Strg+Alt drücken | Zeiger bleibt im Desktop und bewegt sich relativ; Strg+Alt gibt ihn frei |
| E33 | Mausrad und horizontales Scrollen (Touchpad oder Kippen des Rads) in Dolphin; Mittelklick; Datei per Ziehen in einen Ordner | Funktioniert wie am PC |
| E34 | Leiste → Tastatur → Alt+Tab, Alt+F4, Strg+Alt+T; Sondertastenleiste: Strg einrasten, dann C | Wirkt im Desktop |
| E35 | Zu einer anderen App wechseln, 2 min warten, zurück | Bild erscheint wieder ohne Fehlermeldung (automatische Wiederverbindung) |
| E36 | *Einstellungen → Desktop → Bildqualität: Schnell (50 %)*, Desktop neu starten; Bedienung mit Hoch vergleichen | Unschärfer, Bedienung spürbar flüssiger? – Eindruck notieren |

### Ressourcen und Profile (0.1.0-alpha.6, ADR-046)

| Nr. | Schritt | Erwartet / notieren |
|---|---|---|
| E37 | Plasma starten, 2 min warten; Übersicht → Runtime: „Linux: Desktop“, „Prozesse der App“, „Aether-App (PSS)“, „RAM/Swap Gerät“ | Werte notieren; Desktop-Prozesse etwa 14–20 |
| E38 | Wie E37 mit *Einstellungen → Desktop → Schlanke Sitzung* aus, Desktop neu starten | Prozesszahl notieren (erwartet höher, ca. 30) |
| E39 | Profil „Akku sparen“, Desktop neu starten; Fensteröffnen/-schließen beobachten; dann „Leistung“ | Akku sparen: keine Übergänge, kein Weichzeichnen; Leistung: Animationen, Weichzeichnen im Startmenü |
| E40 | Desktop + 3 Terminals + Dolphin, Kate, Konsole, Systemeinstellungen öffnen | Verschwindet ein Fenster? „Erkannte Beendigungen“ und „Prozesse der App“ notieren |
| E41 | Wie E40 mit Entwickleroptionen → „Disable child process restrictions“ an (Android 14+) | Bleiben alle Fenster offen? |
| E42 | Desktop beenden, 10 s warten | Übersicht: „Linux: Desktop“ verschwindet; Terminals laufen weiter |
| E43 | Diagnosebericht exportieren | Abschnitt „Ressourcen, Prozesse und Beendigungen“ mit Prozessliste vorhanden |

### Audio und Anwendungen (0.2.0-alpha.1, ADR-047)

| Nr. | Schritt | Erwartet |
|---|---|---|
| E44 | Desktop → *Audio-Brücke* an, Desktop starten, in Konsole `pacman -S --needed sox`, dann `play -n synth 3 sine 440` | Ton aus dem Lautsprecher; Verzögerung subjektiv notieren |
| E45 | Lautstärketasten des Tablets während E44 | Medienlautstärke ändert sich, Ton wird lauter/leiser |
| E46 | Lautsprecherknopf in der Leiste (Ton aus/an) während Wiedergabe | stumm bzw. wieder hörbar; Programme laufen weiter |
| E47 | Kabelkopfhörer einstecken, E44 wiederholen, dann abziehen | Ton im Kopfhörer; nach dem Abziehen Linux-Ton stumm (kein Ton aus dem Lautsprecher) |
| E48 | Bluetooth-Kopfhörer verbinden, E44 wiederholen, dann trennen | Ton über Bluetooth (mit spürbarer Verzögerung möglich); nach dem Trennen stumm |
| E49 | Firefox installieren (E52), YouTube-Video 2 min abspielen | Ton ohne Aussetzer? Aussetzer zählen |
| E50 | *Mikrofon an Linux weitergeben* an | Android fragt nach der Mikrofonberechtigung; „Ablehnen“ → Schalter bleibt aus |
| E51 | Berechtigung erteilen, Desktop neu starten, Konsole: `parecord -d aether_mic /tmp/m.wav` 5 s sprechen, `paplay /tmp/m.wav` | eigene Stimme hörbar; Android zeigt das Mikrofonsymbol |
| E52 | Desktop-Seite → *Anwendungen* → Firefox *Installieren* | Fortschritt (Herunterladen, Installieren) sichtbar, danach „Installiert“; Dauer notieren |
| E53 | Firefox *Starten* bei beendetem Desktop | Desktop startet automatisch, danach öffnet Firefox |
| E54 | Leiste → *Anwendungen* → Kate, Dolphin, Firefox starten | Fenster öffnen sich in Plasma; Startprotokoll im Menü |
| E55 | Chromium installieren und starten | Startet Chromium? Wenn nicht: Startprotokoll (Sandbox-Meldung) notieren – Aether schaltet die Sandbox nicht ab |
| E56 | LibreOffice, GIMP, Krita, FileZilla installieren und je einmal starten | Startet / startet nicht, Zeit bis zum Fenster, Speicherbedarf laut Übersicht |
| E57 | FileZilla *Entfernen* → Bestätigungsdialog → *Entfernen* | Rückfrage erscheint; danach „Verfügbar“, Protokoll ohne Fehler |
| E58 | Installation mit ausgeschaltetem WLAN | Fehlermeldung mit pacman-Grund (z. B. „failed retrieving file“), App bleibt bedienbar |

## F – Maus, Touchpad, Touch

| Nr. | Schritt | Erwartet |
|---|---|---|
| F1 | Terminal: Mausrad scrollt den Verlauf; in `htop` Mausklick auf Spaltenkopf | Scrollen, Sortierung ändert sich |
| F2 | Terminal: Text mit der Maus markieren, Rechtsklick → Kopieren, Mittelklick fügt ein | funktioniert |
| F3 | Desktop: Mauszeiger, Links-/Rechts-/Mittelklick, Rad, Ziehen eines Fensters | 1:1 im Desktop |
| F4 | Desktop, „Trackpad-Modus“ aus (direkte Bedienung): Antippen = Klick, lange drücken = Rechtsklick | funktioniert |
| F5 | „Trackpad-Modus“ an: Ein-Finger-Bewegung, Zwei-Finger-Tipp, Zwei-Finger-Scrollen, Zoom | funktioniert |
| F6 | Bluetooth-Maus und Touchpad der Tastaturhülle (falls vorhanden) | beide bewegen den Zeiger |

## G – Performance (ohne ADB messbar)

| Nr. | Messung | Notieren |
|---|---|---|
| G1 | `nproc; free -m` im Terminal | Kerne, Speicher laut Gast |
| G2 | `time (dd if=/dev/zero of=/tmp/t bs=1M count=500 conv=fsync); rm /tmp/t` | Schreibrate |
| G3 | `time python -c "sum(i*i for i in range(10**7))"` | Sekunden |
| G4 | `time pacman -Qi > /dev/null` | Sekunden (PRoot-Overhead bei vielen Dateizugriffen) |
| G5 | `pacman -S mesa-utils`, im Desktop-Konsole `eglinfo -B \| grep renderer`, `glxgears` 30 s, je mit Grafik „Software“ und „Hardwarebeschleunigung“ | Renderer (llvmpipe bzw. virgl), FPS-Ausgabe (`glxinfo` scheitert mit virgl an BadMatch, ADR-044) |
| G6 | Desktop im Profil „Ausgewogen“ 30 min mit Dolphin und Kate geöffnet, Bildschirm an | Akkustand vorher/nachher, Gerät spürbar warm? |
| G7 | Übersicht der App: RAM der Instanz (PSS) bei laufendem Desktop | Wert |
| G8 | Subjektiv: Eingabeverzögerung Terminal und Desktop (gut / spürbar / störend) | Einschätzung |

## H – Stabilität und Lebenszyklus

| Nr. | Schritt | Erwartet |
|---|---|---|
| H1 | Terminal mit `top` laufen lassen, App 10 min in den Hintergrund | `top` läuft noch |
| H2 | Bildschirm 10 min aus (Desktop läuft) | Nach dem Entsperren Desktop weiterhin verbunden |
| H3 | Desktop + 3 Terminals 60 min (G6 kann mitzählen) | kein Absturz, kein Verbindungsabbruch |
| H4 | Benachrichtigung → „Alle beenden“ | Alle Sitzungen beendet, Dienst stoppt |
| H5 | Tablet neu starten, App öffnen | Instanz vorhanden, Terminal startet |
| H6 | Sicherung erstellen, prüfen, nach *Download* exportieren | Datei vorhanden, Prüfung erfolgreich |
| H7 | Exportierte Sicherung als neue Instanz importieren, Terminal öffnen | Inhalt identisch (z. B. `ls ~`) |
| H8 | Wiederherstellung über die erste Instanz | erfolgreich, danach Selbsttest 9/9 |
| H9 | Dateien: Datei aus *Download* in den Gast importieren, eine Gast-Datei exportieren | beides klappt |
| H10 | Am Ende: Diagnosebericht exportieren | Bericht enthält keine Absturzberichte (oder: Absturz dokumentiert) |

## Rückmeldung

Für jede Zeile das Ergebnis, dazu alle exportierten Diagnoseberichte und Screenshots von A5, A6
und B4. Daraus entstehen die Einträge in [TESTING.md](../TESTING.md) („auf dem Gerät gemessen“)
und die Gates G1–G5 der [ROADMAP](../ROADMAP.md). Werte gelten erst dann als gemessen.
