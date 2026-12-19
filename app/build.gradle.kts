plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.dertino.beamcheck"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.dertino.beamcheck"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "1.4.1"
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

    // F-Droid: no Google-encrypted dependency metadata in the APK
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// No dependencies besides the Kotlin standard library on purpose:
// plain Android framework only, nothing proprietary, nothing to track.
