plugins {
    id("aether.jvm.library")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":core:common"))
    api(project(":instance"))
    implementation(project(":rootfs"))
    implementation(libs.commons.compress)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.turbine)
}

tasks.withType<Test>().configureEach {
    // Dateinamen mit Umlauten: wie auf Android UTF-8 für Dateisystempfade erzwingen.
    environment("LC_ALL", "C.UTF-8")
    environment("LANG", "C.UTF-8")
}
