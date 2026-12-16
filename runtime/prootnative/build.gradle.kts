plugins {
    id("aether.android.library")
}

// Baut PRoot, den PRoot-Loader und talloc aus third_party/ mit dem NDK
// (ADR-017). Das Modul enthält keinen Kotlin-Code: es liefert nur die beiden
// Executables libproot.so und libproot-loader.so an die App.
android {
    namespace = "org.aetherlinux.runtime.prootnative"
    defaultConfig {
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=none")
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }
}
