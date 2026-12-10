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
        versionCode = 31
        versionName = "0.9.20"
        // Keep only the ABIs our native engines are built for; this
        // also drops the stray armeabi/mips JNA libs Vosk would ship.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    lint {
        // assembleRelease would otherwise run vital lint checks
        // that assembleDebug never did; this project has no lint
        // baseline, so don't let lint fail the release build.
        checkReleaseBuilds = false
    }

    // Fixed signing (v0.9): ONE dedicated keystore lives in the
    // repo's GitHub Actions secrets; CI decodes it and passes its
    // path/passwords via env. Without them (forks, local builds)
    // the release falls back to the debug key so builds never fail.
    signingConfigs {
        create("fixed") {
            val ksFile = System.getenv("KEYSTORE_FILE")
            if (!ksFile.isNullOrBlank()) {
                storeFile = file(ksFile)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (!System.getenv("KEYSTORE_FILE").isNullOrBlank()) {
                signingConfigs.getByName("fixed")
            } else {
                signingConfigs.getByName("debug")
            }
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

dependencies {
    // androidx.core ONLY for FileProvider (in-app updater, v0.9) —
    // the rest of the app stays framework-only by design.
    implementation("androidx.core:core:1.13.1")
    // sherpa-onnx (Apache-2.0): the AAR is NOT committed; CI downloads
    // it, extracts classes.jar to app/libs/ and its .so files into
    // jniLibs/ (see .github/workflows/build-debug.yml).
    implementation(files("libs/sherpa-onnx-classes.jar"))
    // ONNX Runtime Java API (v0.9.19, PerSpaCor pass): only the
    // API classes + the 4j JNI bridge are taken from the
    // onnxruntime-android 1.28.0 AAR in CI; the native runtime
    // itself is the libonnxruntime.so sherpa-onnx already ships
    // (1.28.2), so the APK keeps exactly one copy of it.
    implementation(files("libs/onnxruntime-classes.jar"))
    // Vosk (Apache-2.0) — official Android AAR from Maven Central.
    implementation("com.alphacephei:vosk-android:0.3.47")
}

// Native engines (all built/downloaded in CI, none committed):
//  - tinyasr (GPL-3.0) from Rust source -> libtinyasr_jni.so
//  - whisper.cpp (MIT) static -> libwhisper_jni.so
//  - sherpa-onnx (Apache-2.0) prebuilt AAR -> .so + classes.jar
// Model packs are downloaded in-app at runtime, never bundled.
