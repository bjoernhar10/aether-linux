# Drittquellen

| Verzeichnis | Projekt | Version | Lizenz | Herkunft |
|---|---|---|---|---|
| `proot/` | PRoot (Termux-Fork) | Commit `313522956f1b189a231ae26e06b345c323eb8f44` (`proot/UPSTREAM_COMMIT`) | GPL-2.0-or-later (`proot/COPYING`) | https://github.com/termux/proot |
| `termux-terminal/` | Termux `terminal-emulator` + `terminal-view` (aus termux-app) | Commit `29e2f153cbc2434c7a448b16125cd800889ccf15` (`termux-terminal/UPSTREAM_COMMIT`) | GPL-3.0-only; Teile Apache-2.0 aus „Terminal Emulator for Android“ (`termux-terminal/LICENSE-termux-app.md`) | https://github.com/termux/termux-app |
| `fonts/jetbrains-mono-nerd-font/` | JetBrains Mono Nerd Font Mono Regular (→ `app/src/main/res/font/jetbrains_mono_nerd_font_mono.ttf`) | nerd-fonts v3.5.1, `JetBrainsMono.tar.xz` SHA-256 `04d5e8f903693f9dd13e16f867e994834e681eb3c72c0d337a770dcda09010cf`; TTF SHA-256 `f2a5ea6cfab397445ffab00c0370927b66d61e560a05db5db271b42006381c1a` | SIL OFL 1.1 (`fonts/jetbrains-mono-nerd-font/OFL.txt`) | https://github.com/ryanoasis/nerd-fonts/releases/tag/v3.5.1 |
| `talloc/` | talloc (Samba) | 2.4.2 | LGPL-3.0-or-later (`talloc/COPYING.LGPL-3`) | Ubuntu-Pool `talloc_2.4.2.orig.tar.gz`, SHA-256 `85ecf9e465e20f98f9950a52e9a411e14320bc555fa257d87697b7e7a9b1d8a6` |
| `virglrenderer/` | virglrenderer (nur virgl/vrend und vtest; ohne Venus/DRM-Backends, ohne meson-Dateien) | 1.3.0 | MIT (`virglrenderer/COPYING`) | Ubuntu-Pool `virglrenderer_1.3.0.orig.tar.bz2`, SHA-256 `088040d130eaa0458a978fe7867fbfb1fcf1fdff52bf3b27a00658828bc4189f` (gleich dem Wert in Ubuntus `.dsc`; dessen Signatur nicht geprüft). gitlab.freedesktop.org war aus der Build-Umgebung nicht erreichbar |
| `libepoxy/` | libepoxy (nur EGL-Dispatch; Quellen, Header, `gen_dispatch.py`, Khronos-Register) | 1.5.10, Commit `c84bc94` | MIT (`libepoxy/COPYING`); `registry/gl.xml` Apache-2.0, `registry/egl.xml` MIT-artige Khronos-Lizenz (jeweils im Dateikopf) | https://github.com/anholt/libepoxy |

Termux-Terminal: gebaut von `engine/terminal-emulator` (Java + `termux.c` → `libtermux.so`,
CMake/NDK) und `engine/terminal-view` – siehe ADR-027. Diese Bibliotheken werden in die App
gelinkt; die App steht unter GPL-3.0-or-later, die Gesamtheit damit unter GPLv3.
Eigene Änderung: `termux-terminal/PATCHES.md`. `libtermux.so` wird abweichend von upstream mit dem NDK-Standard-Stack-Schutz gebaut (ohne `-fno-stack-protector`, ADR-040). Die Schrift wird unverändert mitgeliefert
(OFL: Bündelung mit Software erlaubt, kein Verkauf der Schrift allein, Lizenztext beiliegend).

PRoot und talloc werden von `runtime/prootnative` (CMake, NDK) gebaut – siehe ADR-017.
`libproot.so` ist ein eigenständiges GPL-Programm, das die App per `execve`
startet; es wird nicht in den App-Prozess gelinkt. Die APK muss den
Quelltext (dieses Verzeichnis) mit ausliefern bzw. verlinken.

virglrenderer und libepoxy werden von `runtime/gpu` (CMake, NDK) zum eigenständigen Programm
`libaethervirgl.so` (VirGL-vtest-Server, ADR-044) gebaut, das die App per `execve` startet.
`virglrenderer/generated/` enthält die bei upstream von meson erzeugten Dateien (`u_format_table.c`,
`u_format_gen.h`, `virgl-version.h`, `config.h` für Android); die Dispatch-Tabellen von libepoxy
erzeugt der Build aus den Registern.

## Eigene Änderungen

| Nr. | Datei | Änderung | Grund |
|---|---|---|---|
| 0001 | `proot/src/extension/ashmem_memfd/ashmem_memfd.c` | `#include <string.h>` ergänzt | `strcmp`/`memset` ohne Prototyp – NDK-r30-Clang bricht mit `-Werror=implicit-function-declaration` ab |
| 0002 | `proot/src/extension/loopback_bind/loopback_bind.c` (neu), `extension/extension.h`, `cli/proot.h`, `cli/proot.c`, `GNUmakefile` | Neue Option `--loopback-bind`: beim Eintritt in `bind()` werden IPv4-Adressen außer 127.0.0.0/8 durch `127.0.0.1` und IPv6-Adressen außer `::1` durch `::1` ersetzt (v4-gemappt: `::ffff:127.0.0.1`) | Desktop-Sitzung (ADR-030): kein Netzwerk-Server des Prozessbaums (D-Bus-, KDE-, X-, Audio-Dienste oder Benutzerprogramme) darf außerhalb des Geräts erreichbar sein, auch wenn ein Programm `0.0.0.0` anfordert. Seit ADR-040 für alle Gast-Prozesse, außer die Instanz hat eine LAN-Freigabe |
| 0003 | `virglrenderer/vtest/vtest_renderer.c` (Diff: `virglrenderer/aether-android-egl.patch`) | Mit `AETHER_ANDROID_EGL`: GL-Kontexte über die Rückrufe aus `runtime/gpu/src/main/cpp/aether_egl.c`, EGL/GLX/surfaceless-Flags aus, GLES an | Android-EGL hat weder GBM noch `EGL_MESA_platform_surfaceless`, das eigene EGL-Backend von virglrenderer startet dort nicht |
| – | `talloc/replace.h` | eigene, minimale Ersetzung von Sambas `lib/replace` | talloc.c braucht nur wenige Makros; Sambas Buildsystem (waf) wird nicht übernommen |

Nicht übernommen: Termux-spezifische Build-Skripte, `src/GNUmakefile`
wird nicht benutzt (CMake ersetzt es).
