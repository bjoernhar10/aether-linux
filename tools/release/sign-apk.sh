#!/bin/sh
# Signiert eine unsignierte Release-APK mit apksigner (v2 + v3; keine v4-.idsig-Datei).
# Aufruf: sign-apk.sh <unsigniert.apk> <signiert.apk>
# Erwartet aus der Umgebung (in CI aus GitHub Secrets, nie aus Dateien im Repository):
#   AETHER_KEYSTORE_FILE      Pfad zur Keystore-Datei (außerhalb des Checkouts)
#   AETHER_KEYSTORE_PASSWORD  Keystore-Passwort
#   AETHER_KEY_ALIAS          Schlüssel-Alias
#   AETHER_KEY_PASSWORD       Schlüssel-Passwort
# Passwörter gehen per env: an apksigner und erscheinen nie in der Kommandozeile.
set -eu
in="$1"; out="$2"
: "${AETHER_KEYSTORE_FILE:?}" "${AETHER_KEYSTORE_PASSWORD:?}" "${AETHER_KEY_ALIAS:?}" "${AETHER_KEY_PASSWORD:?}"
BT="${ANDROID_HOME:?ANDROID_HOME fehlt}/build-tools/36.0.0"
aligned="$out.aligned"
"$BT/zipalign" -f -P 16 4 "$in" "$aligned"
"$BT/apksigner" sign \
    --ks "$AETHER_KEYSTORE_FILE" --ks-pass env:AETHER_KEYSTORE_PASSWORD \
    --ks-key-alias "$AETHER_KEY_ALIAS" --key-pass env:AETHER_KEY_PASSWORD \
    --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false --out "$out" "$aligned"
rm -f "$aligned"
"$BT/apksigner" verify --verbose "$out" | grep -E "^Verified using v[0-9]+ .*: true$"
