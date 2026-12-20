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
        versionCode = 4
        versionName = "1.0.3"
    }

    signingConfigs {
        getByName("debug") {
            // ONE FIXED debug keystore, committed as app/debug.keystore
            // (v1.0.3). Earlier builds generated a fresh keystore on every CI
            // run, so every version had a different signature and Android
            // refused to install an update over the previous version
            // ("App not installed"). This single committed keystore is shared
            // by all future builds, so updates install in place. It is the
            // standard Android debug/test key (storepass/keypass "android"),
            // NOT a production/Play release key — never use it for Play Store.
            storeFile = file("debug.keystore")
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
