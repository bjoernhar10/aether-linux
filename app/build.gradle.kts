plugins {
    id("aether.android.application")
    id("aether.android.compose")
}

android {
    namespace = "org.aetherlinux"

    defaultConfig {
        // Platzhalter bis zur Festlegung (OPEN-ISSUES O-09).
        applicationId = "org.aetherlinux"
        versionCode = 2
        versionName = "0.2.0-phase2"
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
        resources {
            // bcprov/bcpg/bcutil enthalten dieselbe BouncyCastle-Lizenzdatei.
            pickFirsts += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md")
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
    implementation(project(":runtime:prootnative"))
    implementation(project(":runtime:linux"))
    implementation(project(":engine:terminal-view"))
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
