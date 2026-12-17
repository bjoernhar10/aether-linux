# Contributing to Aether Linux

Thanks for your interest. Aether Linux is a GPL-3.0-or-later Android app; by contributing you
agree that your contribution is licensed under the same terms.

The project documentation in `docs/`, `ARCHITECTURE.md`, `ROADMAP.md`, `SECURITY.md` and
`TESTING.md` is in German; issues and pull requests in English or German are both welcome.

## Ground rules

- **No telemetry, ads, tracking or cloud dependencies.** No analytics, crash-reporting or ad SDKs.
- **No root, no ADB, no Termux dependency**, and no workarounds that bypass Android security
  mechanisms.
- **Be honest about limits.** Do not fake support for systemd, Docker, kernel modules or the
  Plasma shell, and do not present simulated data as measurements. Values the app cannot obtain
  from Android are not shown.
- **Nothing destructive without confirmation** inside the app.
- **No secrets in the repository**: no keystores, passwords, tokens or API keys, not even for
  tests. `.gitignore` excludes the usual file types; release signing happens only in CI with
  GitHub Secrets (see [Releases](#releases)).
- New third-party code must have a GPLv3-compatible license and be added to
  [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) (and its license text to
  `app/src/main/assets/licenses/`).
- Larger design decisions get an ADR in [docs/DECISIONS.md](docs/DECISIONS.md).

## Local development

Requirements:

| Tool | Version |
|---|---|
| JDK | 21 (Temurin is used in CI) |
| Android SDK | `platforms;android-37.2`, `build-tools;36.0.0` |
| Android NDK | `ndk;30.0.16248370` |
| CMake | `cmake;4.1.2` (from the SDK) |
| Gradle | via the wrapper (`./gradlew`, version and checksum pinned in `gradle/wrapper/gradle-wrapper.properties`) |

Install the SDK packages (needs `ANDROID_HOME` and the SDK command-line tools):

```sh
tools/release/install-sdk-packages.sh
```

Point Gradle to the SDK with `ANDROID_HOME` or `sdk.dir=/path/to/sdk` in `local.properties`
(ignored by git). Android Studio works too: open the repository root.

Only `arm64-v8a` is built. There is no x86 emulator image that can run the app; device tests
need a real ARM64 device or an ARM64 emulator on ARM hardware.

## Build

```sh
./gradlew assembleDebug                 # debug APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease               # unsigned release APK: app/build/outputs/apk/release/app-release-unsigned.apk
./gradlew test                          # all JVM unit tests
./gradlew lint                          # Android Lint
./gradlew assembleDebugAndroidTest      # build instrumentation tests
./gradlew connectedDebugAndroidTest     # run them on a connected ARM64 device
```

Install a debug build on a device with `adb install app/build/outputs/apk/debug/app-debug.apk`
(ADB is only a development tool; the app itself never needs it).

Further checks that CI also runs:

```sh
make -C tools/probe test-host test-aarch64     # native probe (needs gcc-aarch64-linux-gnu, qemu-user-static)
```

The full runtime end-to-end test on a Linux host (real Arch Linux ARM rootfs under qemu-user,
several GB of downloads) is described in [tools/runtime-e2e/README.md](tools/runtime-e2e/README.md).

## Before you open a pull request

1. `./gradlew test lint assembleDebug` passes.
2. New non-trivial logic has a unit test.
3. User-visible behaviour is documented (README, [docs/USER-GUIDE.md](docs/USER-GUIDE.md)) and
   noted under *Unreleased* in [CHANGELOG.md](CHANGELOG.md).
4. Tests you could not run (for example on a device) are named in the pull request.

Every push and pull request runs the **Android** workflow (`.github/workflows/android.yml`):
unit tests, lint, debug and unsigned release APK (arm64-v8a), instrumentation test APK, native
probe, host PRoot smoke test, plus the APKs with `SHA256SUMS` as build artifacts.

## Reproducible builds

Two builds of the same commit produce byte-identical unsigned release APKs, independent of the
checkout path and the SDK location:

- native code is compiled with `-ffile-prefix-map` and `-ffile-compilation-dir=.`, so no
  absolute paths end up in the `.so` files or their build IDs
  (`build-logic/src/main/kotlin/aether.android.library.gradle.kts`);
- the encrypted Google dependency block is disabled (`dependenciesInfo` in `app/build.gradle.kts`);
- the Gradle distribution is pinned with a SHA-256 checksum, dependencies with exact versions in
  `gradle/libs.versions.toml`, and CI actions by commit SHA.

`META-INF/version-control-info.textproto` contains the git commit, so build from a git checkout
of the tag. To compare your build with a published APK (signatures are ignored):

```sh
git clone --branch vX.Y.Z https://github.com/bjoernhar10/aether-linux.git && cd aether-linux
./gradlew assembleRelease
tools/release/compare-apks.sh app/build/outputs/apk/release/app-release-unsigned.apk \
    /path/to/aether-linux-vX.Y.Z-arm64-v8a.apk
```

The toolchain must match (JDK 21, the SDK/NDK/CMake versions above, Linux x86-64).

## Releases

Releases are made only by the maintainer:

1. Set `versionCode` and `versionName` in `app/build.gradle.kts`, move the *Unreleased* entries
   in `CHANGELOG.md` to a section `## [X.Y.Z] – YYYY-MM-DD`.
2. Tag the commit `vX.Y.Z` and push the tag.
3. The **Release** workflow (`.github/workflows/release.yml`) checks that the tag matches
   `versionName`, runs tests and lint, builds the release APK without build cache, signs it if
   the signing secrets are set, writes `SHA256SUMS` and creates a **draft** release. It never
   publishes; the maintainer reviews the draft and publishes it by hand.

Signing secrets (repository settings → Secrets and variables → Actions):

| Secret | Content |
|---|---|
| `AETHER_KEYSTORE_BASE64` | the release keystore, base64-encoded (`base64 -w0 release.keystore`) |
| `AETHER_KEYSTORE_PASSWORD` | keystore password |
| `AETHER_KEY_ALIAS` | key alias |
| `AETHER_KEY_PASSWORD` | key password |

Without them the draft contains only the unsigned APK. The keystore is decoded to the runner's
temporary directory only for the signing step and deleted afterwards; passwords reach
`apksigner` through environment variables, never on the command line. Keep an offline backup of
the keystore: a lost key means users cannot update.

## Reporting bugs and security issues

Bugs: open an issue with device, Android version, app version and the self-test output.
Security vulnerabilities: please report them privately, see [SECURITY.md](SECURITY.md).
