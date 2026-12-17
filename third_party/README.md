# Drittquellen

| Verzeichnis | Projekt | Version | Lizenz | Herkunft |
|---|---|---|---|---|
| `proot/` | PRoot (Termux-Fork) | Commit `313522956f1b189a231ae26e06b345c323eb8f44` (`proot/UPSTREAM_COMMIT`) | GPL-2.0-or-later (`proot/COPYING`) | https://github.com/termux/proot |
| `termux-terminal/` | Termux `terminal-emulator` + `terminal-view` (aus termux-app) | Commit `29e2f153cbc2434c7a448b16125cd800889ccf15` (`termux-terminal/UPSTREAM_COMMIT`) | GPL-3.0-only; Teile Apache-2.0 aus „Terminal Emulator for Android“ (`termux-terminal/LICENSE-termux-app.md`) | https://github.com/termux/termux-app |
| `fonts/jetbrains-mono-nerd-font/` | JetBrains Mono Nerd Font Mono Regular (→ `app/src/main/res/font/jetbrains_mono_nerd_font_mono.ttf`) | nerd-fonts v3.5.1, `JetBrainsMono.tar.xz` SHA-256 `04d5e8f903693f9dd13e16f867e994834e681eb3c72c0d337a770dcda09010cf`; TTF SHA-256 `f2a5ea6cfab397445ffab00c0370927b66d61e560a05db5db271b42006381c1a` | SIL OFL 1.1 (`fonts/jetbrains-mono-nerd-font/OFL.txt`) | https://github.com/ryanoasis/nerd-fonts/releases/tag/v3.5.1 |
| `talloc/` | talloc (Samba) | 2.4.2 | LGPL-3.0-or-later (`talloc/COPYING.LGPL-3`) | Ubuntu-Pool `talloc_2.4.2.orig.tar.gz`, SHA-256 `85ecf9e465e20f98f9950a52e9a411e14320bc555fa257d87697b7e7a9b1d8a6` |

Termux-Terminal: gebaut von `engine/terminal-emulator` (Java + `termux.c` → `libtermux.so`,
CMake/NDK) und `engine/terminal-view` – siehe ADR-027. Diese Bibliotheken werden in die App
gelinkt; die App steht unter GPL-3.0-or-later, die Gesamtheit damit unter GPLv3.
Eigene Änderung: `termux-terminal/PATCHES.md`. `libtermux.so` wird abweichend von upstream mit dem NDK-Standard-Stack-Schutz gebaut (ohne `-fno-stack-protector`, ADR-040). Die Schrift wird unverändert mitgeliefert
(OFL: Bündelung mit Software erlaubt, kein Verkauf der Schrift allein, Lizenztext beiliegend).

PRoot und talloc werden von `runtime/prootnative` (CMake, NDK) gebaut – siehe ADR-017.
`libproot.so` ist ein eigenständiges GPL-Programm, das die App per `execve`
startet; es wird nicht in den App-Prozess gelinkt. Die APK muss den
Quelltext (dieses Verzeichnis) mit ausliefern bzw. verlinken.

## Eigene Änderungen

| Nr. | Datei | Änderung | Grund |
|---|---|---|---|
| 0001 | `proot/src/extension/ashmem_memfd/ashmem_memfd.c` | `#include <string.h>` ergänzt | `strcmp`/`memset` ohne Prototyp – NDK-r30-Clang bricht mit `-Werror=implicit-function-declaration` ab |
| 0002 | `proot/src/extension/loopback_bind/loopback_bind.c` (neu), `extension/extension.h`, `cli/proot.h`, `cli/proot.c`, `GNUmakefile` | Neue Option `--loopback-bind`: beim Eintritt in `bind()` werden IPv4-Adressen außer 127.0.0.0/8 durch `127.0.0.1` und IPv6-Adressen außer `::1` durch `::1` ersetzt (v4-gemappt: `::ffff:127.0.0.1`) | Desktop-Sitzung (ADR-030): kein Netzwerk-Server des Prozessbaums (D-Bus-, KDE-, X-, Audio-Dienste oder Benutzerprogramme) darf außerhalb des Geräts erreichbar sein, auch wenn ein Programm `0.0.0.0` anfordert. Seit ADR-040 für alle Gast-Prozesse, außer die Instanz hat eine LAN-Freigabe |
| – | `talloc/replace.h` | eigene, minimale Ersetzung von Sambas `lib/replace` | talloc.c braucht nur wenige Makros; Sambas Buildsystem (waf) wird nicht übernommen |

Nicht übernommen: Termux-spezifische Build-Skripte, `src/GNUmakefile`
wird nicht benutzt (CMake ersetzt es).
