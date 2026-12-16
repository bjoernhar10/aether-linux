import java.time.Duration

plugins {
    id("aether.android.library")
}

// Aether-Anbindung an die Termux-Terminal-Engine (ADR-027): Sitzungs-
// Lebenszyklus über ein echtes PTY, Tastenkürzel, Einstellungen.
android {
    namespace = "org.aetherlinux.engine.terminal"
    testOptions {
        // TerminalEmulator protokolliert über android.util.Log (JVM-Attrappe).
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    api(project(":core:common"))
    api(project(":runtime:api"))
    api(project(":engine:terminal-view"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(project(":runtime:linux"))
    testImplementation(project(":runtime:process"))
}

// Ende-zu-Ende-Test (nur mit -Paether.e2e.dir, siehe tools/runtime-e2e):
// termux.c wird für den Host gebaut, damit derselbe PTY-Code wie in der App
// die echten Gast-Programme (bash, htop, tmux, nvim …) im Arch-RootFS startet.
val e2eKeys = listOf("dir", "proot", "loader", "qemu", "cabundle")
val hostJniDir = layout.buildDirectory.dir("host-jni")
val buildHostTermuxJni by tasks.registering(Exec::class) {
    val source = rootProject.file("third_party/termux-terminal/terminal-emulator/src/main/jni/termux.c")
    val javaHome = File(System.getProperty("java.home"))
    val output = hostJniDir.map { it.file("libtermux.so") }
    inputs.file(source)
    outputs.file(output)
    doFirst { output.get().asFile.parentFile.mkdirs() }
    commandLine(
        "cc", "-shared", "-fPIC", "-O2", "-std=c11", "-D_GNU_SOURCE", "-Wall", "-Wextra", "-Werror",
        "-I${javaHome.resolve("include")}", "-I${javaHome.resolve("include/linux")}",
        source.path, "-o", output.get().asFile.path,
    )
}
tasks.withType<Test>().configureEach {
    e2eKeys.forEach { key ->
        providers.gradleProperty("aether.e2e.$key").orNull?.let { systemProperty("aether.e2e.$key", it) }
    }
    if (providers.gradleProperty("aether.e2e.dir").isPresent) {
        dependsOn(buildHostTermuxJni)
        systemProperty("java.library.path", hostJniDir.get().asFile.path)
        // TerminalSession-Logik: int-FD in java.io.FileDescriptor einsetzen.
        jvmArgs("--add-opens=java.base/java.io=ALL-UNNAMED")
        timeout.set(Duration.ofHours(1))
    }
}
