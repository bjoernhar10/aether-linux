import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.toVersion(JVM_TARGET)
    targetCompatibility = JavaVersion.toVersion(JVM_TARGET)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.fromTarget(JVM_TARGET.toString()))
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    "testImplementation"(catalog.lib("junit"))
    "testImplementation"(catalog.lib("kotlinx-coroutines-test"))
}
