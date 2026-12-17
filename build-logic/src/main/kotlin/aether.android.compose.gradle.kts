import com.android.build.api.dsl.CommonExtension

plugins {
    id("org.jetbrains.kotlin.plugin.compose")
}

extensions.configure(CommonExtension::class.java) {
    buildFeatures.compose = true
}

dependencies {
    val bom = platform(catalog.lib("androidx-compose-bom"))
    "implementation"(bom)
    "androidTestImplementation"(bom)
    "testImplementation"(bom)
    "implementation"(catalog.lib("androidx-compose-ui"))
    "implementation"(catalog.lib("androidx-compose-ui-tooling-preview"))
    "implementation"(catalog.lib("androidx-compose-material3"))
    "debugImplementation"(catalog.lib("androidx-compose-ui-tooling"))
}
