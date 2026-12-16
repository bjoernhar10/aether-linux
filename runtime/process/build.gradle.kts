plugins {
    id("aether.jvm.library")
}

dependencies {
    api(project(":runtime:api"))
    testImplementation(libs.turbine)
}
