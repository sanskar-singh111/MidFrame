plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The release key, as in the app: only android/release.sh sets these two, for one build.
val releaseKey = providers.environmentVariable("MIDFRAME_KEYSTORE").orNull
val releasePassword = providers.environmentVariable("MIDFRAME_KEYSTORE_PASSWORD").orNull

android {
    namespace = "com.midframe.testgame"
    compileSdk = 35
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.midframe.testgame"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_static" } }
    }
    signingConfigs {
        if (releaseKey != null) create("release") {
            storeFile = file(releaseKey)
            storePassword = releasePassword ?: error("MIDFRAME_KEYSTORE is set but MIDFRAME_KEYSTORE_PASSWORD is not")
            keyAlias = "midframe"
            keyPassword = releasePassword
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.getByName(if (releaseKey == null) "debug" else "release") }
        // For touch.py. Installs next to the released test game, which has another signature.
        create("fingers") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".fingers"
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    // The engine's shaders, from where the engine keeps them.
    sourceSets["main"].assets.srcDirs("../../engine/shaders")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
