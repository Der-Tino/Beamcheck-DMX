plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.dertino.beamcheck"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.dertino.tinodmx"
        minSdk = 26
        targetSdk = 35
        versionCode = 15
        versionName = "2.1.1"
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

    // engine tests run on the JVM: Android calls (SystemClock, Color) return defaults there
    testOptions { unitTests.isReturnDefaultValues = true }

    // F-Droid: no Google-encrypted dependency metadata in the APK
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// No dependencies besides the Kotlin standard library on purpose:
// plain Android framework only, nothing proprietary, nothing to track.

dependencies {
    // tests only – nothing of this ends up in the app
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")  // the real org.json instead of the Android stub
}

tasks.withType<Test> {
    testLogging { showStandardStreams = true; events("passed", "failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
