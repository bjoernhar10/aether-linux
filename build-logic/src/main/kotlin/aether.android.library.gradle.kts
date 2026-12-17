import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension

plugins {
    id("com.android.library")
}

extensions.configure<LibraryExtension> {
    compileSdk {
        version = release(catalog.int("compileSdk")) {
            minorApiLevel = catalog.int("compileSdkMinor")
        }
    }
    ndkVersion = catalog.str("ndk")
    defaultConfig {
        minSdk = catalog.int("minSdk")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
        // Reproduzierbare native Builds: Absolute Pfade (Checkout, SDK/NDK) landen sonst über
        // __FILE__ und Debug-Infos in den .so-Dateien und verändern deren Build-ID.
        val sdkDir = project.extensions.getByType<LibraryAndroidComponentsExtension>().sdkComponents.sdkDirectory.get().asFile
        val prefixMaps = listOf(
            // comp_dir enthält sonst den CMake-Hash-Ordner, dessen Name von den absoluten Pfaden abhängt.
            "-ffile-compilation-dir=.",
            "-ffile-prefix-map=${rootDir.absolutePath}=.", "-ffile-prefix-map=${sdkDir.absolutePath}=/android-sdk")
        externalNativeBuild.cmake.cFlags += prefixMaps
        externalNativeBuild.cmake.cppFlags += prefixMaps
    }
    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(JVM_TARGET)
        targetCompatibility = JavaVersion.toVersion(JVM_TARGET)
    }
    testOptions {
        unitTests.isReturnDefaultValues = false
    }
}

dependencies {
    "testImplementation"(catalog.lib("junit"))
    "testImplementation"(catalog.lib("kotlinx-coroutines-test"))
}
