# Drittquellen

| Verzeichnis | Projekt | Version | Lizenz | Herkunft |
|---|---|---|---|---|
| `proot/` | PRoot (Termux-Fork) | Commit `313522956f1b189a231ae26e06b345c323eb8f44` (`proot/UPSTREAM_COMMIT`) | GPL-2.0-or-later (`proot/COPYING`) | https://github.com/termux/proot |
| `talloc/` | talloc (Samba) | 2.4.2 | LGPL-3.0-or-later (`talloc/COPYING.LGPL-3`) | Ubuntu-Pool `talloc_2.4.2.orig.tar.gz`, SHA-256 `85ecf9e465e20f98f9950a52e9a411e14320bc555fa257d87697b7e7a9b1d8a6` |

Gebaut wird beides von `runtime/prootnative` (CMake, NDK) – siehe ADR-017.
`libproot.so` ist ein eigenständiges GPL-Programm, das die App per `execve`
startet; es wird nicht in den App-Prozess gelinkt. Die APK muss den
Quelltext (dieses Verzeichnis) mit ausliefern bzw. verlinken.

## Eigene Änderungen

| Nr. | Datei | Änderung | Grund |
|---|---|---|---|
| 0001 | `proot/src/extension/ashmem_memfd/ashmem_memfd.c` | `#include <string.h>` ergänzt | `strcmp`/`memset` ohne Prototyp – NDK-r30-Clang bricht mit `-Werror=implicit-function-declaration` ab |
| – | `talloc/replace.h` | eigene, minimale Ersetzung von Sambas `lib/replace` | talloc.c braucht nur wenige Makros; Sambas Buildsystem (waf) wird nicht übernommen |

Nicht übernommen: Termux-spezifische Build-Skripte, `src/GNUmakefile`
wird nicht benutzt (CMake ersetzt es).
