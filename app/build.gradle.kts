plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.shiftgenie.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.shiftgenie.app"
        minSdk = 21
        targetSdk = 34
        versionCode = 2
        versionName = "1.0.1"
    }

    signingConfigs {
        getByName("debug") {
            // Debug keystore signing so assembleRelease produces an installable
            // APK without a Play Store release keystore. NOT Play-Store signed.
            storeFile = file("${System.getProperty("user.home")}/.android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    // AdMob (Google Mobile Ads SDK) — banner at bottom, TEST unit ID for now.
    implementation("com.google.android.gms:play-services-ads:22.6.0")
    // Meta Audience Network — banner fallback in the SAME bottom slot.
    // If this SDK ever blocks a build, remove this line and the Meta code in
    // MainActivity; AdMob keeps working and the slot stays Meta-ready.
    implementation("com.facebook.android:audience-network-sdk:6.18.0")
}
