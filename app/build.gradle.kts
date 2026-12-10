plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "ai.onecore.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ai.onecore.app"
        minSdk = 26
        targetSdk = 28
        versionCode = 2
        versionName = "0.1.1"
        ndk { abiFilters += listOf("arm64-v8a") }
        val startioAppId = System.getenv("STARTIO_APP_ID")?.takeIf { it.isNotBlank() }
            ?: "211784580"
        buildConfigField("String", "STARTIO_APP_ID", "\"$startioAppId\"")
        val admobAppId = System.getenv("ADMOB_APP_ID")?.takeIf { it.isNotBlank() }
            ?: "ca-app-pub-6688713685064102~1369516748"
        val admobNativeUnitId = System.getenv("ADMOB_NATIVE_UNIT_ID")?.takeIf { it.isNotBlank() }
            ?: "ca-app-pub-6688713685064102/2358612475"
        val admobBannerUnitId = System.getenv("ADMOB_BANNER_UNIT_ID")?.takeIf { it.isNotBlank() }
            ?: "ca-app-pub-6688713685064102/2987946671"
        buildConfigField("String", "ADMOB_APP_ID", "\"$admobAppId\"")
        buildConfigField("String", "ADMOB_NATIVE_UNIT_ID", "\"$admobNativeUnitId\"")
        buildConfigField("String", "ADMOB_BANNER_UNIT_ID", "\"$admobBannerUnitId\"")
        manifestPlaceholders["admobAppId"] = admobAppId
    }

    signingConfigs {
        getByName("debug") {
            val devKeystore = file("debug.jks")
            if (devKeystore.exists()) {
                storeFile = devKeystore
                storePassword = "onecore123"
                keyAlias = "onecore"
                keyPassword = "onecore123"
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            applicationIdSuffix = ".dev"
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        disable += setOf("ExpiredTargetSdkVersion")
        abortOnError = false
    }
}

dependencies {
    implementation(project(":core:design"))
    implementation(project(":core:vault"))
    implementation(project(":core:orchestrator"))
    implementation(project(":feature:chat"))
    implementation(project(":feature:browser"))
    implementation(project(":feature:terminal"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.startio.sdk)
    implementation(libs.play.services.ads)
}

val buildOneCoreBridge by tasks.registering(Exec::class) {
    val bridgeDir = rootProject.file("bridge")
    val outSo = file("src/main/jniLibs/arm64-v8a/libonecore_bridge.so")
    inputs.dir(bridgeDir)
    outputs.file(outSo)
    doFirst { outSo.parentFile.mkdirs() }
    workingDir = bridgeDir
    environment("GOOS", "android")
    environment("GOARCH", "arm64")
    environment("CGO_ENABLED", "0")
    commandLine("go", "build", "-ldflags=-s -w", "-o", outSo.absolutePath, "main.go")
}

tasks.named("preBuild") {
    dependsOn(buildOneCoreBridge)
}
