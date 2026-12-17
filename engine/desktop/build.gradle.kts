import java.time.Duration

plugins {
    id("aether.jvm.library")
}

dependencies {
    api(project(":core:common"))
    api(project(":runtime:linux"))
    implementation(libs.kotlinx.coroutines.core)
    // DES für die VNC-Authentifizierung (leichtgewichtige API, kein JCA-Provider nötig)
    implementation(libs.bouncycastle.bcprov)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(project(":runtime:process"))
    testImplementation(project(":rootfs"))
}

// Ende-zu-Ende- und Diagnose-Tests (nur mit -Paether.e2e.* / -Paether.vnc.probe, siehe tools/runtime-e2e).
tasks.withType<Test>().configureEach {
    listOf("dir", "proot", "loader", "qemu", "cabundle", "screenshot").forEach { key ->
        providers.gradleProperty("aether.e2e.$key").orNull?.let { systemProperty("aether.e2e.$key", it) }
    }
    listOf("probe", "encodings", "delay").forEach { key ->
        providers.gradleProperty("aether.vnc.$key").orNull?.let { systemProperty("aether.vnc.$key", it) }
    }
    if (providers.gradleProperty("aether.e2e.dir").isPresent) timeout.set(Duration.ofHours(2))
}
