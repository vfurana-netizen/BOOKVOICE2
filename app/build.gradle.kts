plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ru.bookvoice.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.bookvoice.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 8
        versionName = "0.8.0"

        // BOOKVOICE is being validated on the user's arm64 Android phone.
        // Exclude unused x86/32-bit native runtimes from this debug APK.
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        // The AAR also bundles desktop JVM native binaries as resources.
        // Android loads the ABI-specific .so files from lib/ instead.
        resources {
            excludes += "sherpa-onnx/native/**"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("com.github.k2-fsa:sherpa-onnx:v1.13.5") {
        exclude(group = "com.github.k2-fsa.sherpa-onnx", module = "sherpa-onnx-jvm")
    }
    implementation("org.apache.commons:commons-compress:1.27.1")
}