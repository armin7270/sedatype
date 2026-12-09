plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ir.tipstopnetwork.sedatype"
    compileSdk = 35

    defaultConfig {
        applicationId = "ir.tipstopnetwork.sedatype"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// No third-party dependencies: v0.2 still uses only the Android
// framework (Activity + InputMethodService + SpeechRecognizer +
// org.json). The speech engine is native: tinyasr (GPL-3.0) is built
// from source in CI into jniLibs/ behind the SpeechEngine interface
// (see .github/workflows/build-debug.yml and docs/CREDITS.md).
