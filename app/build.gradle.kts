plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "app.wallet"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.wallet"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.0.1-phase0"

        ndk {
            // Phones only (64-bit and older 32-bit ARM). Drops emulator builds of libmpv to halve the APK.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            // libmpv ships its own libc++_shared.so; keep it uncompressed and unstripped.
            useLegacyPackaging = true
        }
    }
}

dependencies {
    // libmpv prebuilt for Android (same artifact NuvioMobile uses)
    implementation("io.github.abdallahmehiz:mpv-android-lib:0.2.1")

    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.core:core-ktx:1.17.0")

    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.withType<Test>().configureEach {
    // Live-server test: SEANIME_TEST_URL / SEANIME_TEST_PASSWORD (skipped when unset)
    environment("SEANIME_TEST_URL", System.getenv("SEANIME_TEST_URL") ?: "")
    environment("SEANIME_TEST_PASSWORD", System.getenv("SEANIME_TEST_PASSWORD") ?: "")
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = true }
}
