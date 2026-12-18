# Desktop-Analyse: Warum grafische Programme nicht starten (0.1.0-alpha.2)

Anlass ist die erste Rückmeldung vom Amazon Alexa Tablet 12 Pro (Android 16). Arch Linux ARM,
PRoot, pacman, das Terminal und der Desktop-Viewer funktionieren, Maus und Tastatur ebenso. Der
Desktop wird angezeigt, aber grafische Programme öffnen sich nicht. Fastfetch meldet *Mesa
llvmpipe*.

Dieses Dokument trennt **auf dem Host nachgewiesen** (Arch Linux ARM unter qemu-user, eigener
Host-PRoot, gleiche Aufrufparameter wie die App) von **auf dem Gerät noch zu prüfen**. Auf dem
Tablet selbst wurde von hier aus nichts gemessen.

## 1. Was die Desktop-Sitzung tatsächlich ist

| Frage | Antwort |
|---|---|
| Desktop-Umgebung | **Keine Plasma-Sitzung.** Es laufen Openbox, tint2 und KDE-Anwendungen. `plasmashell` und KWin laufen unter PRoot nicht, weil KWin ohne GPU-Render-Node DRI3/GBM braucht (ADR-032). Das Setup-Profil „Desktop“ installiert deshalb weder `plasma-desktop`, `plasma-workspace` noch `kwin`. Der Eindruck „keine vollständige Plasma-Sitzung“ stimmt also und ist so gewollt. |
| Window Manager | Openbox (`~/.config/aether-desktop/openbox-rc.xml`, Menü `menu.xml`) |
| Leiste | tint2 (`~/.config/aether-desktop/tint2rc`), Starter für Dolphin, Konsole, Kate und Systemeinstellungen |
| Display-Server | TigerVNC `Xvnc` 1.16 (X.Org-Server mit eingebautem VNC) auf Display `:1`. Er ist nur über Unix-Sockets erreichbar: X11 über `/tmp/.X11-unix/X1`, VNC über `/run/aether-display/vnc.sock` (0600). Es gibt kein TCP und keinen abstrakten Socket. Der Desktop-Viewer der App ist ein eigener RFB-Client. |
| Rendering | Software. `llvmpipe` (Mesa auf der CPU) ist korrekt und erwartet, weil Android Apps keinen DRM-Render-Node gibt. `LIBGL_ALWAYS_SOFTWARE=1` und `GALLIUM_DRIVER=llvmpipe` werden gesetzt. |
| Sitzungsdienste | `dbus-run-session` (eigener Sitzungsbus, ohne systemd) und `kded6` |
| KDE-Integration | `XDG_CURRENT_DESKTOP=KDE`, `KDE_FULL_SESSION=true` und `KDE_SESSION_VERSION=6`, damit Qt das KDE-Plattformthema (Breeze, KIO-Dialoge) nutzt |

Prozesse beim Start, gemessen auf dem Host mit `ps`, ohne Audio:

```
proot (Tracer)
└─ aether-desktop session (bash)
   ├─ Xvnc :1 …
   └─ dbus-run-session → dbus-daemon --session
      └─ aether-desktop inner → openbox (exec)
         ├─ kded6
         └─ tint2
   per D-Bus aktiviert: xdg-desktop-portal, xdg-permission-store, xdg-document-portal
   (+ fusermount3), xdg-desktop-portal-kde, ksecretd
```

Das sind 14 Gast-Prozesse und der PRoot-Tracer, bevor irgendein Programm geöffnet ist. Jeder
offene Terminal-Tab bringt mindestens zwei weitere mit (PRoot und die Shell).

## 2. Nachgewiesene Ursache: Programme aus dem Terminal-Tab

**Jeder Terminal-Tab der App ist ein eigener PRoot-Prozessbaum.** Er bekommt eine minimale,
feste Umgebung (`PATH`, `TERM`, `LANG`, `TMPDIR`, `HOME`, `USER`, `LOGNAME`, `SHELL`,
`COLORTERM`) und sieht `/run/aether-display` nicht. Die Desktop-Sitzung setzt ihre Variablen nur
für ihren eigenen Prozessbaum.

Nachgestellt mit einem Tab-gleichen PRoot-Aufruf, während die Desktop-Sitzung lief:

| Versuch im Terminal | Ergebnis |
|---|---|
| `kate` | Qt bricht ab, weil `DISPLAY` fehlt: `qemu: uncaught target signal 6 (Aborted)`, also SIGABRT aus `qt.qpa.xcb: could not connect to display` |
| `DISPLAY=:1 kate` | `Authorization required, but no authorization protocol specified`. Der Socket `/tmp/.X11-unix/X1` ist erreichbar, weil `/tmp` im RootFS liegt, aber das MIT-Magic-Cookie liegt in `/run/aether-display/xauthority`. Diesen Pfad sieht der Tab nicht. |
| mit `DISPLAY`, `XAUTHORITY` und `DBUS_SESSION_BUS_ADDRESS` der Sitzung | Kate-Fenster erscheint |

Der D-Bus-Socket der Sitzung (`unix:path=/tmp/dbus-…`) liegt ebenfalls in `/tmp` und ist damit
aus jedem Prozessbaum derselben Instanz erreichbar. Es fehlten also nur die Variablen und ein
für den Tab lesbares Cookie.

Variablen vorher und nachher, gemessen:

| Variable | in der Sitzung (Openbox) | Terminal-Tab vorher | Terminal-Tab nachher |
|---|---|---|---|
| `DISPLAY` | `:1` | – | `:1` |
| `XAUTHORITY` | `/run/aether-display/xauthority` | – | `~/.local/state/aether-desktop/xauthority` |
| `DBUS_SESSION_BUS_ADDRESS` | `unix:path=/tmp/dbus-…` | – | gleich wie Sitzung |
| `XDG_SESSION_TYPE` | `x11` | – | `x11` |
| `XDG_CURRENT_DESKTOP` | `KDE` | – | `KDE` |
| `QT_QPA_PLATFORM` | `xcb` | – | `xcb` |
| `XDG_RUNTIME_DIR` | `/run/aether-display/xdg` | – | – (Qt nimmt `/tmp/runtime-<user>`, nur eine Warnung) |

## 3. Behebung

1. `aether-desktop` schreibt nach dem Start des Sitzungsbusses die Datei
   `~/.local/state/aether-desktop/env` (Verzeichnis 0700, Datei 0600). Sie enthält `DISPLAY`,
   `DBUS_SESSION_BUS_ADDRESS` und die Session- und Qt-Variablen. Daneben liegt eine Kopie des
   X-Cookies als `xauthority`. Beim Beenden der Sitzung und vor jedem Neustart werden beide
   gelöscht.
2. Neu ist `/etc/profile.d/aether-desktop.sh`, bei jedem Instanzstart aktualisiert wie die
   übrigen Hilfsskripte. Eine Login-Shell ohne eigenes `DISPLAY` liest diese Datei ein. Damit
   starten `konsole`, `dolphin` und `kate` aus jedem **danach geöffneten** Terminal-Tab. In einem
   schon offenen Tab hilft `. /etc/profile.d/aether-desktop.sh`. Das gilt für bash und
   zsh. fish liest `/etc/profile.d` nicht; dort startet man Programme über das Desktop-Menü oder
   lädt die Variablen von Hand.
3. Die Terminal-Runtime selbst (PTY, Emulator, PRoot-Aufruf) ist unverändert. Es wurde nichts
   simuliert und keine Fehlermeldung unterdrückt.

Auf dem Host nachgewiesen: In einem Tab-gleichen PRoot-Aufruf mit `bash --login` und ohne
eingebundenes Display-Verzeichnis ist `DISPLAY=:1` gesetzt. Konsole und Dolphin öffnen dort
Fenster (`xwininfo`: `"konsole"`, `"dolphin"`). Nach „Beenden“ sind `env` und `xauthority`
gelöscht, und es bleibt kein Gast-Prozess übrig.

Sicherheit: Das Cookie liegt nur im Home des Gastbenutzers im privaten App-Speicher, mit
derselben Schutzstufe wie das Display-Verzeichnis. Andere Android-Apps erreichen es nicht.
Der X-Server bleibt ohne TCP und ohne abstrakten Socket.

## 4. Noch nicht geklärt: Start aus dem Desktop-Menü auf dem Gerät

Auf dem Host öffnen Konsole, Dolphin und Kate auch **innerhalb** der Sitzung, über Menü,
tint2 und Strg+Alt+T (`DesktopEndToEndTest`). Ob das auf dem Tablet ebenfalls versagt, geht aus
der Rückmeldung nicht hervor. Mögliche gerätespezifische Ursachen sind **unbestätigt**:

- **Phantom-Prozess-Grenze (32).** Sitzung, Terminal-Tabs und ein KDE-Programm samt KIO-Workern
  können zusammen über 32 Prozesse kommen. Android beendet dann Prozesse mit SIGKILL. Die
  Diagnose zählt deshalb die Prozesse.
- **Android-seccomp oder fehlende Kernelfunktionen** für einzelne Systemaufrufe von Qt 6. Ein
  solcher Fehler stünde im Starttest als Exit-Code oder Signal mit der Ausgabe des Programms.
- **FUSE** (`fusermount3` für den Document-Portal) ist unter Android nicht nutzbar. Auf dem Host
  erzeugt das nur die Warnung `fuse: reading device: Operation not permitted`, die Programme
  starten trotzdem.

Diese Punkte klärt die neue Desktop-Diagnose auf dem Gerät mit den tatsächlichen
Fehlermeldungen. Erst danach wird hier etwas geändert.

## 5. Desktop-Diagnose (neu)

*Einstellungen → Diagnosebericht → Diagnosebericht exportieren*, während der Desktop läuft. Der
Bericht bekommt den Abschnitt „Desktop-Diagnose“. Ihn erzeugt `aether-desktop diagnose` im Gast,
in einem eigenen PRoot-Prozessbaum wie ein Terminal-Tab und mit eingebundenem
Display-Verzeichnis:

- veröffentlichte Sitzungsumgebung, `XDG_RUNTIME_DIR`, Benutzer und `ulimit`
- alle für die App sichtbaren Prozesse mit Anzahl, wegen der Phantom-Grenze
- `/tmp/.X11-unix`, das Display-Verzeichnis ohne `vnc.passwd` und das Zustandsverzeichnis mit
  Rechten
- X-Server (`xdpyinfo`: Version, Auflösung, MIT-SHM, GLX) und D-Bus (Namen auf dem Bus)
- Qt-Plattform-Plugins und fehlende Bibliotheken von `libqxcb.so`, xterm, Konsole, Dolphin,
  Kate, qtdiag6, Xvnc, Openbox, tint2 und kded6 (`ldd`, „not found“)
- installierte Plasma-Pakete (`pacman -Q`)
- Ende von `session.log` (Wiederholungen nur einmal) und `xvnc.log`
- **Starttest:** xterm, Konsole, Dolphin, Kate und `qtdiag6 -platform xcb` werden nacheinander
  mit der Sitzungsumgebung gestartet. Für jedes Programm stehen im Bericht: Fenster nach *n* s
  (`xwininfo`), beendet mit Code *n* oder läuft ohne Fenster, dazu die letzten 25 Zeilen seiner
  Ausgabe. Danach wird das Programm beendet. Höchstens 45 s pro Programm.

Fehlt `xterm` oder `xwininfo`, steht das im Bericht. Nachinstallieren mit
`pacman -S xterm xorg-xwininfo` als root. Beide gehören nicht zum Setup-Profil, damit dessen
gemessene Paketgrößen gültig bleiben. Fehlt `qtdiag6`, installiert `qt6-tools` es nach.

## 6. Noch notwendige Hardware-Tests

Siehe [HARDWARE-TESTPLAN.md](HARDWARE-TESTPLAN.md), Block E, Zeilen E11–E14.

## 7. Nachtrag 0.1.0-alpha.3: echte KDE-Plasma-Sitzung

Die Desktop-Sitzung von alpha.2 war – wie in §1 beschrieben – **kein** KDE Plasma, sondern Openbox
mit tint2 und KDE-Anwendungen. Ab alpha.3 startet standardmäßig die echte Plasma-6-Sitzung:

- `kwin_wayland_wrapper --virtual --xwayland` mit Software-Rendering (llvmpipe). KWin bietet
  diesen Weg nur mit `/dev/udmabuf` an; Android gibt Apps das Gerät nicht. `libaether-udmabuf.so`
  bildet es nur für KWin/Xwayland nach (Duplikat des memfd, den KWin selbst anlegt).
- `startplasma-wayland` ohne systemd (`startkderc`: `systemdBoot=false`), erst nachdem
  `org.kde.KWinWrapper` am Sitzungsbus ist – sonst startet ein zweiter KWin und das Bild bleibt
  schwarz.
- `aether-plasma-bridge` liefert KWins Bild (ScreenShot2) und Eingaben (EIS/libei) als RFB über
  `vnc.sock` an den unveränderten Viewer der App.
- Programme aus einem Terminal-Tab nutzen Xwayland (`DISPLAY=:0`, `QT_QPA_PLATFORM=xcb`).
- Die Openbox-Sitzung bleibt unter *Einstellungen → Desktop → Sitzung* wählbar und wird nirgends als
  Plasma bezeichnet.

Herleitung, Prüfung und offene Risiken: ADR-043 in [DECISIONS.md](DECISIONS.md). Hardware-Tests:
[HARDWARE-TESTPLAN.md](HARDWARE-TESTPLAN.md) E15–E22. Die Desktop-Diagnose enthält dafür die
Sitzungsart, die Plasma-Pakete, die gebauten Hilfsprogramme und das Ende von `bridge.log`.
