plugins {
    id("aether.jvm.library")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":core:common"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.turbine)
}
