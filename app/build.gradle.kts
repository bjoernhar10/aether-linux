plugins {
    id("aether.android.application")
    id("aether.android.compose")
}

android {
    namespace = "org.aetherlinux"

    defaultConfig {
        // Platzhalter bis zur Festlegung (OPEN-ISSUES O-09).
        applicationId = "org.aetherlinux"
        versionCode = 1
        versionName = "0.1.0-phase1"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    packaging {
        jniLibs {
            // Native Programme müssen als Dateien in nativeLibraryDir liegen,
            // damit execve() sie starten kann (W^X, ADR-002). Mit komprimiert
            // in der APK verbleibenden Bibliotheken wäre das nicht der Fall.
            useLegacyPackaging = true
        }
    }

    buildFeatures {
        buildConfig = true
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
        checkDependencies = true
        lintConfig = rootProject.file("lint.xml")
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":runtime:api"))
    implementation(project(":runtime:process"))
    implementation(project(":runtime:proot"))
    implementation(project(":runtime:nativeprobe"))
    implementation(project(":engine:terminal"))
    implementation(project(":engine:desktop"))
    implementation(project(":rootfs"))
    implementation(project(":storage"))
    implementation(project(":instance"))
    implementation(project(":backup"))
    implementation(project(":compat"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.turbine)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
