plugins {
    id("aether.android.library")
}

// Pseudo-Terminal für interaktive Gast-Sitzungen (ADR-024). Einzige JNI-Stelle
// der App: Java/Kotlin kann kein PTY öffnen und keinen Prozess mit
// kontrollierendem Terminal starten.
android {
    namespace = "org.aetherlinux.runtime.pty"
    defaultConfig {
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake { arguments += listOf("-DANDROID_STL=none") }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }
}

dependencies {
    api(project(":runtime:api"))
    implementation(libs.kotlinx.coroutines.core)
}
