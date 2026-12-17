#!/bin/sh
# Kopiert APKs nach <ziel>, prüft dass sie nur arm64-v8a enthalten, und schreibt SHA256SUMS.
# Aufruf: check-and-hash.sh <zielordner> <apk>...
set -eu
out="$1"; shift
mkdir -p "$out"
for apk in "$@"; do
    abis=$(unzip -Z1 "$apk" 'lib/*' | cut -d/ -f2 | sort -u | tr '\n' ' ')
    if [ "$abis" != "arm64-v8a " ]; then
        echo "FEHLER: $apk enthält ABIs: '$abis' (erwartet nur arm64-v8a)" >&2
        exit 1
    fi
    cp "$apk" "$out/"
done
cd "$out"
rm -f SHA256SUMS
sha256sum -- *.apk > SHA256SUMS
cat SHA256SUMS
