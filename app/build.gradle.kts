plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Each CI run produces a higher versionCode so a new APK installs over the old one.
val runNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "com.dialorsd.jarvis"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.dialorsd.jarvis"
        minSdk = 26
        targetSdk = 36
        versionCode = runNumber
        versionName = "5.0.$runNumber"
    }

    // Two editions with the SAME applicationId and signing key (install either over the other):
    //  standard = no notification-listener service in the manifest (Google Play Protect blocks sideloading those)
    //  full     = adds the notification-listener service (src/full/AndroidManifest.xml)
    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
            buildConfigField("boolean", "NOTIF_READER", "false")
        }
        create("full") {
            dimension = "edition"
            buildConfigField("boolean", "NOTIF_READER", "true")
        }
    }

    signingConfigs {
        // Fixed keystore committed to this private repo so every build can update the previous one.
        create("jarvis") {
            storeFile = rootProject.file("keystore/jarvis.jks")
            storePassword = System.getenv("JARVIS_KEYSTORE_PASS") ?: "jarvis-sideload"
            keyAlias = System.getenv("JARVIS_KEY_ALIAS") ?: "jarvis"
            keyPassword = System.getenv("JARVIS_KEY_PASS") ?: "jarvis-sideload"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("jarvis")
        }
        getByName("debug") {
            signingConfig = signingConfigs.getByName("jarvis")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // WebSocket client for the Gemini Live API (the only new dependency in v3).
    implementation("com.squareup.okhttp3:okhttp:5.3.1")
    // v4: periodic web page watchers and the wrap-up job (developer.android.com/jetpack/androidx/releases/work, 2.12.0 stable).
    implementation("androidx.work:work-runtime:2.12.0")
    // v5: JVM unit tests for the pure voice-gate logic (VoiceGate.kt).
    testImplementation("junit:junit:4.13.2")
}

// Show each unit test result in the CI log.
tasks.withType<Test>().configureEach {
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
