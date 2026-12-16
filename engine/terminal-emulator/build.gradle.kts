plugins {
    id("aether.android.library")
}

// Termux terminal-emulator (third_party/termux-terminal, ADR-027): VT/xterm-
// Emulation (Java) und die PTY-Anbindung termux.c → libtermux.so.
// Quelltext bleibt unverändert in third_party; dieses Modul baut ihn nur.
val upstream = rootProject.file("third_party/termux-terminal/terminal-emulator/src")

android {
    namespace = "com.termux.terminal"
    defaultConfig {
        ndk { abiFilters += "arm64-v8a" }
    }
    sourceSets {
        getByName("main") {
            java.srcDir(upstream.resolve("main/java"))
            manifest.srcFile(upstream.resolve("main/AndroidManifest.xml"))
        }
        getByName("test") {
            java.srcDir(upstream.resolve("test/java"))
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }
    testOptions {
        // Die Upstream-Tests laufen auf der JVM gegen android.jar-Attrappen (Log, Base64).
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.annotation)
}
