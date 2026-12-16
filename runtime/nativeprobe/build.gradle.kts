plugins {
    id("aether.android.library")
}

android {
    namespace = "org.aetherlinux.runtime.nativeprobe"
    defaultConfig {
        // Nur AArch64 (ADR-009).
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

dependencies {
    api(project(":runtime:api"))
    api(project(":storage"))
    testImplementation(project(":runtime:process"))
}
