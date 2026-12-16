plugins {
    id("aether.android.library")
}

android {
    namespace = "org.aetherlinux.storage"
}

dependencies {
    api(project(":core:common"))
}
