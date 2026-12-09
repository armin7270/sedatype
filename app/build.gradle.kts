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
        versionCode = 10
        versionName = "0.8.0"
        // Keep only the ABIs our native engines are built for; this
        // also drops the stray armeabi/mips JNA libs Vosk would ship.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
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

dependencies {
    // sherpa-onnx (Apache-2.0): the AAR is NOT committed; CI downloads
    // it, extracts classes.jar to app/libs/ and its .so files into
    // jniLibs/ (see .github/workflows/build-debug.yml).
    implementation(files("libs/sherpa-onnx-classes.jar"))
    // Vosk (Apache-2.0) — official Android AAR from Maven Central.
    implementation("com.alphacephei:vosk-android:0.3.47")
}

// Native engines (all built/downloaded in CI, none committed):
//  - tinyasr (GPL-3.0) from Rust source -> libtinyasr_jni.so
//  - whisper.cpp (MIT) static -> libwhisper_jni.so
//  - sherpa-onnx (Apache-2.0) prebuilt AAR -> .so + classes.jar
// Model packs are downloaded in-app at runtime, never bundled.
