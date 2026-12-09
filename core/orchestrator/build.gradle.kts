plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ai.onecore.core.orchestrator"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":core:vault"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.commons.compress)
    implementation(libs.tukaani.xz)
    implementation(libs.kotlinx.coroutines.android)
}
