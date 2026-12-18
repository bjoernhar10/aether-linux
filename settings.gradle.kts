pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Robolectric-Artefakte (Android-SDK-Jars, je 100–200 MB) über Googles
        // offiziellen Maven-Central-Spiegel: Maven Central begrenzt Downloads
        // dieser Dateien pro IP (HTTP 429), was geteilte CI-IPs trifft.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            content { includeGroup("org.robolectric") }
        }
        mavenCentral()
    }
}

rootProject.name = "aether-linux"

// Android UI
include(":app")
// Gemeinsame Bausteine
include(":core:common")
// Linux Runtime, PRoot, Prozesse, natives Testprogramm
include(":runtime:api")
include(":runtime:process")
include(":runtime:proot")
include(":runtime:nativeprobe")
include(":runtime:gpu")
include(":runtime:prootnative")
include(":runtime:linux")

// Engines
include(":engine:terminal")
include(":engine:terminal-emulator")
include(":engine:terminal-view")
include(":engine:desktop")
// Daten- und Lebenszyklusverwaltung
include(":rootfs")
include(":storage")
include(":instance")
include(":backup")
// Gerätekompatibilität
include(":compat")
