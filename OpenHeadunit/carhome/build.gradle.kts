// CarHome's own screens, built from ../Lancher so both apps share one copy of the code.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.carhome"
    compileSdk = 36
    defaultConfig { minSdk = 29 }
    val shared = rootProject.file("../Lancher/app/src/main")
    sourceSets.getByName("main") {
        java.srcDir("$shared/java")
        res.srcDir("$shared/res")
        assets.srcDir("$shared/assets")
        // Pictures for one's own box only, kept outside the source: -PprivateAssets=<folder>
        providers.gradleProperty("privateAssets").orNull?.let { assets.srcDir(it) }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.12.2")
}
