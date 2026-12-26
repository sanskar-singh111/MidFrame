plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// A small test app for one question: can Shizuku do what the USB helper of the game window does? See docs/GAME_WINDOW.md, step 5a.
// It is never released, and the other apps have none of it.
android {
    namespace = "com.midframe.gate"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.midframe.gate"
        minSdk = 34
        targetSdk = 35
        versionCode = 3
        versionName = "3"
    }
    buildFeatures { buildConfig = true }
    buildTypes { release { signingConfig = signingConfigs.getByName("debug") } }
    // The hidden parts of Android are only used in Shizuku's process, where they are allowed.
    lint { disable += "BlockedPrivateApi" }
    sourceSets["main"].java.srcDir("../testgame/shell")  // the USB helper, so both make the same display
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
