plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "ai.onecore.app"
    compileSdk = 35

    val localVersionCode = runCatching {
        providers.exec {
            workingDir = rootProject.projectDir
            commandLine("git", "rev-list", "--count", "HEAD")
        }.standardOutput.asText.get().trim().toInt()
    }.getOrDefault(1)
    val envVersionCode = System.getenv("VERSION_CODE")?.toIntOrNull()
        ?: System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
    val computedVersionCode = maxOf(envVersionCode ?: 0, localVersionCode).coerceAtLeast(3)

    defaultConfig {
        applicationId = "ai.tuntun.app"
        minSdk = 26
        // OpenCode runs a glibc binary from app data; Android 10+ (targetSdk 29+)
        // blocks executing files in the app home (W^X), which breaks the engine.
        // The app is distributed as a direct APK, not via Play Store, so 28 is kept.
        targetSdk = 28
        versionCode = computedVersionCode
        versionName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "0.2.0"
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
        create("release") {
            val ks = System.getenv("RELEASE_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }?.let { file(it) }
                ?: file("release.jks")
            if (ks.exists()) {
                storeFile = ks
                storePassword = System.getenv("RELEASE_STORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: "tuntun"
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }

    val hasReleaseKey = System.getenv("RELEASE_KEYSTORE_PATH")?.let { file(it).exists() } ?: file("release.jks").exists()

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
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

    packaging {
        // The Go bridge .so is executed directly, so it must be extracted from the APK.
        jniLibs {
            useLegacyPackaging = true
        }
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
