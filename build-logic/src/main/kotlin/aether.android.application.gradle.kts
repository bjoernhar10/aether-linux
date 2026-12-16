import com.android.build.api.dsl.ApplicationExtension

plugins {
    id("com.android.application")
}

extensions.configure<ApplicationExtension> {
    compileSdk {
        version = release(catalog.int("compileSdk")) {
            minorApiLevel = catalog.int("compileSdkMinor")
        }
    }
    ndkVersion = catalog.str("ndk")
    defaultConfig {
        minSdk = catalog.int("minSdk")
        targetSdk = catalog.int("targetSdk")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Zielhardware ist ausschließlich AArch64 (ADR-009).
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(JVM_TARGET)
        targetCompatibility = JavaVersion.toVersion(JVM_TARGET)
    }
}

dependencies {
    "testImplementation"(catalog.lib("junit"))
    "testImplementation"(catalog.lib("kotlinx-coroutines-test"))
}
