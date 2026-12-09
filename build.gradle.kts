// Root build file — plugin versions only. The app is a single module (:app)
// and intentionally uses no third-party libraries beyond the Android framework
// (same toolchain pattern as the Nino Phone Companion project).
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}
