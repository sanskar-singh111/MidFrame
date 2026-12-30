plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The release key is never part of the repo. android/release.sh sets these two for one build.
// Without them the release build is signed with the debug key, so everyone can build and install it.
val releaseKey = providers.environmentVariable("MIDFRAME_KEYSTORE").orNull
val releasePassword = providers.environmentVariable("MIDFRAME_KEYSTORE_PASSWORD").orNull

android {
    namespace = "com.midframe.app"
    compileSdk = 35
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.midframe.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "1.0"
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
        release {
            if (releaseKey == null) logger.warn("No release key: the release build gets the debug key. Fine for your own phone, not for publishing.")
            signingConfig = signingConfigs.getByName(if (releaseKey == null) "debug" else "release")
        }
        // A separate app that checks if live mode could work on a phone, see docs/LIVE_MODE.md.
        // Its screen, services, overlay, capture and permissions are in src/livetest and in no other build.
        create("livetest") {
            initWith(getByName("release"))
            applicationIdSuffix = ".livetest"
            signingConfig = signingConfigs.getByName("debug")
            externalNativeBuild { cmake { arguments += "-DMIDFRAME_LIVETEST=ON" } }
        }
        // A separate app that shows a game on a virtual display behind MidFrame, see docs/GAME_WINDOW.md. Signed like the release build.
        // It needs a helper with the rights of the USB shell, which Shizuku starts, or a computer. No other build has Shizuku.
        create("gamewindow") {
            initWith(getByName("release"))
            applicationIdSuffix = ".gamewindow"
            externalNativeBuild { cmake { arguments += listOf("-DMIDFRAME_LIVETEST=ON", "-DMIDFRAME_GAMEWINDOW=ON") } }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    // The shaders are read from where the engine and the bench keep them.
    for (test in listOf("livetest", "gamewindow")) sourceSets.getByName(test).java.srcDir("src/framecode/kotlin")
    sourceSets.getByName("gamewindow").java.srcDir("../shell")
    sourceSets["main"].assets.srcDirs("../../engine/shaders", "../../bench/shaders")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

androidComponents {
    beforeVariants(selector().withBuildType("gamewindow")) { it.minSdk = 34 }  // the hidden parts it uses are not older
    // It has a version of its own, apart from the app.
    onVariants(selector().withBuildType("gamewindow")) { variant ->
        variant.outputs.forEach { it.versionCode.set(4); it.versionName.set("1.2.1") }
    }
}

dependencies {
    "gamewindowImplementation"("dev.rikka.shizuku:api:13.1.5")
    "gamewindowImplementation"("dev.rikka.shizuku:provider:13.1.5")
}
