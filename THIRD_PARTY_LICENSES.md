# Lizenzen von Drittanbieter-Komponenten

Aether Linux steht unter der **GNU General Public License v3.0 oder später** ([LICENSE](LICENSE)).
Diese Datei listet alle Fremdkomponenten, die in der App (APK) enthalten sind, mit Lizenz und
Verträglichkeit. Stand: 2026-12-17, geprüft gegen den aufgelösten Release-Klassenpfad
(`./gradlew :app:dependencies --configuration releaseRuntimeClasspath`) und die
Lizenzdateien in `third_party/`.

Die Lizenztexte liegen der APK unter `assets/licenses/` bei (`GPL-3.0.txt`, `GPL-2.0-PRoot.txt`,
`LGPL-3.0-talloc.txt`, `Apache-2.0.txt`, `NOTICE-Apache-Commons.txt`,
`BouncyCastle.txt`, `OFL-1.1-JetBrainsMono.txt`, `Termux-terminal.md`). Ein Unit-Test
(`LicenseAssetsTest`) stellt sicher, dass sie mit den Originalen im Repository übereinstimmen.
Die App zeigt die Liste unter *Einstellungen → Über Aether Linux*.

## Gesamtbewertung

- Alle Komponenten sind freie Software. Es gibt keine proprietären SDKs, keine Analyse-,
  Werbe- oder Crash-Reporting-Bibliotheken.
- **Termux terminal-emulator/-view** steht unter **GPL-3.0-only** und wird in den App-Prozess
  gelinkt. Die App als Ganzes wird deshalb unter **GPL-3.0** verbreitet; der eigene Code bleibt
  GPL-3.0-or-later.
- **PRoot** (GPL-2.0-or-later) ist ein eigenständiges Programm (`libproot.so`), das die App per
  `execve` startet. Es wird nicht in den App-Prozess gelinkt. **talloc** (LGPL-3.0-or-later) ist
  statisch in PRoot gelinkt; LGPLv3 ist mit „GPLv2 oder später“ verträglich, das kombinierte
  Programm wird damit unter GPLv3 verbreitet. Der vollständige Quelltext liegt in
  `third_party/` (Herkunft und Patches: [third_party/README.md](third_party/README.md)).
- **Apache-2.0** (AndroidX, Compose, Kotlin, kotlinx, Apache Commons, jspecify, JetBrains
  Annotations) ist mit GPLv3 verträglich, nicht aber mit GPLv2-only (kommt hier nicht vor).
  Das Android-Gradle-Plugin entfernt `META-INF/LICENSE*`/`NOTICE*` der Bibliotheken beim Packen
  teilweise. Deshalb liegen der Apache-2.0-Text und die NOTICE-Dateien der vier Apache-Commons-
  Bibliotheken (Compress, IO, Codec, Lang) gesammelt in `assets/licenses`. Die übrigen
  Apache-2.0-Bibliotheken enthalten keine NOTICE-Datei (geprüft in den JAR/AAR-Dateien).
- **Bouncy Castle** steht unter einer MIT-Lizenz („Bouncy Castle Licence“) und ist GPL-verträglich.
- **JetBrains Mono Nerd Font** steht unter SIL OFL 1.1. Die Bündelung mit Software ist erlaubt,
  der Lizenztext liegt bei, die Schrift wird nicht einzeln verkauft.
- Nicht Teil der APK, aber zur Laufzeit geladen: das **Arch-Linux-ARM-RootFS** und Pakete, die
  der Nutzer installiert. Sie kommen von den Arch-Linux-ARM-Servern und tragen ihre eigenen
  Lizenzen (`/usr/share/licenses` im Gast). Aether Linux verbreitet sie nicht.

## Lizenzverträglichkeit der Kernkomponenten

Geprüft am 2026-12-17 für die Veröffentlichung auf GitHub. Ergebnis: **verträglich**, die APK
wird als Ganzes unter **GPL-3.0** verbreitet, der eigene Code steht unter GPL-3.0-or-later.

| Komponente | Lizenz | Art der Einbindung | Bewertung |
|---|---|---|---|
| PRoot | GPL-2.0-or-later (76 Quelldateien tragen den „or any later version“-Hinweis; Dateien ohne Kopf fallen unter `COPYING` des Projekts; eigener Patch `loopback_bind.c` ebenfalls GPL-2.0-or-later) | eigenständiges Programm (`libproot.so`), per `execve` gestartet, kein Linken in den App-Prozess | verträglich; selbst als ein Werk betrachtet erlaubt „or later“ die Verbreitung unter GPLv3 |
| talloc | LGPL-3.0-or-later | statisch in PRoot gelinkt | verträglich; PRoot + talloc werden unter GPLv3 verbreitet |
| Terminal-Engine (Termux `terminal-emulator`/`terminal-view`) | GPL-3.0-only, Teile Apache-2.0 | in den App-Prozess gelinkt (Java + `libtermux.so`) | verträglich mit GPL-3.0-or-later; bestimmt, dass die APK unter GPL-3.0 (nicht „or later“) verbreitet wird. Apache-2.0 ist mit GPLv3 verträglich |
| VNC-Client (`engine/desktop/vnc`) | GPL-3.0-or-later (eigener Code) | eigene Implementierung nach RFC 6143 (RFB 3.8: Raw, CopyRect, ZRLE, VNC-Authentifizierung); **kein Code aus TigerVNC oder anderen VNC-Projekten**. DES für die VNC-Authentifizierung kommt aus Bouncy Castle (MIT), ZRLE-Daten werden mit `java.util.zip` entpackt | verträglich |
| TigerVNC (`Xvnc`), Openbox, tint2, KDE-Anwendungen | GPL-2.0-or-later bzw. jeweilige Lizenzen | **nicht in der APK**: werden auf Wunsch des Nutzers mit pacman aus den Arch-Linux-ARM-Paketquellen im Gast installiert; die App spricht mit `Xvnc` nur über das RFB-Protokoll auf einem Unix-Socket | keine Verbreitung durch Aether Linux, keine Lizenzpflichten für die APK |

Pflichten bei der Verbreitung (GPLv3 §§ 4–6):

- Lizenztexte und Hinweise liegen der APK bei (`assets/licenses`, Anzeige unter *Einstellungen →
  Über Aether Linux*) und dem Repository (`LICENSE`, `third_party/*/`).
- **Vollständiger Quelltext**: Jede Veröffentlichung hat einen Git-Tag; GitHub stellt zum Release
  das Quellarchiv des Tags bereit. Es enthält den eigenen Code, die Build-Skripte und den
  vollständigen Quelltext von PRoot, talloc und der Termux-Terminal-Engine samt Patches in
  `third_party/` (keine Submodule, nichts wird beim Bauen nachgeladen außer Maven-Bibliotheken
  aus Maven Central/Google mit Apache-2.0- bzw. MIT-Lizenz und dem SDK/NDK).
- Änderungen an Fremdcode sind gekennzeichnet (PRoot: Tabelle in `third_party/README.md`,
  `third_party/termux-terminal/PATCHES.md`).
- Die Release-Signatur ist kein Hindernis im Sinne von GPLv3 § 6 („Installation Information“):
  Android erlaubt die Installation selbst gebauter, selbst signierter APKs; die Bauanleitung
  steht in [CONTRIBUTING.md](CONTRIBUTING.md).

## Quellcode-Komponenten (`third_party/`)

| Komponente | Version | Lizenz | Verwendung |
|---|---|---|---|
| PRoot (Termux-Fork) | Commit `313522956f1b189a231ae26e06b345c323eb8f44` | GPL-2.0-or-later | eigenes Programm `libproot.so` + `libproot-loader.so`, mit Patches 0001/0002 |
| talloc (Samba) | 2.4.2 | LGPL-3.0-or-later | statisch in `libproot.so` |
| Termux `terminal-emulator`, `terminal-view` | Commit `29e2f153cbc2434c7a448b16125cd800889ccf15` | GPL-3.0-only; Teile aus „Terminal Emulator for Android“ unter Apache-2.0 | Terminal-Engine (Java + `libtermux.so`), siehe `third_party/termux-terminal/PATCHES.md` |
| JetBrains Mono Nerd Font Mono | nerd-fonts v3.5.1 | OFL-1.1 | Terminal-Schrift |
| aether-probe (`tools/probe`) | eigenes Programm | GPL-3.0-or-later | `libaetherprobe.so` |
| VNC-Client (`engine/desktop/vnc`) | eigener Code nach RFC 6143 | GPL-3.0-or-later | Desktop-Anzeige; kein TigerVNC-Code |

## Bibliotheken im Release-Build (Maven)

Lizenzen aus den POM-Dateien der aufgelösten Versionen; bei fehlender Angabe im POM aus dem
Eltern-POM (vermerkt). BOM-Artefakte (nur Versionslisten, kein Code) sind weggelassen.

| Gruppe | Artefakte (Version) | Lizenz |
|---|---|---|
| `androidx.activity` | activity 1.13.0, activity-compose 1.13.0, activity-ktx 1.13.0 | Apache-2.0 |
| `androidx.annotation` | annotation 1.11.0, annotation-experimental 1.4.1, annotation-jvm 1.11.0 | Apache-2.0 |
| `androidx.arch.core` | core-common 2.2.0, core-runtime 2.2.0 | Apache-2.0 |
| `androidx.autofill` | autofill 1.0.0 | Apache-2.0 |
| `androidx.collection` | collection 1.6.0, collection-jvm 1.6.0, collection-ktx 1.6.0 | Apache-2.0 |
| `androidx.compose.animation` | animation 1.13.1, animation-android 1.13.1, animation-core 1.13.1, animation-core-android 1.13.1 | Apache-2.0 |
| `androidx.compose.foundation` | foundation 1.13.1, foundation-android 1.13.1, foundation-layout 1.13.1, foundation-layout-android 1.13.1 | Apache-2.0 |
| `androidx.compose.material` | material-icons-core 1.7.8, material-icons-core-android 1.7.8, material-ripple 1.13.1, material-ripple-android 1.13.1 | Apache-2.0 |
| `androidx.compose.material3` | material3 1.5.0, material3-android 1.5.0, material3-ripple 1.5.0, material3-ripple-android 1.5.0 | Apache-2.0 |
| `androidx.compose.runtime` | runtime 1.13.1, runtime-android 1.13.1, runtime-annotation 1.13.1, runtime-annotation-android 1.13.1, runtime-retain 1.13.1, runtime-retain-android 1.13.1, runtime-saveable 1.13.1, runtime-saveable-android 1.13.1 | Apache-2.0 |
| `androidx.compose.ui` | ui 1.13.1, ui-android 1.13.1, ui-geometry 1.13.1, ui-geometry-android 1.13.1, ui-graphics 1.13.1, ui-graphics-android 1.13.1, ui-text 1.13.1, ui-text-android 1.13.1, ui-tooling-preview 1.13.1, ui-tooling-preview-android 1.13.1, ui-unit 1.13.1, ui-unit-android 1.13.1, ui-util 1.13.1, ui-util-android 1.13.1 | Apache-2.0 |
| `androidx.concurrent` | concurrent-futures 1.1.0 | Apache-2.0 |
| `androidx.core` | core 1.19.1, core-ktx 1.19.1, core-viewtree 1.0.0 | Apache-2.0 |
| `androidx.customview` | customview-poolingcontainer 1.0.0 | Apache-2.0 |
| `androidx.emoji2` | emoji2 1.7.0 | Apache-2.0 |
| `androidx.graphics` | graphics-path 1.1.0, graphics-shapes 1.0.1, graphics-shapes-android 1.0.1 | Apache-2.0 |
| `androidx.interpolator` | interpolator 1.0.0 | Apache-2.0 |
| `androidx.lifecycle` | lifecycle-common 2.11.1, lifecycle-common-java8 2.11.1, lifecycle-common-jvm 2.11.1, lifecycle-livedata-core 2.11.1, lifecycle-process 2.11.1, lifecycle-runtime 2.11.1, lifecycle-runtime-android 2.11.1, lifecycle-runtime-compose 2.11.1, lifecycle-runtime-compose-android 2.11.1, lifecycle-runtime-ktx 2.11.1, lifecycle-runtime-ktx-android 2.11.1, lifecycle-viewmodel 2.11.1, lifecycle-viewmodel-android 2.11.1, lifecycle-viewmodel-compose 2.11.1, lifecycle-viewmodel-compose-android 2.11.1, lifecycle-viewmodel-ktx 2.11.1, lifecycle-viewmodel-savedstate 2.11.1, lifecycle-viewmodel-savedstate-android 2.11.1 | Apache-2.0 |
| `androidx.navigationevent` | navigationevent 1.1.0, navigationevent-android 1.1.0, navigationevent-compose 1.1.0, navigationevent-compose-android 1.1.0 | Apache-2.0 |
| `androidx.profileinstaller` | profileinstaller 1.4.0 | Apache-2.0 |
| `androidx.savedstate` | savedstate 1.5.0, savedstate-android 1.5.0, savedstate-compose 1.5.0, savedstate-compose-android 1.5.0, savedstate-ktx 1.5.0 | Apache-2.0 |
| `androidx.startup` | startup-runtime 1.1.1 | Apache-2.0 |
| `androidx.tracing` | tracing 1.2.0 | Apache-2.0 |
| `androidx.versionedparcelable` | versionedparcelable 1.1.1 | Apache-2.0 |
| `androidx.window` | window 1.5.0, window-core 1.5.0, window-core-android 1.5.0 | Apache-2.0 |
| `com.google.guava` | listenablefuture 1.0 | Apache-2.0 (über guava-parent) |
| `commons-codec` | commons-codec 1.19.0 | Apache-2.0 (über commons-parent) |
| `commons-io` | commons-io 2.20.0 | Apache-2.0 (über commons-parent) |
| `org.apache.commons` | commons-compress 1.28.0, commons-lang3 3.18.0 | Apache-2.0 (über commons-parent) |
| `org.bouncycastle` | bcprov-jdk18on 1.87, bcutil-jdk18on 1.87 | MIT (Bouncy Castle Licence) |
| `org.bouncycastle` | bcpg-jdk18on 1.87 | MIT (Bouncy Castle Licence); Teile Apache-2.0 |
| `org.jetbrains` | annotations 23.0.0 | Apache-2.0 |
| `org.jetbrains.kotlin` | kotlin-stdlib 2.5.0, kotlin-stdlib-common 2.5.0 | Apache-2.0 |
| `org.jetbrains.kotlinx` | kotlinx-coroutines-android 1.11.0, kotlinx-coroutines-core 1.11.0, kotlinx-coroutines-core-jvm 1.11.0, kotlinx-serialization-core 1.13.0, kotlinx-serialization-core-jvm 1.13.0, kotlinx-serialization-json 1.13.0, kotlinx-serialization-json-jvm 1.13.0 | Apache-2.0 |
| `org.jspecify` | jspecify 1.0.0 | Apache-2.0 |

## Nur zum Bauen und Testen (nicht in der APK)

Android Gradle Plugin, Kotlin-Compiler und -Plugins, JUnit 4 (EPL-1.0), Turbine (Apache-2.0),
Robolectric (MIT), AndroidX Test (Apache-2.0), Compose UI Test (Apache-2.0),
`kotlinx-coroutines-test` (Apache-2.0), das Android-NDK (Clang/LLVM: Apache-2.0 mit
LLVM-Ausnahme) und CMake (BSD-3-Clause). Sie werden nicht mit der App verbreitet.

## Pflege

Bei jeder Abhängigkeitsänderung diese Liste neu erzeugen: aufgelöste Abhängigkeiten mit dem
obigen Gradle-Befehl, Lizenzen aus den POM-Dateien. Neue Fremdkomponenten mit einer nicht
GPLv3-verträglichen Lizenz (z. B. GPL-2.0-only, EPL ohne Sekundärlizenz, proprietär) dürfen
nicht aufgenommen werden.
