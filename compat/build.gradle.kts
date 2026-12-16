plugins {
    id("aether.android.library")
}

android {
    namespace = "org.aetherlinux.compat"
}

dependencies {
    api(project(":storage"))
    api(project(":runtime:nativeprobe"))
}
