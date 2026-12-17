#!/bin/sh
# Vergleicht den Inhalt zweier APKs ohne Signaturdateien, z. B. eine veröffentlichte
# signierte APK mit einer selbst gebauten unsignierten (Reproduzierbarkeitsprüfung).
# Aufruf: compare-apks.sh <a.apk> <b.apk>   Rückgabe 0 = gleicher Inhalt
set -eu
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/a" "$tmp/b"
unzip -q "$1" -d "$tmp/a"
unzip -q "$2" -d "$tmp/b"
for d in "$tmp/a" "$tmp/b"; do
    rm -f "$d"/META-INF/*.SF "$d"/META-INF/*.RSA "$d"/META-INF/*.EC "$d"/META-INF/*.DSA "$d"/META-INF/MANIFEST.MF
done
if diff -r "$tmp/a" "$tmp/b"; then echo "Inhalt identisch."; else echo "Inhalt unterscheidet sich." >&2; exit 1; fi
