plugins {
    id("aether.jvm.library")
}

dependencies {
    api(project(":core:common"))
    implementation(libs.commons.compress)
    implementation(libs.bouncycastle.bcpg)
    implementation(libs.bouncycastle.bcprov)
}
