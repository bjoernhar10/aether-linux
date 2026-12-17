import java.time.Duration

plugins {
    id("aether.jvm.library")
    alias(libs.plugins.kotlin.serialization)
}

// Linux Runtime: Orchestrierung einer Instanz (RootFS + PRoot + Prozesse):
// Ersteinrichtung, Benutzer, Paketverwaltung, Selbsttest.
dependencies {
    api(project(":runtime:api"))
    api(project(":runtime:proot"))
    api(project(":rootfs"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(project(":runtime:process"))
    testImplementation(project(":backup"))
}

// End-to-End-Test gegen ein echtes Arch-Linux-ARM-RootFS (nur auf Anfrage):
//   ./gradlew :runtime:linux:test --tests '*EndToEnd*' -Paether.e2e.dir=/pfad ...
// Siehe tools/runtime-e2e/README.md.
tasks.withType<Test>().configureEach {
    listOf("dir", "proot", "loader", "qemu", "cabundle", "fullUpgrade", "devtools", "dnsHost", "profile").forEach { key ->
        providers.gradleProperty("aether.e2e.$key").orNull?.let { systemProperty("aether.e2e.$key", it) }
    }
    if (providers.gradleProperty("aether.e2e.dir").isPresent) {
        timeout.set(Duration.ofHours(6))
        testLogging { showStandardStreams = true }
        outputs.upToDateWhen { false }
    }
}
