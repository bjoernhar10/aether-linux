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
