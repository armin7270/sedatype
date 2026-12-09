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
        versionCode = 1
        versionName = "0.1"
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

// No dependencies block on purpose: v0.1 uses only the Android framework
// (Activity + InputMethodService) so the skeleton stays small and auditable.
// The tinyasr speech engine (GPL-3.0) arrives in v0.2 behind SpeechEngine.
