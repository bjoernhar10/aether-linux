plugins {
    id("aether.android.library")
}

// Termux terminal-view (third_party/termux-terminal, ADR-027): Android-View mit
// Renderer, Textauswahl, Gesten und Tastaturverarbeitung.
val upstream = rootProject.file("third_party/termux-terminal/terminal-view/src/main")

android {
    namespace = "com.termux.view"
    sourceSets {
        getByName("main") {
            java.srcDir(upstream.resolve("java"))
            res.srcDir(upstream.resolve("res"))
            manifest.srcFile(upstream.resolve("AndroidManifest.xml"))
        }
    }
}

dependencies {
    api(project(":engine:terminal-emulator"))
    implementation(libs.androidx.annotation)
}
