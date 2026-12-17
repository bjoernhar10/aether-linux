#!/bin/sh
# Installiert genau die SDK-Pakete, mit denen das Projekt gebaut wird (CI und lokal).
set -eu
SDKMANAGER="${ANDROID_HOME:?ANDROID_HOME fehlt}/cmdline-tools/latest/bin/sdkmanager"
yes | "$SDKMANAGER" --licenses > /dev/null || true
"$SDKMANAGER" "platforms;android-37.2" "build-tools;36.0.0" "ndk;30.0.16248370" "cmake;4.1.2"
