#!/usr/bin/env bash
# Echter Ende-zu-Ende-Test der Linux-Runtime auf einem Linux-Host (x86_64 oder
# arm64): baut PRoot + Loader für den Host, lädt das offizielle Arch-Linux-ARM-
# Archiv, prüft die Signatur, entpackt, richtet pacman ein und führt den
# Selbsttest aus. Auf x86_64 laufen die aarch64-Gastprogramme über
# qemu-aarch64-static (PRoot --qemu). Das ersetzt KEINEN Test auf dem Gerät.
#
# Aufruf: tools/runtime-e2e/run-host-e2e.sh <arbeitsverzeichnis> [--devtools] [--terminal] [--desktop] [--instance]
#   --terminal: zusätzlich Terminal-E2E (echtes PTY + Termux-Emulator mit bash,
#               zsh, fish, htop, tmux, Neovim im Gast; engine/terminal)
#   --desktop:  zusätzlich Desktop-E2E (TigerVNC-Sitzung mit Openbox + KDE-
#               Anwendungen, bedient über den eigenen VNC-Client; engine/desktop)
#   --instance: zusätzlich Instanz-E2E (Prozesse beenden, Sicherung schreiben,
#               prüfen, wiederherstellen, Bäume vergleichen; runtime/linux)
set -euo pipefail

WORK=${1:?Arbeitsverzeichnis angeben (ca. 6 GB frei)}
DEVTOOLS=false
TERMINAL=false
DESKTOP=false
INSTANCE=false
for arg in "${@:2}"; do
  case $arg in
    --devtools) DEVTOOLS=true ;;
    --terminal) TERMINAL=true ;;
    --desktop) DESKTOP=true ;;
    --instance) INSTANCE=true ;;
    *) echo "unbekannte Option: $arg" >&2; exit 2 ;;
  esac
done
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
mkdir -p "$WORK/build-host" "$WORK/e2e"

cmake -S "$ROOT/runtime/prootnative/src/main/cpp" -B "$WORK/build-host" -DCMAKE_BUILD_TYPE=Release
cmake --build "$WORK/build-host" -j"$(nproc)"

args=(
  "-Paether.e2e.dir=$WORK/e2e"
  "-Paether.e2e.proot=$WORK/build-host/out/libproot.so"
  "-Paether.e2e.loader=$WORK/build-host/out/libproot-loader.so"
  "-Paether.e2e.devtools=$DEVTOOLS"
)
if [[ $(uname -m) != aarch64 ]]; then
  QEMU=$(command -v qemu-aarch64-static || true)
  [[ -n $QEMU ]] || { echo "qemu-aarch64-static fehlt (apt install qemu-user-static)" >&2; exit 2; }
  args+=("-Paether.e2e.qemu=$QEMU")
fi
# Optional: AETHER_E2E_CABUNDLE (TLS-abfangender Proxy) und AETHER_E2E_DNSHOST
[[ -n ${AETHER_E2E_CABUNDLE:-} ]] && args+=("-Paether.e2e.cabundle=$AETHER_E2E_CABUNDLE")
[[ -n ${AETHER_E2E_DNSHOST:-} ]] && args+=("-Paether.e2e.dnsHost=$AETHER_E2E_DNSHOST")

"$ROOT/gradlew" -p "$ROOT" :runtime:linux:test --tests '*ArchEndToEndTest*' --rerun "${args[@]}"
echo "Bericht: $WORK/e2e/report.md"
if $TERMINAL; then
  "$ROOT/gradlew" -p "$ROOT" :engine:terminal:testDebugUnitTest --tests 'com.termux.terminal.GuestPtyEndToEndTest' --rerun "${args[@]}"
  echo "Terminal-Bericht: $WORK/e2e/terminal-report.md"
fi
if $DESKTOP; then
  "$ROOT/gradlew" -p "$ROOT" :engine:desktop:test --tests '*DesktopEndToEndTest*' --rerun "${args[@]}"
  echo "Desktop-Bericht: $WORK/e2e/desktop-report.md (Bildschirmfotos: $WORK/e2e/desktop-*.png)"
fi
if $INSTANCE; then
  "$ROOT/gradlew" -p "$ROOT" :runtime:linux:test --tests '*InstanceBackupEndToEndTest*' --rerun "${args[@]}"
  echo "Instanz-Bericht: $WORK/e2e/instance-report.md"
fi
